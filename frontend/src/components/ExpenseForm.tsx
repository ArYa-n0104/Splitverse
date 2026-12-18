import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, errorText, get, newKey, post, put } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import { formatMoney, parseBasisPoints, parseMinor, parseSignedMinor, splitByWeights, toInput } from '../lib/money';
import { CATEGORIES, REPEATS, type ExpenseDetail, type GroupDetail, type GroupListItem, type Me, type Person, type ScanResult, type SplitType, type UserSummary } from '../lib/types';
import { ErrorBox, Field, Modal } from './ui';

const SPLITS: { type: SplitType; label: string; hint: string }[] = [
  { type: 'EQUAL', label: 'Evenly', hint: 'Everyone ticked pays the same. Odd cents are spread fairly, never lost.' },
  { type: 'EXACT', label: 'Exact amounts', hint: 'Type what each person owes. It has to add up to the total.' },
  { type: 'PERCENT', label: 'Percent', hint: 'Give each person a percentage. They must add up to 100.' },
  { type: 'SHARES', label: 'Shares', hint: 'Whole-number portions, like 2 for a couple and 1 for a single.' },
  { type: 'ADJUSTMENT', label: 'Even, plus extras', hint: 'Add or take away an amount for someone. The rest is split evenly.' },
];

type Props = { me: Me; existing?: ExpenseDetail; groupId?: string; friendId?: string; onClose: () => void; onSaved?: (e: ExpenseDetail) => void };

export default function ExpenseForm({ me, existing, groupId: presetGroup, friendId, onClose, onSaved }: Props) {
  const qc = useQueryClient();
  const { list: currencies, digits } = useCurrencies();
  const key = useRef(newKey()); // one key per form, so a double submit can't create two expenses

  const [groupId, setGroupId] = useState<string>(existing?.groupId ?? presetGroup ?? '');
  const groups = useQuery({ queryKey: ['groups'], queryFn: () => get<GroupListItem[]>('/api/groups') });
  const friends = useQuery({ queryKey: ['friends'], queryFn: () => get<Person[]>('/api/friends') });
  const group = useQuery({ queryKey: ['group', groupId], queryFn: () => get<GroupDetail>(`/api/groups/${groupId}`), enabled: !!groupId });

  const [friendPick, setFriendPick] = useState<string[]>(() => {
    if (existing && !existing.groupId) return existing.shares.map((s) => s.userId).concat(existing.payers.map((p) => p.userId)).filter((id, i, a) => id !== me.id && a.indexOf(id) === i);
    return friendId ? [friendId] : [];
  });

  const [description, setDescription] = useState(existing?.description ?? '');
  const [category, setCategory] = useState(existing?.category ?? 'general');
  const [currency, setCurrency] = useState(existing?.currency ?? me.defaultCurrency);
  const d = digits(currency);
  const [amount, setAmount] = useState(existing ? toInput(existing.totalMinor, digits(existing.currency)) : '');
  const [date, setDate] = useState(existing?.date ?? new Date().toISOString().slice(0, 10));
  const [notes, setNotes] = useState(existing?.notes ?? '');
  const [repeat, setRepeat] = useState(existing?.repeat ?? 'NONE');
  const [splitType, setSplitType] = useState<SplitType>(existing?.splitType ?? 'EQUAL');
  const [multiPay, setMultiPay] = useState((existing?.payers.length ?? 1) > 1);
  const [payer, setPayer] = useState(existing?.payers[0]?.userId ?? me.id);
  const [payAmounts, setPayAmounts] = useState<Record<string, string>>(() =>
    Object.fromEntries((existing?.payers ?? []).map((p) => [p.userId, toInput(p.amountMinor, digits(existing!.currency))])),
  );
  const [included, setIncluded] = useState<Record<string, boolean>>(() =>
    existing ? Object.fromEntries(existing.shares.map((s) => [s.userId, true])) : {},
  );
  const [values, setValues] = useState<Record<string, string>>(() =>
    existing ? Object.fromEntries(existing.shares.map((s) => [s.userId, s.inputValue == null ? '' : shownValue(existing.splitType, s.inputValue, digits(existing.currency))])) : {},
  );
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [scan, setScan] = useState<{ file: File; result: ScanResult; attach: boolean } | null>(null);

  // Who can be part of this expense: the group's members, or you plus the people you picked.
  const people: UserSummary[] = useMemo(() => {
    if (groupId) return group.data?.people ?? [];
    const meSummary: UserSummary = { id: me.id, displayName: me.displayName, email: me.email, invited: false };
    const fr = (friends.data ?? []).filter((p) => p.friend || friendPick.includes(p.user.id)).map((p) => p.user);
    return [meSummary, ...fr.filter((u) => friendPick.includes(u.id))];
  }, [groupId, group.data, friends.data, friendPick, me]);

  useEffect(() => {
    if (!existing && groupId && group.data) setCurrency(group.data.group.defaultCurrency);
  }, [groupId, group.data, existing]);

  const isIn = (id: string) => included[id] ?? true;
  const total = parseMinor(amount, d);
  const parts = people.filter((p) => isIn(p.id));

  // Live preview of what each person will owe, using the same rounding as the server.
  const preview: Record<string, number> | null = useMemo(() => {
    if (total == null || !parts.length) return null;
    const ids = parts.map((p) => p.id);
    const val = (id: string) => values[id] ?? '';
    try {
      if (splitType === 'EQUAL') return zip(ids, splitByWeights(total, ids.map(() => 1)));
      if (splitType === 'EXACT') return zip(ids, ids.map((id) => parseMinor(val(id) || '0', d) ?? NaN));
      if (splitType === 'PERCENT') return zip(ids, splitByWeights(total, ids.map((id) => parseBasisPoints(val(id) || '0') ?? 0)));
      if (splitType === 'SHARES') return zip(ids, splitByWeights(total, ids.map((id) => Number(val(id) || '0') || 0)));
      const adj = ids.map((id) => parseSignedMinor(val(id) || '0', d) ?? 0);
      const rest = total - adj.reduce((a, b) => a + b, 0);
      if (rest < 0) return null;
      const eq = splitByWeights(rest, ids.map(() => 1));
      return zip(ids, eq.map((v, i) => v + adj[i]));
    } catch {
      return null;
    }
  }, [total, parts, values, splitType, d]);

  function check(): string | null {
    if (!description.trim()) return 'Add a short description';
    if (total == null || total <= 0) return `Enter an amount like ${toInput(1250, d)}`;
    if (!groupId && friendPick.length === 0) return 'Pick a table or at least one person to split with';
    if (!parts.length) return 'Choose at least one person to split with';
    if (splitType === 'EXACT') {
      const s = parts.reduce((a, p) => a + (parseMinor(values[p.id] || '0', d) ?? NaN), 0);
      if (Number.isNaN(s)) return 'One of the amounts is not a valid number';
      if (s !== total) return `The amounts add up to ${formatMoney(s, currency, d)}, not ${formatMoney(total, currency, d)}`;
    }
    if (splitType === 'PERCENT') {
      const s = parts.reduce((a, p) => a + (parseBasisPoints(values[p.id] || '0') ?? NaN), 0);
      if (s !== 10000) return `Percentages add up to ${Number.isNaN(s) ? '?' : s / 100}%, not 100%`;
    }
    if (splitType === 'SHARES' && parts.some((p) => !/^\d{1,5}$/.test(values[p.id] || '0'))) return 'Shares must be whole numbers';
    if (splitType === 'SHARES' && parts.every((p) => !Number(values[p.id] || '0'))) return 'Give at least one person a share';
    if (splitType === 'ADJUSTMENT' && !preview) return 'The extras add up to more than the total';
    if (multiPay) {
      const s = people.reduce((a, p) => a + (parseMinor(payAmounts[p.id] || '0', d) ?? NaN), 0);
      if (s !== total) return `What people paid adds up to ${Number.isNaN(s) ? '?' : formatMoney(s, currency, d)}, not ${formatMoney(total, currency, d)}`;
    }
    return null;
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const problem = check();
    if (problem) return setError(problem);
    setError(null);
    setBusy(true);
    const payers = multiPay
      ? people.map((p) => ({ userId: p.id, amountMinor: parseMinor(payAmounts[p.id] || '0', d)! })).filter((p) => p.amountMinor > 0)
      : [{ userId: payer, amountMinor: total! }];
    const shares = parts.map((p) => ({ userId: p.id, value: shareValue(splitType, values[p.id] || '0', d) }));
    // An expense outside a table: the people involved are whoever pays or shares.
    if (!groupId && !shares.some((s) => s.userId === me.id) && !payers.some((p) => p.userId === me.id)) {
      setBusy(false);
      return setError('You need to be in the split or one of the payers');
    }
    const body = {
      groupId: groupId || null, description, category, currency, totalMinor: total, date, notes: notes || null,
      splitType, payers, shares, repeat, version: existing?.version,
    };
    try {
      const saved = existing
        ? await put<ExpenseDetail>(`/api/expenses/${existing.id}`, body)
        : await post<ExpenseDetail>('/api/expenses', body, { idempotencyKey: key.current });
      if (!existing && scan?.attach) {
        // The photo that was scanned becomes the receipt; it goes through the normal upload checks.
        const form = new FormData();
        form.append('file', scan.file);
        try {
          await api('POST', `/api/expenses/${saved.id}/receipt`, undefined, { form });
        } catch {
          /* the expense is saved; the receipt can be attached again from its page */
        }
      }
      await qc.invalidateQueries();
      onSaved?.(saved);
      onClose();
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  const friendOptions = (friends.data ?? []).filter((p) => p.friend);
  return (
    <Modal
      title={existing ? 'Edit expense' : 'Add an expense'}
      onClose={onClose}
      footer={
        <>
          <button className="btn ghost" type="button" onClick={onClose}>Cancel</button>
          <button className="btn" form="expense-form" disabled={busy}>{busy ? 'Saving…' : 'Save'}</button>
        </>
      }
    >
      <form id="expense-form" onSubmit={submit} noValidate>
        <ErrorBox error={error} />
        {!existing && (
          <ScanBox scan={scan} onScanned={(file, r) => {
            setScan({ file, result: r, attach: true });
            if (r.merchant && !description.trim()) setDescription(r.merchant.slice(0, 140));
            if (r.currency && currencies.some((c) => c.code === r.currency)) setCurrency(r.currency);
            if (r.totalMinor != null) setAmount(toInput(r.totalMinor, digits(r.currency ?? currency)));
            if (r.date) setDate(r.date);
            if (r.category && (CATEGORIES as readonly string[]).includes(r.category)) setCategory(r.category);
          }} onAttachChange={(attach) => scan && setScan({ ...scan, attach })} />
        )}
        <div className="grid2">
          <Field label="Table">
            <select value={groupId} onChange={(e) => { setGroupId(e.target.value); setIncluded({}); setValues({}); setPayAmounts({}); setPayer(me.id); }} disabled={!!existing}>
              <option value="">No table (just people)</option>
              {groups.data?.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
            </select>
          </Field>
          {!groupId && (
            <Field label="With" hint={friendOptions.length ? undefined : 'Add people first from the People page'}>
              <div className="chips">
                {friendOptions.map((p) => (
                  <label key={p.user.id} className={`chip${friendPick.includes(p.user.id) ? ' on' : ''}`}>
                    <input type="checkbox" className="sr-only" disabled={!!existing} checked={friendPick.includes(p.user.id)}
                      onChange={(e) => setFriendPick(e.target.checked ? [...friendPick, p.user.id] : friendPick.filter((x) => x !== p.user.id))} />
                    {p.user.displayName}
                  </label>
                ))}
              </div>
            </Field>
          )}
        </div>
        <Field label="What was it for?">
          <input value={description} onChange={(e) => setDescription(e.target.value)} maxLength={140} placeholder="Dinner at the night market" />
        </Field>
        <div className="grid2">
          <Field label="Amount">
            <div className="row">
              <select value={currency} onChange={(e) => setCurrency(e.target.value)} aria-label="Currency" className="currency-select">
                {currencies.map((c) => <option key={c.code} value={c.code}>{c.code}</option>)}
              </select>
              <input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} placeholder={toInput(0, d)} aria-label="Amount" />
            </div>
          </Field>
          <Field label="Date">
            <input type="date" value={date} onChange={(e) => setDate(e.target.value)} />
          </Field>
          <Field label="Category">
            <select value={category} onChange={(e) => setCategory(e.target.value)}>
              {CATEGORIES.map((c) => <option key={c} value={c}>{c[0].toUpperCase() + c.slice(1)}</option>)}
            </select>
          </Field>
          <Field label="Repeats">
            <select value={repeat} onChange={(e) => setRepeat(e.target.value)}>
              {REPEATS.map((r) => <option key={r} value={r}>{r === 'NONE' ? 'Does not repeat' : r[0] + r.slice(1).toLowerCase()}</option>)}
            </select>
          </Field>
        </div>

        <h3>Who paid?</h3>
        <label className="inline-check"><input type="checkbox" checked={multiPay} onChange={(e) => setMultiPay(e.target.checked)} /> More than one person paid</label>
        {!multiPay ? (
          <select value={payer} onChange={(e) => setPayer(e.target.value)} aria-label="Who paid" className="field">
            {people.map((p) => <option key={p.id} value={p.id}>{p.id === me.id ? 'You' : p.displayName}</option>)}
          </select>
        ) : (
          <div className="splitgrid field">
            {people.map((p) => (
              <PersonRow key={p.id} label={p.id === me.id ? 'You' : p.displayName}>
                <input inputMode="decimal" value={payAmounts[p.id] ?? ''} placeholder="0" aria-label={`${p.displayName} paid`}
                  onChange={(e) => setPayAmounts({ ...payAmounts, [p.id]: e.target.value })} />
                <span />
              </PersonRow>
            ))}
          </div>
        )}

        <h3>How should it be split?</h3>
        <div className="tabs" role="tablist">
          {SPLITS.map((s) => (
            <button key={s.type} type="button" role="tab" aria-selected={splitType === s.type} className={splitType === s.type ? 'on' : ''}
              onClick={() => { setSplitType(s.type); setValues({}); }}>{s.label}</button>
          ))}
        </div>
        <p className="muted small">{SPLITS.find((s) => s.type === splitType)!.hint}</p>
        <div className="splitgrid">
          <span className="head">Person</span>
          <span className="head">{splitType === 'EQUAL' ? '' : splitType === 'PERCENT' ? 'Percent' : splitType === 'SHARES' ? 'Shares' : splitType === 'ADJUSTMENT' ? '+/- extra' : 'Amount'}</span>
          <span className="head right">Owes</span>
          {people.map((p) => (
            <PersonRow key={p.id} label={
              <label className="inline-check">
                <input type="checkbox" checked={isIn(p.id)} onChange={(e) => setIncluded({ ...included, [p.id]: e.target.checked })} />
                {p.id === me.id ? 'You' : p.displayName}
              </label>
            }>
              {splitType === 'EQUAL' ? <span /> : (
                <input value={values[p.id] ?? ''} disabled={!isIn(p.id)} inputMode="decimal" aria-label={`Value for ${p.displayName}`}
                  placeholder={splitType === 'SHARES' ? '1' : '0'} onChange={(e) => setValues({ ...values, [p.id]: e.target.value })} />
              )}
              <span className="right amount">{isIn(p.id) && preview && Number.isFinite(preview[p.id]) ? formatMoney(preview[p.id], currency, d) : '–'}</span>
            </PersonRow>
          ))}
        </div>
        <div className="field" />
        <Field label="Notes" hint="Only people in this expense can see notes.">
          <textarea value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1000} />
        </Field>
      </form>
    </Modal>
  );
}

function PersonRow({ label, children }: { label: React.ReactNode; children: React.ReactNode }) {
  return (
    <>
      <span className="ellipsis">{label}</span>
      {children}
    </>
  );
}

function zip(ids: string[], vals: number[]): Record<string, number> {
  return Object.fromEntries(ids.map((id, i) => [id, vals[i]]));
}

function shareValue(t: SplitType, raw: string, d: number): number | null {
  switch (t) {
    case 'EQUAL': return null;
    case 'EXACT': return parseMinor(raw, d);
    case 'PERCENT': return parseBasisPoints(raw);
    case 'SHARES': return Number(raw);
    case 'ADJUSTMENT': return parseSignedMinor(raw, d);
  }
}

function shownValue(t: SplitType, v: number, d: number): string {
  if (t === 'PERCENT') return toInput(v, 2).replace(/\.?0+$/, '');
  if (t === 'SHARES') return String(v);
  return toInput(v, d);
}

/**
 * Reads a bill photo on the server (Tesseract, no outside service) and fills the form. Nothing is
 * saved until you press Save, and you can change every field first.
 */
function ScanBox({ scan, onScanned, onAttachChange }: {
  scan: { file: File; result: ScanResult; attach: boolean } | null;
  onScanned: (f: File, r: ScanResult) => void;
  onAttachChange: (attach: boolean) => void;
}) {
  const status = useQuery({ queryKey: ['scan-status'], queryFn: () => get<{ enabled: boolean }>('/api/receipts/scan/status'), staleTime: Infinity });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (!status.data?.enabled) return null;

  async function pick(file: File | undefined) {
    if (!file) return;
    setError(null);
    if (file.size > 5 * 1024 * 1024) return setError('That photo is over 5 MB. Try a smaller one.');
    setBusy(true);
    try {
      const form = new FormData();
      form.append('file', file);
      const r = await api<ScanResult>('POST', '/api/receipts/scan', undefined, { form });
      if (r.totalMinor == null && !r.merchant) setError("We couldn't read much from that photo. Try a sharper, straight-on picture, or type it in.");
      onScanned(file, r);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  const r = scan?.result;
  return (
    <>
      <div className="scan-box">
        <label className="btn sm accent">
          {busy ? 'Reading the bill…' : scan ? 'Scan another' : '📷 Scan a receipt'}
          <input type="file" accept="image/jpeg,image/png" capture="environment" disabled={busy}
            onChange={(e) => { pick(e.target.files?.[0]); e.target.value = ''; }} data-testid="scan-input" />
        </label>
        <span className="small muted grow">
          {r ? (r.totalFromLabel ? 'Filled in from the bill. Check it before you save.' : 'Filled in from the bill, but no "Total" line was found. Check the amount.')
            : 'We fill in the amount, date and shop. The photo is read on Splitmint\'s server and isn\'t kept unless you attach it.'}
        </span>
        {scan && (
          <label className="inline-check small"><input type="checkbox" checked={scan.attach} onChange={(e) => onAttachChange(e.target.checked)} /> Attach photo as receipt</label>
        )}
      </div>
      <ErrorBox error={error} />
      {r && r.items.length > 0 && (
        <ul className="scan-items" aria-label="Items read from the bill">
          {r.items.slice(0, 12).map((it, i) => <li key={i}>{it.name} · {(it.amountMinor / 100).toFixed(2)}</li>)}
        </ul>
      )}
    </>
  );
}
