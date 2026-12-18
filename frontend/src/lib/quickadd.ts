// Turns a sentence like "600 for dinner with Riya and Arjun, I paid" into expense fields.
// It runs entirely in the browser with plain rules, so nothing you type is sent to an AI service.
// Anything it isn't sure about is left for you to fill in, and the form always shows the result first.
import { parseMinor } from './money';

export type Member = { id: string; name: string };
export type Parsed = {
  amountMinor?: number; currency?: string; description?: string; category?: string; date?: string;
  withIds: string[]; payerId?: string; unknownNames: string[];
};

const CURRENCY_WORDS: [RegExp, string][] = [
  [/^(₹|rs\.?|inr|rupees?|rupaye|rupay)$/i, 'INR'],
  [/^(\$|usd|dollars?|bucks)$/i, 'USD'],
  [/^(€|eur|euros?)$/i, 'EUR'],
  [/^(£|gbp|pounds?)$/i, 'GBP'],
];
const CUR = String.raw`₹|rs\.?|inr|rupees?|rupaye|rupay|\$|usd|dollars?|bucks|€|eur|euros?|£|gbp|pounds?`;

const CATEGORY_WORDS: [RegExp, string][] = [
  [/\b(dinner|lunch|breakfast|brunch|food|pizza|biryani|cafe|coffee|chai|restaurant|snacks?|swiggy|zomato|dosa|drinks?)\b/i, 'food'],
  [/\b(groceries|grocery|vegetables|sabzi|milk|blinkit|zepto|bigbasket|supermarket|kirana)\b/i, 'groceries'],
  [/\b(rent)\b/i, 'rent'],
  [/\b(electricity|wifi|wi-fi|internet|water bill|gas bill|bill|recharge|broadband)\b/i, 'utilities'],
  [/\b(uber|ola|cab|taxi|auto|rickshaw|metro|bus|petrol|fuel|diesel|parking|toll|rapido)\b/i, 'transport'],
  [/\b(flight|flights|train|tickets?|trip|travel|visa)\b/i, 'travel'],
  [/\b(hotel|hostel|airbnb|stay|room|homestay)\b/i, 'stay'],
  [/\b(movie|movies|cinema|concert|netflix|games?|party|club)\b/i, 'entertainment'],
  [/\b(shopping|clothes|shoes|amazon|flipkart|myntra)\b/i, 'shopping'],
  [/\b(medicine|medicines|doctor|pharmacy|hospital|chemist)\b/i, 'health'],
  [/\b(gift|gifts|present|birthday)\b/i, 'gifts'],
  [/\b(books?|course|fees|tuition|class)\b/i, 'education'],
];

const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];
const DAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday'];

function iso(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

/** Finds a member by first name, full name or a unique start of a name, ignoring case. */
export function matchMember(word: string, members: Member[]): Member | undefined {
  const w = word.trim().toLowerCase();
  if (!w) return undefined;
  const exact = members.filter((m) => m.name.toLowerCase() === w || m.name.toLowerCase().split(/\s+/)[0] === w);
  if (exact.length === 1) return exact[0];
  if (exact.length > 1) return undefined;
  const starts = members.filter((m) => m.name.toLowerCase().startsWith(w) && w.length >= 3);
  return starts.length === 1 ? starts[0] : undefined;
}

export function parseQuick(text: string, opts: { members: Member[]; meId: string; digits: (c: string) => number;
  defaultCurrency: string; today: Date }): Parsed {
  let s = ' ' + text.replace(/\s+/g, ' ').trim() + ' ';
  const out: Parsed = { withIds: [], unknownNames: [] };
  const others = opts.members.filter((m) => m.id !== opts.meId);
  const take = (re: RegExp) => {
    const m = re.exec(s);
    if (m) s = s.slice(0, m.index) + ' ' + s.slice(m.index + m[0].length);
    return m;
  };

  // Who paid. "I paid", "paid by me", "Riya paid", "paid by Riya".
  let m = take(/[,;]?\s*\b(i|me)\s+paid\b|\bpaid\s+by\s+me\b|\bmaine\s+(diya|diye|pay\s+kiya)\b/i);
  if (m) out.payerId = opts.meId;
  else {
    m = take(/[,;]?\s*\bpaid\s+by\s+([a-z][\w.'-]*(?:\s+[a-z][\w.'-]*)?)/i) ?? take(/[,;]?\s*\b([a-z][\w.'-]*)\s+paid\b/i);
    if (m) {
      const who = matchMember(m[1], opts.members) ?? matchMember(m[1].split(' ')[0], opts.members);
      if (who) out.payerId = who.id;
      else out.unknownNames.push(m[1]);
    }
  }

  // Date words.
  if (take(/\b(day before yesterday|parso)\b/i)) out.date = iso(new Date(opts.today.getTime() - 2 * 86400000));
  else if (take(/\b(yesterday|kal)\b/i)) out.date = iso(new Date(opts.today.getTime() - 86400000));
  else if (take(/\b(today|aaj)\b/i)) out.date = iso(opts.today);
  else if ((m = take(/\b(?:on\s+|last\s+)?(sunday|monday|tuesday|wednesday|thursday|friday|saturday)\b/i))) {
    const want = DAYS.indexOf(m[1].toLowerCase());
    const back = (opts.today.getDay() - want + 7) % 7 || 7;
    out.date = iso(new Date(opts.today.getTime() - back * 86400000));
  } else if ((m = take(/\b(?:on\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\b/i)
      ?? take(/\b(?:on\s+)?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+(\d{1,2})(?:st|nd|rd|th)?\b/i))) {
    const [dd, mon] = /\d/.test(m[1]) ? [Number(m[1]), m[2]] : [Number(m[2]), m[1]];
    out.date = pastDate(opts.today, MONTHS.indexOf(mon.toLowerCase().slice(0, 3)), dd);
  } else if ((m = take(/\b(?:on\s+)?(\d{1,2})\/(\d{1,2})(?:\/(\d{2,4}))?\b/))) {
    // Day first, as written in India and most of the world.
    const y = m[3] ? (m[3].length === 2 ? 2000 + Number(m[3]) : Number(m[3])) : undefined;
    out.date = y ? isoChecked(y, Number(m[2]) - 1, Number(m[1])) : pastDate(opts.today, Number(m[2]) - 1, Number(m[1]));
  }

  // Amount and currency: "₹600", "600 rs", "$12.50", "1.2k".
  m = take(new RegExp(String.raw`(?:(${CUR})\s*)?(\d[\d,]*(?:\.\d+)?)\s*(k\b)?\s*(?:(${CUR})(?![a-z]))?`, 'i'));
  if (m) {
    const word = m[1] ?? m[4];
    if (word) out.currency = CURRENCY_WORDS.find(([re]) => re.test(word.replace(/\s/g, '')))?.[1];
    const cur = out.currency ?? opts.defaultCurrency;
    const digits = opts.digits(cur);
    let raw = m[2].replace(/,/g, '');
    if (m[3]) raw = String(Number(raw) * 1000);
    const v = parseMinor(raw.includes('.') && raw.split('.')[1].length > digits ? Number(raw).toFixed(digits) : raw, digits);
    if (v != null && v > 0) out.amountMinor = v;
  }

  // People: "with Riya, Arjun and Meera" / "between me and Riya".
  m = take(/\b(?:with|between|among|for me and|ke saath)\s+(.+?)(?=$|\s(?:for|on|at|in|via|using)\s|[,;.]\s*(?:i|me)\b|\s*$)/i);
  if (m) {
    for (const raw of m[1].split(/\s*(?:,|&|\band\b|\baur\b)\s*/i)) {
      const name = raw.replace(/[.;]+$/, '').trim();
      if (!name || /^(me|myself|i)$/i.test(name)) continue;
      if (/^(everyone|all|everybody|the table|sab)$/i.test(name)) { out.withIds.push(...others.map((o) => o.id)); continue; }
      const who = matchMember(name, opts.members);
      if (who && who.id !== opts.meId) out.withIds.push(who.id);
      else if (!who) out.unknownNames.push(name);
    }
    out.withIds = [...new Set(out.withIds)];
  }

  // What it was for: "for dinner", "at Toit", otherwise what's left.
  const rest = s.replace(/[,;]+/g, ' ').replace(/\s+/g, ' ').trim()
    .replace(/^(?:(?:spent|paid|add|split|an?|the)\s+)+/i, '')
    .replace(/^(?:for|at|on)\s+/i, '')
    .replace(/\s+(?:for|at|on|and|with)$/i, '')
    .trim();
  if (rest) out.description = (rest.charAt(0).toUpperCase() + rest.slice(1)).slice(0, 140);
  const hay = text;
  out.category = CATEGORY_WORDS.find(([re]) => re.test(hay))?.[1];
  return out;
}

function isoChecked(y: number, mon: number, d: number): string | undefined {
  const dt = new Date(y, mon, d);
  return dt.getMonth() === mon && dt.getDate() === d ? iso(dt) : undefined;
}

/** "12 Dec" means the most recent 12 December that isn't in the future. */
function pastDate(today: Date, mon: number, d: number): string | undefined {
  if (mon < 0 || mon > 11) return undefined;
  const y = today.getFullYear();
  const thisYear = isoChecked(y, mon, d);
  if (thisYear && thisYear <= iso(today)) return thisYear;
  return isoChecked(y - 1, mon, d);
}
