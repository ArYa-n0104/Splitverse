// Money never touches floating point here. Amounts travel as integer minor units (cents, paise...),
// and user input is parsed digit by digit, so "0.1 + 0.2" style errors cannot creep in.

export function parseMinor(input: string, digits: number): number | null {
  const s = input.trim().replace(/[,\s_]/g, '');
  if (!s) return null;
  const m = /^(\d{0,12})(?:\.(\d*))?$/.exec(s);
  if (!m || (m[1] === '' && (m[2] ?? '') === '')) return null;
  const whole = m[1] || '0';
  const frac = m[2] ?? '';
  if (frac.length > digits) return null;
  const padded = (frac + '0'.repeat(digits)).slice(0, digits);
  const n = Number(whole) * 10 ** digits + (padded ? Number(padded) : 0);
  return Number.isSafeInteger(n) ? n : null;
}

export function toInput(minor: number, digits: number): string {
  if (digits === 0) return String(minor);
  const neg = minor < 0;
  const abs = Math.abs(minor);
  const base = 10 ** digits;
  const whole = Math.floor(abs / base);
  const frac = String(abs % base).padStart(digits, '0');
  return `${neg ? '-' : ''}${whole}.${frac}`;
}

const fmtCache = new Map<string, Intl.NumberFormat>();

export function formatMoney(minor: number, currency: string, digits: number): string {
  const key = currency + digits;
  let f = fmtCache.get(key);
  if (!f) {
    try {
      f = new Intl.NumberFormat(undefined, { style: 'currency', currency, minimumFractionDigits: digits, maximumFractionDigits: digits });
    } catch {
      f = new Intl.NumberFormat(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits });
    }
    fmtCache.set(key, f);
  }
  // Format from the exact decimal string, not minor / 100, so huge values stay exact.
  return f.format(Number(toInput(minor, digits)));
}

/** Percent input "12.5" -> 1250 basis points. */
export function parseBasisPoints(input: string): number | null {
  const v = parseMinor(input, 2);
  return v === null || v > 10000 ? null : v;
}

/** Signed amount for adjustments: "-5.50" is allowed. */
export function parseSignedMinor(input: string, digits: number): number | null {
  const s = input.trim();
  if (s.startsWith('-')) {
    const v = parseMinor(s.slice(1), digits);
    return v === null ? null : -v;
  }
  return parseMinor(s.replace(/^\+/, ''), digits);
}

/** Same largest-remainder split the server uses, for the live preview in the form. */
export function splitByWeights(total: number, weights: number[]): number[] {
  const sum = weights.reduce((a, b) => a + b, 0);
  if (sum <= 0) return weights.map(() => 0);
  const base = weights.map((w) => Math.floor((total * w) / sum));
  let left = total - base.reduce((a, b) => a + b, 0);
  const order = weights
    .map((w, i) => ({ i, r: (total * w) % sum }))
    .sort((a, b) => b.r - a.r || a.i - b.i);
  for (let k = 0; left > 0 && k < order.length; k++, left--) base[order[k].i] += 1;
  return base;
}
