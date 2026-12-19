import { useState } from 'react';
import { Link } from 'react-router';
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import { errorText, get, post } from '../lib/api';
import { t } from '../lib/i18n';
import { ErrorBox, Field, when } from '../components/ui';

// The admin pages. They show counts and account status only: never expenses, amounts, balances,
// receipts or UPI IDs. The server enforces the same and checks every call for the admin role, and for
// two-step sign-in too when the server has ADMIN_REQUIRE_2FA switched on.

type Status = 'READY' | 'NOT_ADMIN' | 'NEEDS_TWO_STEP' | 'NEEDS_TWO_STEP_SIGN_IN';
interface Stats {
  accounts: number; confirmed: number; waitingForConfirmation: number; invitedOnly: number; locked: number;
  withTwoStep: number; signUpsLast7Days: number; signUpsLast30Days: number; activeLast7Days: number; activeLast30Days: number;
  tables: number; expenses: number; payments: number; signUpsByDay: { day: string; signUps: number }[];
}
interface Account {
  id: string; email: string; displayName: string; status: string; createdAt: string; twoStepOn: boolean;
  failedSignIns: number; pausedUntil: string | null; tables: number; lastSignIn: string | null; admin: boolean;
  canResendConfirmation: boolean;
}
interface LogEntry { id: number; event: string; email: string | null; ip: string | null; userAgent: string | null; detail: string | null; createdAt: string }

const STATUS_WORDS: Record<string, string> = {
  ACTIVE: 'Confirmed', PENDING_VERIFICATION: 'Waiting for email confirmation', INVITED: 'Invited, never signed up', DISABLED: 'Locked by an admin',
};

export default function AdminPage() {
  const status = useQuery({ queryKey: ['admin', 'status'], queryFn: () => get<{ status: Status; twoStepOn: boolean }>('/api/admin/status') });
  if (!status.data) return null;
  const s = status.data.status;
  if (s === 'NOT_ADMIN')
    return <div className="empty"><h2>{t('Nothing here')}</h2><p>{t("That page doesn't exist, or you don't have access to it.")}</p></div>;
  if (s !== 'READY')
    return (
      <div className="stack">
        <h1>{t('Admin')}</h1>
        <div className="card attention">
          <h2>{t('One more step')}</h2>
          <p>{s === 'NEEDS_TWO_STEP'
            ? t('The admin pages need two-step sign-in. Turn it on in Settings, then sign out and sign in again with your code.')
            : t('This sign-in used your password only. Sign out and sign in again with your two-step code to open the admin pages.')}</p>
          <Link to="/settings" className="btn">{t('Open Settings')}</Link>
        </div>
      </div>
    );
  return (
    <div className="stack">
      <div>
        <h1>{t('Admin')}</h1>
        <p className="muted">{t("Counts and account status only. People's expenses, balances and UPI IDs stay private, even from admins.")}</p>
      </div>
      {!status.data.twoStepOn && <TwoStepNote />}
      <Numbers />
      <FindAccount />
      <SecurityLog />
    </div>
  );
}

const NOTE_KEY = 'splitmint.admin.twoStepNoteHidden';

// Two-step sign-in is optional for admins, so this only suggests it, and can be put away.
function TwoStepNote() {
  const [hidden, setHidden] = useState(() => localStorage.getItem(NOTE_KEY) === '1');
  if (hidden) return null;
  return (
    <div className="notice row wrap" role="note">
      <span className="grow">{t('Admins can lock accounts and read the security log. Turning on two-step sign-in in Settings keeps that safe even if your password leaks.')}</span>
      <Link to="/settings" className="btn sm ghost">{t('Open Settings')}</Link>
      <button className="btn sm ghost" onClick={() => { localStorage.setItem(NOTE_KEY, '1'); setHidden(true); }}>{t('Hide this')}</button>
    </div>
  );
}

function Numbers() {
  const q = useQuery({ queryKey: ['admin', 'stats'], queryFn: () => get<Stats>('/api/admin/stats') });
  const s = q.data;
  if (!s) return null;
  const max = Math.max(1, ...s.signUpsByDay.map((d) => d.signUps));
  return (
    <section className="card" aria-labelledby="adm-numbers">
      <h2 id="adm-numbers">{t('Numbers')}</h2>
      <dl className="adm-numbers">
        <div><dt>{t('Accounts')}</dt><dd>{s.accounts}<span className="adm-sub">{t('{n} confirmed', { n: s.confirmed })}</span></dd></div>
        <div><dt>{t('New in 7 days')}</dt><dd>{s.signUpsLast7Days}<span className="adm-sub">{t('{n} in 30 days', { n: s.signUpsLast30Days })}</span></dd></div>
        <div><dt>{t('Signed in, last 7 days')}</dt><dd>{s.activeLast7Days}<span className="adm-sub">{t('{n} in 30 days', { n: s.activeLast30Days })}</span></dd></div>
        <div><dt>{t('Tables')}</dt><dd>{s.tables}<span className="adm-sub">{t('Expenses: {e} · Payments: {p}', { e: s.expenses, p: s.payments })}</span></dd></div>
        <div><dt>{t('Waiting to confirm')}</dt><dd>{s.waitingForConfirmation}<span className="adm-sub">{t('Invited, not signed up: {n}', { n: s.invitedOnly })}</span></dd></div>
        <div><dt>{t('Two-step sign-in on')}</dt><dd>{s.withTwoStep}<span className="adm-sub">{t('Locked: {n}', { n: s.locked })}</span></dd></div>
      </dl>
      <h3 className="gap-top">{t('Sign-ups, last 14 days')}</h3>
      <ol className="adm-days" aria-label={t('Sign-ups per day')}>
        {s.signUpsByDay.map((d) => (
          <li key={d.day} title={`${d.day}: ${d.signUps}`}>
            <span className="adm-bar" data-h={Math.round((d.signUps / max) * 10)} />
            <span className="adm-day">{new Date(d.day + 'T00:00').toLocaleDateString(undefined, { day: 'numeric' })}</span>
            <span className="sr-only">{d.day}: {d.signUps}</span>
          </li>
        ))}
      </ol>
    </section>
  );
}

function FindAccount() {
  const [email, setEmail] = useState('');
  const [acct, setAcct] = useState<Account | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const qc = useQueryClient();

  async function run(fn: () => Promise<Account>, done?: string) {
    setBusy(true); setError(null); setNote(null);
    try { setAcct(await fn()); if (done) setNote(done); } catch (e) { setError(errorText(e)); } finally {
      setBusy(false);
      // Each look-up and action is logged, so refresh the log and the numbers.
      qc.invalidateQueries({ queryKey: ['admin'] });
    }
  }
  const find = (e: React.FormEvent) => { e.preventDefault(); setAcct(null); run(() => post<Account>('/api/admin/accounts/lookup', { email })); };
  const act = (what: string, done: string) => acct && run(() => post<Account>(`/api/admin/accounts/${acct.id}/${what}`), done);

  return (
    <section className="card" aria-labelledby="adm-find">
      <h2 id="adm-find">{t('Find an account')}</h2>
      <form onSubmit={find} className="row wrap">
        <div className="grow">
          <Field label={t('Exact email address')}>
            <input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} autoComplete="off" />
          </Field>
        </div>
        <button className="btn" disabled={busy}>{t('Look up')}</button>
      </form>
      <ErrorBox error={error} />
      {note && <p className="notice" role="status">{note}</p>}
      {acct && (
        <div className="adm-account">
          <dl className="adm-facts">
            <div><dt>{t('Name')}</dt><dd>{acct.displayName}{acct.admin && <span className="pill gap-left">{t('Admin')}</span>}</dd></div>
            <div><dt>{t('Email')}</dt><dd>{acct.email}</dd></div>
            <div><dt>{t('Status')}</dt><dd>{t(STATUS_WORDS[acct.status] ?? acct.status)}</dd></div>
            <div><dt>{t('Joined')}</dt><dd>{when(acct.createdAt)}</dd></div>
            <div><dt>{t('Last sign-in')}</dt><dd>{acct.lastSignIn ? when(acct.lastSignIn) : t('Never')}</dd></div>
            <div><dt>{t('Two-step sign-in')}</dt><dd>{acct.twoStepOn ? t('On') : t('Off')}</dd></div>
            <div><dt>{t('Tables')}</dt><dd>{acct.tables}</dd></div>
            <div><dt>{t('Wrong passwords in a row')}</dt><dd>{acct.failedSignIns}{acct.pausedUntil && <> · {t('paused until {time}', { time: when(acct.pausedUntil) })}</>}</dd></div>
          </dl>
          <div className="row wrap">
            {acct.status === 'DISABLED' || acct.pausedUntil
              ? <button className="btn" disabled={busy} onClick={() => act('unlock', t('Unlocked. They can sign in again.'))}>{t('Unlock')}</button>
              : !acct.admin && <button className="btn danger" disabled={busy}
                  onClick={() => window.confirm(t('Lock {email}? They are signed out everywhere and can\'t sign in until you unlock them.', { email: acct.email }))
                    && act('lock', t('Locked and signed out everywhere.'))}>{t('Lock account')}</button>}
            {acct.canResendConfirmation &&
              <button className="btn ghost" disabled={busy} onClick={() => act('resend-confirmation', t('A new confirmation email is on its way.'))}>{t('Resend confirmation email')}</button>}
          </div>
        </div>
      )}
    </section>
  );
}

function SecurityLog() {
  const [event, setEvent] = useState('');
  const [email, setEmail] = useState('');
  const [filters, setFilters] = useState({ event: '', email: '' });
  const events = useQuery({ queryKey: ['admin', 'events'], queryFn: () => get<string[]>('/api/admin/security-log/events') });
  const q = useInfiniteQuery({
    queryKey: ['admin', 'log', filters],
    initialPageParam: 0,
    queryFn: ({ pageParam }) => {
      const p = new URLSearchParams();
      if (filters.event) p.set('event', filters.event);
      if (filters.email) p.set('email', filters.email);
      if (pageParam) p.set('before', String(pageParam));
      return get<{ events: LogEntry[]; nextBefore: number | null }>(`/api/admin/security-log?${p}`);
    },
    getNextPageParam: (last) => last.nextBefore ?? undefined,
  });
  const rows = q.data?.pages.flatMap((p) => p.events) ?? [];
  return (
    <section className="card" aria-labelledby="adm-log">
      <h2 id="adm-log">{t('Security log')}</h2>
      <form className="row wrap filters" onSubmit={(e) => { e.preventDefault(); setFilters({ event, email: email.trim() }); }}>
        <Field label={t('Event')}>
          <select value={event} onChange={(e) => setEvent(e.target.value)}>
            <option value="">{t('All events')}</option>
            {events.data?.map((ev) => <option key={ev} value={ev}>{ev}</option>)}
          </select>
        </Field>
        <Field label={t('Email')}><input type="email" value={email} onChange={(e) => setEmail(e.target.value)} autoComplete="off" /></Field>
        <button className="btn ghost">{t('Filter')}</button>
      </form>
      <div className="table-scroll">
        <table className="datatable">
          <caption className="sr-only">{t('Security events, newest first')}</caption>
          <thead><tr><th>{t('When')}</th><th>{t('Event')}</th><th>{t('Account')}</th><th>{t('Detail')}</th><th>{t('IP address')}</th></tr></thead>
          <tbody>
            {rows.map((r) => (
              <tr key={r.id}>
                <td className="nowrap">{when(r.createdAt)}</td>
                <td><code>{r.event}</code></td>
                <td>{r.email ?? '·'}</td>
                <td>{r.detail ?? ''}</td>
                <td className="nowrap">{r.ip ?? ''}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {q.data && !rows.length && <p className="muted">{t('Nothing matches these filters.')}</p>}
      {q.hasNextPage && <button className="btn ghost gap-top" onClick={() => q.fetchNextPage()} disabled={q.isFetchingNextPage}>{t('Show older')}</button>}
    </section>
  );
}
