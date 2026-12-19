import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, errorText, get, newKey, post, put } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import { formatMoney, parseBasisPoints, parseMinor, parseSignedMinor, splitByWeights, toInput } from '../lib/money';
import { CATEGORIES, REPEATS, type ExpenseDetail, type FxRate, type GroupDetail, type GroupListItem, type Me, type Person, type ScanResult, type SplitType, type UserSummary } from '../lib/types';
import { itemSplit, ItemSplitError } from '../lib/itemsplit';
import { parseQuick } from '../lib/quickadd';
import { isOffline, queue } from '../lib/outbox';
import { t } from '../lib/i18n';
import { cleanRate, convertMinor, scaleTo } from '../lib/fx';
import { ErrorBox, Field, Modal } from './ui';

type Mode = SplitType | 'ITEMS';
const SPLITS: { type: Mode; label: string; hint: string }[] = [
  { type: 'EQUAL', label: 'Evenly', hint: 'Everyone ticked pays the same. Odd cents are spread fairly, never lost.' },
  { type: 'ITEMS', label: 'By item', hint: 'Tick who had each item. Tax, service and tip are shared in proportion to what each person had.' },
  { type: 'EXACT', label: 'Exact amounts', hint: 'Type what each person owes. It has to add up to the total.' },
  { type: 'PERCENT', label: 'Percent', hint: 'Give each person a percentage. They must add up to 100.' },
  { type: 'SHARES', label: 'Shares', hint: 'Whole-number portions, like 2 for a couple and 1 for a single.' },
  { type: 'ADJUSTMENT', label: 'Even, plus extras', hint: 'Add or take away an amount for someone. The rest is split evenly.' },
];

type Item = { id: number; name: string; amount: string; people: string[] };
let nextItem = 1;

type Props = { me: Me; existing?: ExpenseDetail; groupId?: string; friendId?: string; onClose: () => void; onSaved?: (e: ExpenseDetail) => void;
  onQueued?: () => void };

export default function ExpenseForm({ me, existing, groupId: presetGroup, friendId, onClose, onSaved, onQueued }: Props) {
  const qc = useQueryClient();
  const { list: currencies, digits } = useCurrencies();
  const key = useRef(newKey()); // one key per form, so a double submit (or a replay from the outbox) can't create two expenses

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
  const [mode, setMode] = useState<Mode>(existing?.splitType ?? 'EQUAL');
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
  const [items, setItems] = useState<Item[]>([]);
  const [leaveOut, setLeaveOut] = useState<Item[]>([]); // items some people didn't share, in an even split
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [scan, setScan] = useState<{ file: File; result: ScanResult; attach: boolean } | null>(null);

  // Trip mode: you type what you really paid (say THB 850); it's saved in the table's currency at that day's rate.
  const home = groupId && group.data?.group.tripMode ? group.data.group.defaultCurrency : null;
  const foreign = !!home && currency !== home;
  const [rate, setRate] = useState('');
  const [rateTouched, setRateTouched] = useState(false);
  const fx = useQuery({
    queryKey: ['fx', currency, home, date],
    queryFn: () => get<FxRate>(`/api/fx?from=${currency}&to=${home}&date=${date}`),
    enabled: foreign && /^\d{4}-\d{2}-\d{2}$/.test(date), staleTime: 3_600_000, retry: false,
  });
  useEffect(() => {
    if (fx.data && !rateTouched) setRate(fx.data.rate);
  }, [fx.data, rateTouched]);
  useEffect(() => { setRateTouched(false); setRate(''); }, [currency]);

  // Who can be part of this expense: the group's members, or you plus the people you picked.
  const people: UserSummary[] = useMemo(() => {
    if (groupId) return group.data?.people.filter((p) => group.data!.members.some((m) => m.userId === p.id)) ?? [];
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
  const nameOf = (id: string) => (id === me.id ? t('You') : people.find((p) => p.id === id)?.displayName ?? '?');

  // Item-based splits (by item, or evenly with some items left out) become exact amounts.
  const itemResult = useMemo(() => {
    if (total == null) return null;
    try {
      if (mode === 'ITEMS') {
        return itemSplit(items.map((i) => ({ name: i.name || t('Item'), amountMinor: parseMinor(i.amount || '0', d) ?? NaN, people: i.people })), total);
      }
      if (mode === 'EQUAL' && leaveOut.length) {
        const lo = leaveOut.map((i) => ({ name: i.name || t('Item'), amountMinor: parseMinor(i.amount || '0', d) ?? NaN,
          people: parts.map((p) => p.id).filter((id) => !i.people.includes(id)) }));
        const rest = total - lo.reduce((a, b) => a + b.amountMinor, 0);
        if (rest < 0) throw new ItemSplitError(t('The left-out items add up to more than the total'));
        return itemSplit([{ name: 'rest', amountMinor: rest, people: parts.map((p) => p.id) }, ...lo], total);
      }
    } catch (e) {
      return e instanceof ItemSplitError ? { error: e.message } : null;
    }
    return null;
  }, [mode, items, leaveOut, total, parts, d]);

  // Live preview of what each person will owe, using the same rounding as the server.
  const preview: Record<string, number> | null = useMemo(() => {
    if (total == null) return null;
    if (itemResult) return 'error' in itemResult ? null : itemResult.shares;
    if (!parts.length) return null;
    const ids = parts.map((p) => p.id);
    const val = (id: string) => values[id] ?? '';
    try {
      if (mode === 'EQUAL') return zip(ids, splitByWeights(total, ids.map(() => 1)));
      if (mode === 'EXACT') return zip(ids, ids.map((id) => parseMinor(val(id) || '0', d) ?? NaN));
      if (mode === 'PERCENT') return zip(ids, splitByWeights(total, ids.map((id) => parseBasisPoints(val(id) || '0') ?? 0)));
      if (mode === 'SHARES') return zip(ids, splitByWeights(total, ids.map((id) => Number(val(id) || '0') || 0)));
      const adj = ids.map((id) => parseSignedMinor(val(id) || '0', d) ?? 0);
      const rest = total - adj.reduce((a, b) => a + b, 0);
      if (rest < 0) return null;
      const eq = splitByWeights(rest, ids.map(() => 1));
      return zip(ids, eq.map((v, i) => v + adj[i]));
    } catch {
      return null;
    }
  }, [total, parts, values, mode, d, itemResult]);

  function check(): string | null {
    if (!description.trim()) return t('Add a short description');
    if (total == null || total <= 0) return t('Enter an amount like {x}', { x: toInput(1250, d) });
    if (!groupId && friendPick.length === 0) return t('Pick a table or at least one person to split with');
    if (itemResult && 'error' in itemResult) return itemResult.error;
    if (mode === 'ITEMS' && !items.length) return t('Add the items from the bill first');
    if (mode !== 'ITEMS' && !parts.length) return t('Choose at least one person to split with');
    if (mode === 'EXACT') {
      const s = parts.reduce((a, p) => a + (parseMinor(values[p.id] || '0', d) ?? NaN), 0);
      if (Number.isNaN(s)) return t('One of the amounts is not a valid number');
      if (s !== total) return t('The amounts add up to {a}, not {b}', { a: formatMoney(s, currency, d), b: formatMoney(total, currency, d) });
    }
    if (mode === 'PERCENT') {
      const s = parts.reduce((a, p) => a + (parseBasisPoints(values[p.id] || '0') ?? NaN), 0);
      if (s !== 10000) return t('Percentages add up to {a}%, not 100%', { a: Number.isNaN(s) ? '?' : s / 100 });
    }
    if (mode === 'SHARES' && parts.some((p) => !/^\d{1,5}$/.test(values[p.id] || '0'))) return t('Shares must be whole numbers');
    if (mode === 'SHARES' && parts.every((p) => !Number(values[p.id] || '0'))) return t('Give at least one person a share');
    if (mode === 'ADJUSTMENT' && !preview) return t('The extras add up to more than the total');
    if (foreign) {
      const r = cleanRate(rate);
      if (!r) return t('Enter the exchange rate: how many {home} one {cur} cost', { home: home!, cur: currency });
      if (convertMinor(total, d, digits(home!), r) <= 0) return t('That amount is too small to convert');
    }
    if (multiPay) {
      const s = people.reduce((a, p) => a + (parseMinor(payAmounts[p.id] || '0', d) ?? NaN), 0);
      if (s !== total) return t('What people paid adds up to {a}, not {b}', { a: Number.isNaN(s) ? '?' : formatMoney(s, currency, d), b: formatMoney(total, currency, d) });
    }
    return null;
  }

  function applyQuick(text: string) {
    setNote(null);
    const pool = groupId ? people : [{ id: me.id, displayName: me.displayName }, ...(friends.data ?? []).filter((p) => p.friend).map((p) => p.user)];
    const r = parseQuick(text, { members: pool.map((p) => ({ id: p.id, name: p.displayName })), meId: me.id, digits,
      defaultCurrency: currency, today: new Date() });
    const cur = r.currency && currencies.some((c) => c.code === r.currency) ? r.currency : currency;
    if (r.currency) setCurrency(cur);
    if (r.amountMinor != null) setAmount(toInput(r.amountMinor, digits(cur)));
    if (r.description) setDescription(r.description);
    if (r.category) setCategory(r.category);
    if (r.date) setDate(r.date);
    if (r.withIds.length) {
      if (groupId) setIncluded(Object.fromEntries(people.map((p) => [p.id, p.id === me.id || r.withIds.includes(p.id)])));
      else setFriendPick([...new Set([...friendPick, ...r.withIds])]);
    }
    if (r.payerId) { setMultiPay(false); setPayer(r.payerId); }
    const missing = [r.amountMinor == null && t('the amount'), !r.description && t('what it was for')].filter(Boolean);
    const parts2 = [
      r.unknownNames.length ? t("I couldn't match {names} to anyone here.", { names: r.unknownNames.join(', ') }) : '',
      missing.length ? t('Please add {what}.', { what: missing.join(t(' and ')) }) : '',
    ].filter(Boolean);
    setNote(parts2.length ? parts2.join(' ') : t('Filled in. Check it before you save.'));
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
    const byItems = itemResult && !('error' in itemResult);
    const splitType: SplitType = byItems ? 'EXACT' : (mode as SplitType);
    const shares = byItems
      ? Object.entries(itemResult.shares).filter(([, v]) => v > 0).map(([userId, v]) => ({ userId, value: v }))
      : parts.map((p) => ({ userId: p.id, value: shareValue(splitType, values[p.id] || '0', d) }));
    // An expense outside a table: the people involved are whoever pays or shares.
    if (!groupId && !shares.some((s) => s.userId === me.id) && !payers.some((p) => p.userId === me.id)) {
      setBusy(false);
      return setError(t('You need to be in the split or one of the payers'));
    }
    const itemNotes = mode === 'ITEMS'
      ? items.map((i) => `${i.name || t('Item')} ${i.amount}: ${i.people.map(nameOf).join(', ')}`).join('\n')
      : leaveOut.length ? leaveOut.map((i) => t('{item} {amount}, not shared by {who}', { item: i.name || t('Item'), amount: i.amount, who: i.people.map(nameOf).join(', ') })).join('\n') : '';
    const fullNotes = [notes, itemNotes].filter(Boolean).join('\n').slice(0, 1000);
    let body: Record<string, unknown> = {
      groupId: groupId || null, description, category, currency, totalMinor: total, date, notes: fullNotes || null,
      splitType, payers, shares, repeat, version: existing?.version,
    };
    if (foreign) {
      // Everything typed in the foreign currency is turned into the table's currency the same way the server checks it.
      const r = cleanRate(rate)!;
      const dh = digits(home!);
      const homeTotal = convertMinor(total!, d, dh, r);
      const scaledPayers = scaleTo(payers.map((p) => p.amountMinor), homeTotal);
      const homeShares = splitType === 'EXACT'
        ? (() => { const s = scaleTo(shares.map((x) => x.value as number), homeTotal); return shares.map((x, i) => ({ ...x, value: s[i] })); })()
        : splitType === 'ADJUSTMENT'
          ? shares.map((x) => ({ ...x, value: convertMinor((x.value as number) ?? 0, d, dh, r) }))
          : shares;
      body = {
        ...body, currency: home, totalMinor: homeTotal,
        payers: payers.map((p, i) => ({ ...p, amountMinor: scaledPayers[i] })), shares: homeShares,
        conversion: { currency, totalMinor: total, rate: r, rateDate: fx.data && fx.data.rate === r ? fx.data.rateDate : date,
          source: fx.data && fx.data.rate === r ? 'frankfurter' : 'manual' },
      };
    } else if (existing?.conversion && home && currency === existing.currency && total === existing.totalMinor) {
      body.conversion = existing.conversion; // only the description or split changed: keep the original amount
    }
    if (!existing && !navigator.onLine) return saveForLater(body);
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
      if (!existing && isOffline(err)) return saveForLater(body);
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  function saveForLater(body: unknown) {
    queue({ key: key.current, path: '/api/expenses', body, label: description });
    setBusy(false);
    onQueued?.();
    onClose();
  }

  const friendOptions = (friends.data ?? []).filter((p) => p.friend);
  const hint = SPLITS.find((s) => s.type === mode)!.hint;
  return (
    <Modal
      title={existing ? t('Edit expense') : t('Add an expense')}
      onClose={onClose}
      footer={
        <>
          <button className="btn ghost" type="button" onClick={onClose}>{t('Cancel')}</button>
          <button className="btn" form="expense-form" disabled={busy}>{busy ? t('Saving…') : t('Save')}</button>
        </>
      }
    >
      <form id="expense-form" onSubmit={submit} noValidate>
        <ErrorBox error={error} />
        {!existing && <QuickAdd onFill={applyQuick} note={note} />}
        {!existing && (
          <ScanBox scan={scan} onScanned={(file, r) => {
            setScan({ file, result: r, attach: true });
            if (r.merchant && !description.trim()) setDescription(r.merchant.slice(0, 140));
            const cur = r.currency && currencies.some((c) => c.code === r.currency) ? r.currency : currency;
            setCurrency(cur);
            if (r.totalMinor != null) setAmount(toInput(r.totalMinor, digits(cur)));
            if (r.date) setDate(r.date);
            if (r.category && (CATEGORIES as readonly string[]).includes(r.category)) setCategory(r.category);
            if (r.items.length) setItems(r.items.slice(0, 40).map((it) => ({ id: nextItem++, name: it.name, amount: toInput(it.amountMinor, digits(cur)), people: [] })));
          }} onAttachChange={(attach) => scan && setScan({ ...scan, attach })} onSplitByItem={() => setMode('ITEMS')} />
        )}
        <div className="grid2">
          <Field label={t('Table')}>
            <select value={groupId} onChange={(e) => { setGroupId(e.target.value); setIncluded({}); setValues({}); setPayAmounts({}); setPayer(me.id); setItems((x) => x.map((i) => ({ ...i, people: [] }))); setLeaveOut([]); }} disabled={!!existing}>
              <option value="">{t('No table (just people)')}</option>
              {groups.data?.map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}
            </select>
          </Field>
          {!groupId && (
            <Field label={t('With')} hint={friendOptions.length ? undefined : t('Add people first from the People page')}>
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
        <Field label={t('What was it for?')}>
          <input value={description} onChange={(e) => setDescription(e.target.value)} maxLength={140} placeholder={t('Dinner at the night market')} />
        </Field>
        <div className="grid2">
          <Field label={t('Amount')}>
            <div className="row">
              <select value={currency} onChange={(e) => setCurrency(e.target.value)} aria-label={t('Currency')} className="currency-select">
                {currencies.map((c) => <option key={c.code} value={c.code}>{c.code}</option>)}
              </select>
              <input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} placeholder={toInput(0, d)} aria-label={t('Amount')} />
            </div>
          </Field>
          <Field label={t('Date')}>
            <input type="date" value={date} onChange={(e) => setDate(e.target.value)} />
          </Field>
        </div>
        {foreign && total != null && total > 0 && (
          <FxBox from={currency} to={home!} rate={rate} setRate={(v) => { setRate(v); setRateTouched(true); }}
            fetched={fx.data ?? null} loading={fx.isFetching} failed={fx.isError}
            converted={cleanRate(rate) ? convertMinor(total, d, digits(home!), cleanRate(rate)!) : null} toDigits={digits(home!)} />
        )}
        {home && !foreign && existing?.conversion && (
          <p className="small muted">{t('Paid as {amount}. Change the amount here in {home}, or delete and add it again to change the foreign amount.',
            { amount: formatMoney(existing.conversion.totalMinor, existing.conversion.currency, digits(existing.conversion.currency)), home })}</p>
        )}
        {home && !foreign && !existing && (
          <p className="small muted">{t('Trip mode is on: pick the currency you paid in, and it\'s turned into {home} at that day\'s rate.', { home })}</p>
        )}
        <div className="grid2">
          <Field label={t('Category')}>
            <select value={category} onChange={(e) => setCategory(e.target.value)}>
              {CATEGORIES.map((c) => <option key={c} value={c}>{t(c[0].toUpperCase() + c.slice(1))}</option>)}
            </select>
          </Field>
          <Field label={t('Repeats')}>
            <select value={repeat} onChange={(e) => setRepeat(e.target.value)}>
              {REPEATS.map((r) => <option key={r} value={r}>{r === 'NONE' ? t('Does not repeat') : t(r[0] + r.slice(1).toLowerCase())}</option>)}
            </select>
          </Field>
        </div>

        <h3>{t('Who paid?')}</h3>
        <label className="inline-check"><input type="checkbox" checked={multiPay} onChange={(e) => setMultiPay(e.target.checked)} /> {t('More than one person paid')}</label>
        {!multiPay ? (
          <select value={payer} onChange={(e) => setPayer(e.target.value)} aria-label={t('Who paid')} className="field">
            {people.map((p) => <option key={p.id} value={p.id}>{nameOf(p.id)}</option>)}
          </select>
        ) : (
          <div className="splitgrid field">
            {people.map((p) => (
              <PersonRow key={p.id} label={nameOf(p.id)}>
                <input inputMode="decimal" value={payAmounts[p.id] ?? ''} placeholder="0" aria-label={t('{name} paid', { name: p.displayName })}
                  onChange={(e) => setPayAmounts({ ...payAmounts, [p.id]: e.target.value })} />
                <span />
              </PersonRow>
            ))}
          </div>
        )}

        <h3>{t('How should it be split?')}</h3>
        <div className="tabs" role="group" aria-label={t('Split method')}>
          {SPLITS.map((s) => (
            <button key={s.type} type="button" aria-pressed={mode === s.type} className={mode === s.type ? 'on' : ''}
              onClick={() => { setMode(s.type); setValues({}); }}>{t(s.label)}</button>
          ))}
        </div>
        <p className="muted small">{t(hint)}</p>

        {mode !== 'ITEMS' && (
          <div className="chips field" role="group" aria-label={t('Split among')}>
            <button type="button" className="chip" onClick={() => setIncluded(Object.fromEntries(people.map((p) => [p.id, true])))}>{t('Everyone')}</button>
            {people.map((p) => (
              <button key={p.id} type="button" className={`chip${isIn(p.id) ? ' on' : ''}`} aria-pressed={isIn(p.id)}
                onClick={() => setIncluded({ ...Object.fromEntries(people.map((x) => [x.id, isIn(x.id)])), [p.id]: !isIn(p.id) })}>
                {nameOf(p.id)}
              </button>
            ))}
          </div>
        )}

        {mode === 'ITEMS' ? (
          <ItemsEditor items={items} setItems={setItems} people={people} nameOf={nameOf} currency={currency} d={d}
            total={total} result={itemResult && !('error' in itemResult) ? itemResult : null} />
        ) : (
          <div className="splitgrid">
            <span className="head">{t('Person')}</span>
            <span className="head">{mode === 'EQUAL' ? '' : mode === 'PERCENT' ? t('Percent') : mode === 'SHARES' ? t('Shares') : mode === 'ADJUSTMENT' ? t('+/- extra') : t('Amount')}</span>
            <span className="head right">{t('Owes')}</span>
            {people.map((p) => (
              <PersonRow key={p.id} label={
                <label className="inline-check">
                  <input type="checkbox" checked={isIn(p.id)} onChange={(e) => setIncluded({ ...included, [p.id]: e.target.checked })} />
                  {nameOf(p.id)}
                </label>
              }>
                {mode === 'EQUAL' ? <span /> : (
                  <input value={values[p.id] ?? ''} disabled={!isIn(p.id)} inputMode="decimal" aria-label={t('Value for {name}', { name: p.displayName })}
                    placeholder={mode === 'SHARES' ? '1' : '0'} onChange={(e) => setValues({ ...values, [p.id]: e.target.value })} />
                )}
                <span className="right amount">{preview && Number.isFinite(preview[p.id]) ? formatMoney(preview[p.id], currency, d) : '–'}</span>
              </PersonRow>
            ))}
          </div>
        )}
        {mode === 'EQUAL' && (
          <LeaveOut items={leaveOut} setItems={setLeaveOut} people={parts} nameOf={nameOf} />
        )}
        {itemResult && 'error' in itemResult && <p className="small owe" role="status">{itemResult.error}</p>}
        <div className="field" />
        <Field label={t('Notes')} hint={t('Only people in this expense can see notes.')}>
          <textarea value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1000} />
        </Field>
      </form>
    </Modal>
  );
}

/** "600 for dinner with Riya and Arjun, I paid" fills the form. Read on this device; nothing is sent anywhere. */
function QuickAdd({ onFill, note }: { onFill: (text: string) => void; note: string | null }) {
  const [text, setText] = useState('');
  return (
    <div className="quick-add">
      <label htmlFor="quick-add-input" className="small"><b>{t('Type it in plain words')}</b></label>
      <div className="row">
        <input id="quick-add-input" value={text} onChange={(e) => setText(e.target.value)} maxLength={200}
          placeholder={t('600 for dinner with Riya and Arjun, I paid')}
          onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); if (text.trim()) onFill(text); } }} />
        <button type="button" className="btn sm" onClick={() => text.trim() && onFill(text)}>{t('Fill in')}</button>
      </div>
      {note && <p className="small muted" role="status">{note}</p>}
    </div>
  );
}

function ItemsEditor({ items, setItems, people, nameOf, currency, d, total, result }: {
  items: Item[]; setItems: (f: (x: Item[]) => Item[]) => void; people: UserSummary[]; nameOf: (id: string) => string;
  currency: string; d: number; total: number | null; result: { shares: Record<string, number>; subtotals: Record<string, number>; extrasMinor: number } | null;
}) {
  const upd = (id: number, f: (i: Item) => Item) => setItems((x) => x.map((i) => (i.id === id ? f(i) : i)));
  const itemsSum = items.reduce((a, i) => a + (parseMinor(i.amount || '0', d) ?? 0), 0);
  return (
    <div className="items-editor" data-testid="items-editor">
      {items.length === 0 && <p className="small muted">{t('Scan the bill to fill these in, or add the items yourself.')}</p>}
      {items.map((it) => (
        <fieldset key={it.id} className="item-row">
          <legend className="sr-only">{it.name || t('Item')}</legend>
          <div className="row">
            <input value={it.name} onChange={(e) => upd(it.id, (i) => ({ ...i, name: e.target.value }))} aria-label={t('Item name')} placeholder={t('Item')} maxLength={60} />
            <input value={it.amount} onChange={(e) => upd(it.id, (i) => ({ ...i, amount: e.target.value }))} aria-label={t('Price of {item}', { item: it.name || t('item') })} inputMode="decimal" className="item-amount" />
            <button type="button" className="linkbtn" onClick={() => setItems((x) => x.filter((i) => i.id !== it.id))} aria-label={t('Remove {item}', { item: it.name || t('item') })}>✕</button>
          </div>
          <div className="chips">
            {people.map((p) => {
              const on = it.people.includes(p.id);
              return (
                <button key={p.id} type="button" className={`chip sm${on ? ' on' : ''}`} aria-pressed={on}
                  aria-label={t('{name} had {item}', { name: nameOf(p.id), item: it.name || t('item') })}
                  onClick={() => upd(it.id, (i) => ({ ...i, people: on ? i.people.filter((x) => x !== p.id) : [...i.people, p.id] }))}>
                  {nameOf(p.id)}
                </button>
              );
            })}
            <button type="button" className="chip sm ghost" onClick={() => upd(it.id, (i) => ({ ...i, people: people.map((p) => p.id) }))}>{t('Shared by all')}</button>
          </div>
        </fieldset>
      ))}
      <button type="button" className="btn sm ghost" onClick={() => setItems((x) => [...x, { id: nextItem++, name: '', amount: '', people: [] }])}>{t('+ Add an item')}</button>
      {total != null && items.length > 0 && (
        <p className="small muted">
          {t('Items come to {items}. The bill total is {total}, so {extra} of tax, service and tip is shared in proportion.', {
            items: formatMoney(itemsSum, currency, d), total: formatMoney(total, currency, d), extra: formatMoney(total - itemsSum, currency, d) })}
        </p>
      )}
      {result && (
        <ul className="item-shares" aria-label={t('What each person pays')}>
          {Object.entries(result.shares).map(([id, v]) => (
            <li key={id}><span>{nameOf(id)}</span><span className="amount">{formatMoney(v, currency, d)}</span></li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** In an even split, take out an item that some people didn't share: it is split only among the rest. */
function LeaveOut({ items, setItems, people, nameOf }: { items: Item[]; setItems: (f: (x: Item[]) => Item[]) => void;
  people: UserSummary[]; nameOf: (id: string) => string }) {
  const upd = (id: number, f: (i: Item) => Item) => setItems((x) => x.map((i) => (i.id === id ? f(i) : i)));
  return (
    <div className="leave-out">
      {items.map((it) => (
        <fieldset key={it.id} className="item-row">
          <legend className="small">{t("An item not everyone shared")}</legend>
          <div className="row">
            <input value={it.name} onChange={(e) => upd(it.id, (i) => ({ ...i, name: e.target.value }))} aria-label={t('Item name')} placeholder={t('Drinks')} maxLength={60} />
            <input value={it.amount} onChange={(e) => upd(it.id, (i) => ({ ...i, amount: e.target.value }))} aria-label={t('Price of {item}', { item: it.name || t('item') })} inputMode="decimal" className="item-amount" placeholder="0" />
            <button type="button" className="linkbtn" onClick={() => setItems((x) => x.filter((i) => i.id !== it.id))} aria-label={t('Remove {item}', { item: it.name || t('item') })}>✕</button>
          </div>
          <div className="small muted">{t("Who didn't have it?")}</div>
          <div className="chips">
            {people.map((p) => {
              const on = it.people.includes(p.id);
              return (
                <button key={p.id} type="button" className={`chip sm${on ? ' on' : ''}`} aria-pressed={on}
                  onClick={() => upd(it.id, (i) => ({ ...i, people: on ? i.people.filter((x) => x !== p.id) : [...i.people, p.id] }))}>
                  {nameOf(p.id)}
                </button>
              );
            })}
          </div>
        </fieldset>
      ))}
      <button type="button" className="linkbtn small" onClick={() => setItems((x) => [...x, { id: nextItem++, name: '', amount: '', people: [] }])}>
        {t("Someone didn't share an item? Leave it out for them")}
      </button>
    </div>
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
function ScanBox({ scan, onScanned, onAttachChange, onSplitByItem }: {
  scan: { file: File; result: ScanResult; attach: boolean } | null;
  onScanned: (f: File, r: ScanResult) => void;
  onAttachChange: (attach: boolean) => void;
  onSplitByItem: () => void;
}) {
  const status = useQuery({ queryKey: ['scan-status'], queryFn: () => get<{ enabled: boolean }>('/api/receipts/scan/status'), staleTime: Infinity });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (!status.data?.enabled) return null;

  async function pick(file: File | undefined) {
    if (!file) return;
    setError(null);
    if (file.size > 5 * 1024 * 1024) return setError(t('That photo is over 5 MB. Try a smaller one.'));
    setBusy(true);
    try {
      const form = new FormData();
      form.append('file', file);
      const r = await api<ScanResult>('POST', '/api/receipts/scan', undefined, { form });
      if (r.totalMinor == null && !r.merchant) setError(t("We couldn't read much from that photo. Try a sharper, straight-on picture, or type it in."));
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
          {busy ? t('Reading the bill…') : scan ? t('Scan another') : t('📷 Scan a receipt')}
          <input type="file" accept="image/jpeg,image/png" capture="environment" disabled={busy}
            onChange={(e) => { pick(e.target.files?.[0]); e.target.value = ''; }} data-testid="scan-input" />
        </label>
        <span className="small muted grow">
          {r ? (r.totalFromLabel ? t('Filled in from the bill. Check it before you save.') : t('Filled in from the bill, but no "Total" line was found. Check the amount.'))
            : t("We fill in the amount, date and shop. The photo is read on Splitmint's server and isn't kept unless you attach it.")}
        </span>
        {scan && (
          <label className="inline-check small"><input type="checkbox" checked={scan.attach} onChange={(e) => onAttachChange(e.target.checked)} /> {t('Attach photo as receipt')}</label>
        )}
      </div>
      <ErrorBox error={error} />
      {r && r.items.length > 0 && (
        <div className="scan-items-box">
          <ul className="scan-items" aria-label={t('Items read from the bill')}>
            {r.items.slice(0, 12).map((it, i) => <li key={i}>{it.name} · {(it.amountMinor / 100).toFixed(2)}</li>)}
          </ul>
          <button type="button" className="btn sm" onClick={onSplitByItem}>{t('Split by item')}</button>
        </div>
      )}
    </>
  );
}

/** The exchange-rate box under the amount in trip mode. */
function FxBox({ from, to, rate, setRate, fetched, loading, failed, converted, toDigits }: {
  from: string; to: string; rate: string; setRate: (v: string) => void; fetched: FxRate | null; loading: boolean; failed: boolean;
  converted: number | null; toDigits: number;
}) {
  const fromBank = fetched && fetched.rate === rate;
  return (
    <div className="fx-box" data-testid="fx-box">
      <div className="grid3">
        <Field label={t('1 {from} in {to}', { from, to })}>
          <input inputMode="decimal" value={rate} onChange={(e) => setRate(e.target.value)} placeholder={loading ? t('Getting the rate…') : '0.00'} />
        </Field>
        <div className="field">
          <span className="small muted">{t('Saved as')}</span>
          <div className="amount big" aria-live="polite">{converted != null ? formatMoney(converted, to, toDigits) : '–'}</div>
        </div>
      </div>
      <p className="small muted">
        {fromBank
          ? t('European Central Bank rate for {date}, via Frankfurter. You can type the rate on your bill or card statement instead.', { date: fetched!.rateDate })
          : failed
            ? t('The day\'s rate couldn\'t be fetched just now. Type the rate from your bill or card statement.')
            : fetched ? t('Using the rate you typed.') : loading ? t('Getting the rate…') : ''}
      </p>
    </div>
  );
}
