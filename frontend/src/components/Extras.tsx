// Round four screens: budgets, UPI payments waiting for confirmation, edits waiting for approval,
// "why do I owe this?", edit history and the Splitwise import.
import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { errorText, get, post, put, api } from '../lib/api';
import { nameOf, useCurrencies } from '../lib/hooks';
import { parseMinor, toInput } from '../lib/money';
import { t } from '../lib/i18n';
import type { Explanation, GroupDetail, HistoryEntry, ImportPreview, Me, PendingChange, PendingPayment, UserSummary } from '../lib/types';
import { DateChip, ErrorBox, Field, Modal, Money, when } from './ui';

// ------------------------------------------------------------------ budgets

/** The bar and warning on a table's page. */
export function BudgetBar({ d }: { d: GroupDetail }) {
  const b = d.budget;
  if (!b) return null;
  const over = b.spentMinor > b.amountMinor;
  return (
    <div className={`budget ${b.level >= 100 ? 'over' : b.level >= 80 ? 'near' : ''}`}>
      <div className="spread small">
        <span>{t('Budget')}: <Money minor={b.spentMinor} currency={b.currency} /> {t('of')} <Money minor={b.amountMinor} currency={b.currency} /></span>
        <b>{b.percent}%</b>
      </div>
      <progress max={100} value={Math.min(b.percent, 100)} aria-label={t('Share of the budget used')} />
      {b.level >= 80 && (
        <p className="small budget-note" role="status">
          {over
            ? <>{t('This table has gone over its budget by')} <Money minor={b.spentMinor - b.amountMinor} currency={b.currency} /></>
            : t('This table has used {percent}% of its budget.', { percent: String(b.percent) })}
        </p>
      )}
    </div>
  );
}

/** Set, change or remove a table's budget (Settings tab). */
export function BudgetCard({ d }: { d: GroupDetail }) {
  const qc = useQueryClient();
  const { list, digits } = useCurrencies();
  const [currency, setCurrency] = useState(d.budget?.currency ?? d.group.defaultCurrency);
  const [amount, setAmount] = useState(d.budget ? toInput(d.budget.amountMinor, digits(d.budget.currency)) : '');
  const [error, setError] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: (remove: boolean) => {
      const minor = remove ? null : parseMinor(amount, digits(currency));
      if (!remove && (minor === null || minor <= 0)) throw new Error(t('Enter an amount greater than zero'));
      return put(`/api/groups/${d.group.id}/budget`, { amountMinor: minor, currency });
    },
    onSuccess: (_, remove) => { setError(null); setMsg(remove ? t('Budget removed') : t('Budget saved')); if (remove) setAmount(''); qc.invalidateQueries({ queryKey: ['group', d.group.id] }); },
    onError: (e) => setError(e instanceof Error && !('status' in e) ? e.message : errorText(e)),
  });
  return (
    <div className="card">
      <h3>{t('Budget')}</h3>
      <p className="muted small">{t('Everyone at the table sees a warning at 80% and again if spending goes over. Settle-up payments don\'t count as spending.')}</p>
      {msg && <div className="notice" role="status">{msg}</div>}
      <ErrorBox error={error} />
      <form className="row wrap" onSubmit={(e) => { e.preventDefault(); setMsg(null); save.mutate(false); }}>
        <Field label={t('Amount')}><input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} placeholder="20000" /></Field>
        <Field label={t('Currency')}>
          <select value={currency} onChange={(e) => setCurrency(e.target.value)}>
            {list.map((c) => <option key={c.code} value={c.code}>{c.code}</option>)}
          </select>
        </Field>
        <div className="row">
          <button className="btn" disabled={save.isPending}>{t('Save budget')}</button>
          {d.budget && <button type="button" className="btn ghost" onClick={() => { setMsg(null); save.mutate(true); }}>{t('Remove')}</button>}
        </div>
      </form>
    </div>
  );
}

// ------------------------------------------------------------------ UPI payments waiting

export function PendingPayments({ me, people, groupId }: { me: Me; people?: UserSummary[]; groupId?: string }) {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['payments', 'pending'], queryFn: () => get<PendingPayment[]>('/api/payments/pending') });
  const [error, setError] = useState<string | null>(null);
  const answer = useMutation({
    mutationFn: ({ id, arrived }: { id: string; arrived: boolean }) => post(`/api/payments/${id}/answer`, { arrived }),
    onSuccess: () => { setError(null); qc.invalidateQueries(); },
    onError: (e) => setError(errorText(e)),
  });
  const items = (q.data ?? []).filter((p) => !groupId || p.groupId === groupId);
  if (!items.length) return null;
  const who = (id: string, fallback: string) => (id === me.id ? t('You') : people ? nameOf(people, id) : fallback);
  return (
    <section className="card flush" aria-labelledby="pending-pay-title">
      <h3 className="card-head" id="pending-pay-title">{t('UPI payments to confirm')}</h3>
      <ErrorBox error={error} />
      <ul className="list">
        {items.map((p) => {
          const toMe = p.toUserId === me.id;
          return (
            <li key={p.id}>
              <span className="grow small">
                {toMe
                  ? t('{name} says they paid you', { name: who(p.fromUserId, p.fromName) })
                  : t('You paid {name}', { name: who(p.toUserId, p.toName) })}{' '}
                <Money minor={p.amountMinor} currency={p.currency} />
                {p.groupName && <span className="muted"> · {p.groupName}</span>}
                <br />
                <span className="muted">
                  {p.status === 'DISPUTED'
                    ? toMe ? t('You said it didn\'t arrive. It doesn\'t count.') : t('{name} says it didn\'t arrive. Check your UPI app, then delete it or pay again.', { name: who(p.toUserId, p.toName) })
                    : toMe ? t('Check your bank or UPI app. It counts once you confirm.') : t('Waiting for {name} to confirm. It counts once they do.', { name: who(p.toUserId, p.toName) })}
                </span>
              </span>
              {toMe && p.status === 'PENDING' && (
                <span className="row">
                  <button className="btn sm" onClick={() => answer.mutate({ id: p.id, arrived: true })}>{t('Got it')}</button>
                  <button className="btn sm ghost" onClick={() => answer.mutate({ id: p.id, arrived: false })}>{t('Didn\'t arrive')}</button>
                </span>
              )}
              {toMe && p.status === 'DISPUTED' && (
                <button className="btn sm ghost" onClick={() => answer.mutate({ id: p.id, arrived: true })}>{t('It arrived after all')}</button>
              )}
              {!toMe && <Link className="btn sm ghost" to={`/expenses/${p.id}`}>{t('View')}</Link>}
            </li>
          );
        })}
      </ul>
    </section>
  );
}

// ------------------------------------------------------------------ edits waiting for approval

export function ChangeRequestView({ c, people, onDone }: { c: PendingChange; people: UserSummary[]; onDone?: () => void }) {
  const qc = useQueryClient();
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const decide = useMutation({
    mutationFn: (approve: boolean) => post<{ status: string }>(`/api/changes/${c.id}/${approve ? 'approve' : 'reject'}`),
    onSuccess: (r) => {
      setError(null);
      if (r.status === 'STALE') setNote(t('The expense changed after this was asked for, so nothing was applied. Ask for the change again.'));
      qc.invalidateQueries();
      onDone?.();
    },
    onError: (e) => setError(errorText(e)),
  });
  return (
    <div className="change-request" role="group" aria-label={t('Change waiting for approval')}>
      <p className="small">
        <b>{c.mine ? t('You') : nameOf(people, c.requestedBy)}</b>{' '}
        {c.kind === 'DELETE' ? t('asked to delete "{what}"', { what: c.description }) : t('asked to change "{what}"', { what: c.description })}
        <span className="muted"> · {when(c.requestedAt)}</span>
      </p>
      {c.kind === 'EDIT' && <ul className="changes small">{c.changes.map((x, i) => <li key={i}>{x}</li>)}</ul>}
      {note && <div className="notice" role="status">{note}</div>}
      <ErrorBox error={error} />
      <div className="row">
        {c.canDecide && <button className="btn sm" onClick={() => decide.mutate(true)} disabled={decide.isPending}>{t('Approve')}</button>}
        {c.canDecide && <button className="btn sm ghost" onClick={() => decide.mutate(false)} disabled={decide.isPending}>{t('Turn down')}</button>}
        {c.mine && <button className="btn sm ghost" onClick={() => decide.mutate(false)} disabled={decide.isPending}>{t('Cancel my request')}</button>}
        {!c.canDecide && !c.mine && <span className="muted small">{t('Someone in this expense, or the table\'s owner, can approve it.')}</span>}
      </div>
    </div>
  );
}

export function TableChanges({ groupId }: { groupId: string }) {
  const q = useQuery({ queryKey: ['changes', groupId], queryFn: () => get<{ changes: PendingChange[]; people: UserSummary[] }>(`/api/groups/${groupId}/changes`) });
  if (!q.data?.changes.length) return null;
  return (
    <div className="card">
      <h3>{t('Changes waiting for approval')}</h3>
      <div className="stack">
        {q.data.changes.map((c) => (
          <div key={c.id}>
            <Link to={`/expenses/${c.expenseId}`} className="small">{c.description}</Link>
            <ChangeRequestView c={c} people={q.data.people} />
          </div>
        ))}
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ why do I owe this?

export function WhyButton({ withId, name, groupId, label }: { withId: string; name: string; groupId?: string; label?: string }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button className="btn sm ghost" onClick={(e) => { e.preventDefault(); e.stopPropagation(); setOpen(true); }}
              aria-label={t('Why? See every expense with {name}', { name })}>{label ?? t('Why?')}</button>
      {open && <WhyModal withId={withId} name={name} groupId={groupId} onClose={() => setOpen(false)} />}
    </>
  );
}

export function WhyModal({ withId, name, groupId, onClose }: { withId: string; name: string; groupId?: string; onClose: () => void }) {
  const q = useQuery({
    queryKey: ['explain', withId, groupId ?? ''],
    queryFn: () => get<Explanation>(`/api/balances/explain?with=${withId}${groupId ? `&groupId=${groupId}` : ''}`),
  });
  const x = q.data;
  const differs = x && !groupId && JSON.stringify(x.total) !== JSON.stringify(x.balance);
  return (
    <Modal title={t('Between you and {name}', { name })} onClose={onClose}>
      {q.isError && <ErrorBox error={errorText(q.error)} />}
      {!x ? <p className="muted">{t('Loading…')}</p> : (
        <div className="stack">
          <p>
            {!x.total.length ? t('These expenses cancel out.') : x.total.map((a) => (
              <span key={a.currency} className="why-total">
                {a.amount > 0 ? t('{name} owes you', { name }) : t('You owe {name}', { name })} <Money minor={a.amount} currency={a.currency} signed />{' '}
              </span>
            ))}
          </p>
          {differs && (
            <p className="muted small">
              {t('Your overview shows a different figure because these tables combine debts to cut the number of payments: {tables}. The total each person gets back or owes there stays the same.',
                { tables: x.simplifiedGroups.map((g) => g.name).join(', ') })}
            </p>
          )}
          {x.truncated && <p className="muted small">{t('Showing the latest 500. The running total still includes everything before them.')}</p>}
          <div className="table-scroll"><table className="why">
            <caption className="sr-only">{t('Every expense and payment between you and {name}, oldest first', { name })}</caption>
            <thead>
              <tr><th scope="col">{t('Date')}</th><th scope="col">{t('What')}</th><th scope="col" className="right">{t('Effect')}</th><th scope="col" className="right">{t('Running total')}</th></tr>
            </thead>
            <tbody>
              {x.lines.map((l) => (
                <tr key={l.expenseId + l.currency}>
                  <td><DateChip date={l.date} /></td>
                  <td>
                    <Link to={`/expenses/${l.expenseId}`} onClick={onClose}>{l.kind === 'PAYMENT' ? t('Payment') : l.description}</Link>
                    {l.groupName && <div className="muted small">{l.groupName}</div>}
                  </td>
                  <td className="right"><Money minor={l.amountMinor} currency={l.currency} signed />
                    <div className="muted small">{l.amountMinor > 0 ? t('{name} owes you', { name }) : t('you owe')}</div></td>
                  <td className="right"><Money minor={l.runningMinor} currency={l.currency} signed /></td>
                </tr>
              ))}
            </tbody>
          </table></div>
          {!!x.notCounted.length && (
            <div>
              <h3>{t('Not counted yet')}</h3>
              <ul className="small">
                {x.notCounted.map((n) => (
                  <li key={n.expenseId}>
                    <Link to={`/expenses/${n.expenseId}`} onClick={onClose}><Money minor={n.amountMinor} currency={n.currency} /></Link>{' '}
                    {n.fromUserId === withId ? t('from {name}', { name }) : t('to {name}', { name })} ·{' '}
                    {n.status === 'DISPUTED' ? t('marked as not arrived') : t('waiting for confirmation')}
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}

// ------------------------------------------------------------------ edit history

export function HistoryCard({ expenseId, people, meId }: { expenseId: string; people: UserSummary[]; meId: string }) {
  const q = useQuery({ queryKey: ['history', expenseId], queryFn: () => get<{ entries: HistoryEntry[]; people: UserSummary[] }>(`/api/expenses/${expenseId}/history`) });
  if (!q.data?.entries.length) return null;
  const all = [...people, ...q.data.people];
  const verb: Record<string, string> = { ADDED: t('added'), EDITED: t('changed'), DELETED: t('deleted'), RESTORED: t('restored'), IMPORTED: t('imported') };
  return (
    <div className="card">
      <h3>{t('History')}</h3>
      <ol className="history">
        {q.data.entries.map((h) => (
          <li key={h.version + h.action + h.changedAt}>
            <p className="small">
              <b>{nameOf(all, h.changedBy, meId)}</b> {verb[h.action] ?? h.action.toLowerCase()}
              {h.approvedBy && <> · {t('approved by {name}', { name: nameOf(all, h.approvedBy, meId) })}</>}
              <span className="muted"> · {when(h.changedAt)}</span>
            </p>
            {h.action !== 'DELETED' && h.action !== 'RESTORED' && <ul className="changes small">{h.changes.map((c, i) => <li key={i}>{c}</li>)}</ul>}
          </li>
        ))}
      </ol>
    </div>
  );
}

// ------------------------------------------------------------------ Splitwise import

export function ImportCard({ d }: { d: GroupDetail }) {
  const qc = useQueryClient();
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<ImportPreview | null>(null);
  const [mapping, setMapping] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const { digits } = useCurrencies();

  async function load(f: File | null) {
    setFile(f); setPreview(null); setError(null); setDone(null);
    if (!f) return;
    if (f.size > 1024 * 1024) { setError(t('The file is larger than 1 MB. Export one group at a time.')); return; }
    const form = new FormData();
    form.append('file', f);
    setBusy(true);
    try {
      const p = await api<ImportPreview>('POST', `/api/imports/splitwise/preview?groupId=${d.group.id}`, undefined, { form });
      setPreview(p);
      const m: Record<string, string> = {};
      p.people.forEach((x) => { if (x.used && x.suggestedUserId) m[x.name] = x.suggestedUserId; });
      setMapping(m);
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  async function commit() {
    if (!file || !preview) return;
    const form = new FormData();
    form.append('file', file);
    form.append('mapping', JSON.stringify(mapping));
    setBusy(true);
    try {
      const r = await api<{ expenses: number; payments: number }>('POST', `/api/imports/splitwise/commit?groupId=${d.group.id}`, undefined, { form });
      setDone(t('Imported {e} expenses and {p} payments.', { e: String(r.expenses), p: String(r.payments) }));
      setPreview(null); setFile(null);
      qc.invalidateQueries();
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }

  const used = preview?.people.filter((p) => p.used) ?? [];
  const chosen = used.map((p) => mapping[p.name]).filter(Boolean);
  const ready = preview && !preview.alreadyImported && used.every((p) => mapping[p.name]) && new Set(chosen).size === chosen.length;
  return (
    <div className="card">
      <h3>{t('Import from Splitwise')}</h3>
      <p className="muted small">
        {t('In Splitwise, open the group or friend, choose Export as spreadsheet, and pick the CSV file here. Nothing is saved until you match the names and press Import.')}
      </p>
      {done && <div className="notice" role="status">{done}</div>}
      <ErrorBox error={error} />
      <Field label={t('CSV file from Splitwise')}>
        <input type="file" accept=".csv,text/csv" onChange={(e) => load(e.target.files?.[0] ?? null)} disabled={busy} />
      </Field>
      {preview && (
        <div className="stack">
          <p className="small">
            {t('{e} expenses and {p} payments from {from} to {to}.', { e: String(preview.expenses), p: String(preview.payments), from: preview.from, to: preview.to })}{' '}
            {preview.skipped > 0 && t('{n} rows where nobody owes anybody will be left out.', { n: String(preview.skipped) })}{' '}
            {preview.totalsChecked && t('The totals line matches the rows.')}
          </p>
          {preview.alreadyImported && <div className="error" role="alert">{t('This file was already imported into this table.')}</div>}
          <div className="table-scroll"><table className="why">
            <caption className="sr-only">{t('First rows of the file')}</caption>
            <tbody>
              {preview.sample.map((r, i) => (
                <tr key={i}><td>{r.date}</td><td>{r.payment ? t('Payment') : r.description}</td>
                  <td className="right">{r.currency} {toInput(r.costMinor, digits(r.currency))}</td></tr>
              ))}
            </tbody>
          </table></div>
          <h4>{t('Who is who?')}</h4>
          {used.map((p) => (
            <Field key={p.name} label={p.name}>
              <select value={mapping[p.name] ?? ''} onChange={(e) => setMapping({ ...mapping, [p.name]: e.target.value })}>
                <option value="">{t('Choose someone at this table')}</option>
                {preview.members.map((m) => <option key={m.id} value={m.id}>{m.displayName}</option>)}
              </select>
            </Field>
          ))}
          {preview.people.some((p) => !p.used) && (
            <p className="muted small">{t('Not needed, because no row uses them: {names}', { names: preview.people.filter((p) => !p.used).map((p) => p.name).join(', ') })}</p>
          )}
          {!ready && !preview.alreadyImported && chosen.length !== new Set(chosen).size && <p className="small owe">{t('Two names are matched to the same person.')}</p>}
          <button className="btn" onClick={commit} disabled={!ready || busy}>{t('Import {n} rows', { n: String(preview.expenses + preview.payments) })}</button>
        </div>
      )}
    </div>
  );
}
