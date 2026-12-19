import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { del, errorText, get, patch, post } from '../lib/api';
import { nameOf, useCurrencies } from '../lib/hooks';
import { GROUP_KINDS, type GroupDetail, type Me } from '../lib/types';
import { Avatar, BalanceLine, Empty, ErrorBox, Field, Money } from '../components/ui';
import ExpenseFeed from '../components/ExpenseFeed';
import SettleForm from '../components/SettleForm';
import { KIND_ICON } from './Groups';
import RemindButton from '../components/RemindButton';
import { InsightsView } from './Insights';
import { BudgetBar, BudgetCard, ImportCard, PendingPayments, TableChanges, WhyButton } from '../components/Extras';
import { t } from '../lib/i18n';
import { InviteLinkCard } from '../components/Invite';

type Tab = 'expenses' | 'balances' | 'insights' | 'people' | 'settings';
const TAB_LABEL: Record<Tab, string> = { expenses: 'Expenses', balances: 'Balances', insights: 'Insights', people: 'People', settings: 'Settings' };

export default function GroupPage({ me }: { me: Me }) {
  const { id = '' } = useParams();
  const [tab, setTab] = useState<Tab>('expenses');
  const [settle, setSettle] = useState<null | { from: string; to: string; currency: string; amount: number } | 'blank'>(null);
  const [showDeleted, setShowDeleted] = useState(false);
  const g = useQuery({ queryKey: ['group', id], queryFn: () => get<GroupDetail>(`/api/groups/${id}`) });

  if (g.isError) return <Empty title={t('Table not found')}><p>{t('It may have been deleted, or you\'re not at this table.')}</p></Empty>;
  if (!g.data) return <div className="empty">{t('Loading…')}</div>;
  const d = g.data;

  return (
    <div className="stack">
      <div className="card">
        <div className="spread wrap">
          <div className="row">
            <span className="cat" aria-hidden="true">{KIND_ICON[d.group.kind] ?? '🪙'}</span>
            <div>
              <h1 className="tight">{d.group.name}</h1>
              <div className="muted small">{t('{n} people', { n: String(d.people.length) })} · <BalanceLine amounts={d.myBalance} /></div>
            </div>
          </div>
          <div className="row wrap">
            <button className="btn ghost" onClick={() => setSettle('blank')}>{t('Settle up')}</button>
            <a className="btn ghost" href={`/api/groups/${id}/export.csv`} download>{t('Export CSV')}</a>
          </div>
        </div>
        <BudgetBar d={d} />
      </div>

      <div className="tabs" role="tablist">
        {(['expenses', 'balances', 'insights', 'people', 'settings'] as Tab[]).map((x) => (
          <button key={x} role="tab" aria-selected={tab === x} className={tab === x ? 'on' : ''} onClick={() => setTab(x)}>
            {t(TAB_LABEL[x])}
          </button>
        ))}
      </div>

      {tab === 'expenses' && <TableChanges groupId={id} />}
      {tab === 'expenses' && (
        <div className="card flush">
          <div className="spread card-head">
            <h2>{t('Expenses')}</h2>
            <label className="inline-check small"><input type="checkbox" checked={showDeleted} onChange={(e) => setShowDeleted(e.target.checked)} /> {t('Show deleted')}</label>
          </div>
          <ExpenseFeed me={me} query={`groupId=${id}`} includeDeleted={showDeleted} />
        </div>
      )}
      {tab === 'balances' && <PendingPayments me={me} people={d.people} groupId={id} />}

      {tab === 'balances' && <Balances d={d} me={me} onSettle={(x) => setSettle(x)} />}
      {tab === 'insights' && <InsightsView me={me} groupId={id} defaultCurrency={d.group.defaultCurrency} />}
      {tab === 'people' && <People d={d} me={me} />}
      {tab === 'people' && d.iAmOwner && <InviteLinkCard d={d} />}
      {tab === 'settings' && <Settings d={d} />}

      {settle && (
        <SettleForm me={me} people={d.people} groupId={id} initial={settle === 'blank' ? undefined : settle} onClose={() => setSettle(null)} />
      )}
    </div>
  );
}

function Balances({ d, me, onSettle }: { d: GroupDetail; me: Me; onSettle: (x: { from: string; to: string; currency: string; amount: number }) => void }) {
  const currencies = Object.keys(d.net);
  return (
    <div className="grid2">
      <div className="card flush">
        <h3 className="card-head">{d.group.simplifyDebts ? t('Fewest payments to settle') : t('Who owes whom')}</h3>
        {!d.debts.length ? <Empty title={t('Everyone is square')} /> : (
          <ul className="list">
            {d.debts.map((x, i) => (
              <li key={i}>
                <Avatar id={x.from} name={nameOf(d.people, x.from)} />
                <span className="grow small">
                  <b>{nameOf(d.people, x.from, me.id)}</b> {x.from === me.id ? 'pay' : 'pays'} <b>{nameOf(d.people, x.to, me.id)}</b>
                  <br /><Money minor={x.amount} currency={x.currency} className={x.from === me.id ? 'owe' : x.to === me.id ? 'back' : ''} />
                </span>
                {x.to === me.id && !d.people.find((p) => p.id === x.from)?.invited && (
                  <RemindButton to={x.from} name={nameOf(d.people, x.from)} groupId={d.group.id} />
                )}
                {(x.from === me.id || x.to === me.id) && (
                  <WhyButton withId={x.from === me.id ? x.to : x.from} name={nameOf(d.people, x.from === me.id ? x.to : x.from)} groupId={d.group.id} />
                )}
                {(x.from === me.id || x.to === me.id) && (
                  <button className="btn sm ghost" onClick={() => onSettle({ from: x.from, to: x.to, currency: x.currency, amount: x.amount })}>
                    {x.from === me.id && x.currency === 'INR' && d.people.find((p) => p.id === x.to)?.hasUpi ? t('Pay') : t('Record')}
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
        <p className="muted small card-foot">
          {d.group.simplifyDebts
            ? 'Debts are combined across the table, so some people pay someone they never shared a bill with. The totals each person gets back or owes are the same.'
            : 'Each pair settles what they shared directly. Turn on simpler payments in Settings to cut the number of transfers.'}
        </p>
      </div>
      <div className="card flush">
        <h3 className="card-head">{t('Each person\'s position')}</h3>
        <ul className="list">
          {d.people.map((p) => (
            <li key={p.id}>
              <Avatar id={p.id} name={p.displayName} />
              <span className="grow ellipsis">{p.id === me.id ? 'You' : p.displayName}{p.invited && <span className="pill grey">invited</span>}</span>
              {p.id !== me.id && <WhyButton withId={p.id} name={p.displayName} groupId={d.group.id} />}
              <span className="small right">
                {currencies.every((c) => !d.net[c][p.id]) ? <span className="muted">{t('settled up')}</span> : currencies.filter((c) => d.net[c][p.id]).map((c) => (
                  <div key={c}>
                    <span className={d.net[c][p.id] > 0 ? 'back' : 'owe'}>{d.net[c][p.id] > 0 ? 'gets back ' : 'owes '}</span>
                    <Money minor={d.net[c][p.id]} currency={c} signed />
                  </div>
                ))}
              </span>
            </li>
          ))}
        </ul>
      </div>
    </div>
  );
}

function People({ d, me }: { d: GroupDetail; me: Me }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  const [email, setEmail] = useState('');
  const [name, setName] = useState('');
  const [error, setError] = useState<string | null>(null);
  const add = useMutation({
    mutationFn: () => post(`/api/groups/${d.group.id}/members`, { email, name: name || null }),
    onSuccess: () => { setEmail(''); setName(''); setError(null); qc.invalidateQueries(); },
    onError: (e) => setError(errorText(e)),
  });
  async function remove(userId: string) {
    const leaving = userId === me.id;
    if (!confirm(leaving ? 'Leave this table? You need to be settled up first.' : 'Remove this person? They need to be settled up first.')) return;
    try {
      await del(`/api/groups/${d.group.id}/members/${userId}`);
      await qc.invalidateQueries();
      if (leaving) nav('/groups');
    } catch (e) {
      setError(errorText(e));
    }
  }
  const role = (id: string) => d.members.find((m) => m.userId === id)?.role;
  return (
    <div className="card">
      <ErrorBox error={error} />
      <ul className="list">
        {d.people.map((p) => (
          <li key={p.id}>
            <Avatar id={p.id} name={p.displayName} />
            <span className="grow">
              <span className="title">{p.id === me.id ? 'You' : p.displayName} {role(p.id) === 'OWNER' && <span className="pill">owner</span>} {p.invited && <span className="pill grey">invited</span>}</span>
              <span className="muted small">{p.email}</span>
            </span>
            {p.id !== me.id && <Link to={`/friends/${p.id}`} className="btn sm ghost">View</Link>}
            {(p.id === me.id || d.iAmOwner) && role(p.id) !== 'OWNER' && (
              <button className="btn sm danger" onClick={() => remove(p.id)}>{p.id === me.id ? 'Leave' : 'Remove'}</button>
            )}
          </li>
        ))}
      </ul>
      <h3 className="gap-top">{t('Add someone')}</h3>
      <form className="row wrap" onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
        <input className="grow" placeholder="Name" value={name} onChange={(e) => setName(e.target.value)} aria-label="Name" />
        <input className="grow" type="email" placeholder="email@example.com" value={email} onChange={(e) => setEmail(e.target.value)} aria-label="Email" required />
        <button className="btn" disabled={add.isPending}>{t('Add')}</button>
      </form>
    </div>
  );
}

function Settings({ d }: { d: GroupDetail }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  const { list } = useCurrencies();
  const [form, setForm] = useState({ name: d.group.name, kind: d.group.kind, defaultCurrency: d.group.defaultCurrency, simplifyDebts: d.group.simplifyDebts, editApproval: d.group.editApproval, tripMode: !!d.group.tripMode });
  const [msg, setMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => setMsg(null), [form]);
  async function save(e: React.FormEvent) {
    e.preventDefault();
    try {
      await patch(`/api/groups/${d.group.id}`, form);
      await qc.invalidateQueries();
      setMsg('Saved');
      setError(null);
    } catch (err) {
      setError(errorText(err));
    }
  }
  async function remove() {
    if (!confirm(`Delete "${d.group.name}" for everyone? Everyone has to be settled up first.`)) return;
    try {
      await del(`/api/groups/${d.group.id}`);
      await qc.invalidateQueries();
      nav('/groups');
    } catch (err) {
      setError(errorText(err));
    }
  }
  return (
    <div className="stack">
    <div className="card">
      <form onSubmit={save}>
        {msg && <div className="notice">{msg}</div>}
        <ErrorBox error={error} />
        <div className="grid2">
          <Field label="Name"><input value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} maxLength={80} /></Field>
          <Field label="Kind">
            <select value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })}>
              {GROUP_KINDS.map((k) => <option key={k} value={k}>{KIND_ICON[k]} {k[0] + k.slice(1).toLowerCase()}</option>)}
            </select>
          </Field>
          <Field label="Main currency">
            <select value={form.defaultCurrency} onChange={(e) => setForm({ ...form, defaultCurrency: e.target.value })}>
              {list.map((c) => <option key={c.code} value={c.code}>{c.code} · {c.name}</option>)}
            </select>
          </Field>
        </div>
        <label className="inline-check field">
          <input type="checkbox" checked={form.simplifyDebts} onChange={(e) => setForm({ ...form, simplifyDebts: e.target.checked })} />
          {t('Simpler payments: combine debts so the table settles in as few transfers as possible')}
        </label>
        <label className="inline-check field">
          <input type="checkbox" checked={form.editApproval} disabled={!d.iAmOwner} onChange={(e) => setForm({ ...form, editApproval: e.target.checked })} />
          {t('Ask for approval: edits and deletes wait until someone else in the expense, or the owner, approves them')}
          {!d.iAmOwner && <span className="muted small"> {t('(only the owner can change this)')}</span>}
        </label>
        <label className="inline-check field">
          <input type="checkbox" checked={form.tripMode} onChange={(e) => setForm({ ...form, tripMode: e.target.checked })} />
          {t('Trip mode: expenses paid in another currency are turned into {cur} at that day\'s exchange rate, so everyone settles in {cur}', { cur: form.defaultCurrency })}
        </label>
        <button className="btn">{t('Save changes')}</button>
      </form>
      {d.iAmOwner && (
        <div className="gap-top">
          <h3>Delete table</h3>
          <p className="muted small">Only the owner can do this, and only once everyone is settled up.</p>
          <button className="btn danger" onClick={remove}>Delete this table</button>
        </div>
      )}
    </div>
    <BudgetCard d={d} />
    <ImportCard d={d} />
    </div>
  );
}
