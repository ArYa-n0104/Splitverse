import { useState } from 'react';
import { NavLink, Outlet, useMatch, useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { get, post } from '../lib/api';
import type { GroupListItem, Me } from '../lib/types';
import { Logo } from './ui';
import AddExpenseButton from './AddExpenseButton';
import { DemoBanner } from './Demo';
import { useLiveUpdates } from '../lib/live';
import { clearOutbox, discard, flush, useOutbox } from '../lib/outbox';
import { dropSnapshot } from '../lib/snapshot';
import { t } from '../lib/i18n';

export default function Shell({ me }: { me: Me }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState('');
  // The add button knows where you are: on a table it adds to that table, on a person's page it splits with them.
  const groupMatch = useMatch('/groups/:id');
  const friendMatch = useMatch('/friends/:id');
  const unread = useQuery({ queryKey: ['unread'], queryFn: () => get<{ unread: number }>('/api/activity/unread-count'), refetchInterval: 120_000 });
  const groups = useQuery({ queryKey: ['groups'], queryFn: () => get<GroupListItem[]>('/api/groups') });
  useLiveUpdates(true);
  const outbox = useOutbox();

  async function signOut() {
    if (outbox.length && !confirm(t('{n} expenses or payments saved on this device haven\'t reached Splitmint yet. Signing out deletes them. Sign out anyway?', { n: String(outbox.length) }))) return;
    clearOutbox(me.id);
    dropSnapshot();
    await post('/api/auth/logout');
    qc.clear();
    qc.setQueryData(['me'], null);
    nav('/login');
  }

  const close = () => setOpen(false);
  return (
    <div className="shell">
      <a href="#main" className="skip">{t('Skip to content')}</a>
      <div className="mobilebar">
        <NavLink to="/dashboard" className="brand"><Logo size={28} /> Splitmint</NavLink>
        <button className="btn sm accent" onClick={() => setOpen((o) => !o)} aria-expanded={open}>{t('Menu')}</button>
      </div>
      <nav className={`rail${open ? ' open' : ''}`} aria-label={t('Main')}>
        <NavLink to="/dashboard" className="brand" onClick={close}><Logo /> Splitmint</NavLink>
        <NavLink to="/dashboard" className="nav" onClick={close}><span aria-hidden="true">🏠</span> {t('Overview')}</NavLink>
        <NavLink to="/activity" className="nav" onClick={close}>
          <span aria-hidden="true">🔔</span> {t('Activity')} {!!unread.data?.unread && <span className="badge">{unread.data.unread}</span>}
        </NavLink>
        <NavLink to="/friends" end className="nav" onClick={close}><span aria-hidden="true">👥</span> {t('People')}</NavLink>
        <NavLink to="/groups" end className="nav" onClick={close}><span aria-hidden="true">🪙</span> {t('Tables')}</NavLink>
        <NavLink to="/insights" className="nav" onClick={close}><span aria-hidden="true">📊</span> {t('Insights')}</NavLink>
        {!!groups.data?.length && <div className="section">{t('Your tables')}</div>}
        {groups.data?.slice(0, 8).map((g) => (
          <NavLink key={g.id} to={`/groups/${g.id}`} className="nav" onClick={close}>
            <span className="ellipsis">{g.name}</span>
          </NavLink>
        ))}
        <div className="footer">
          <div className="ellipsis">{me.displayName}</div>
          <div className="row gap-top">
            <NavLink to="/settings" className="nav" onClick={close}>{t('Settings')}</NavLink>
            {me.admin && <NavLink to="/admin" className="nav" onClick={close}>{t('Admin')}</NavLink>}
            <button className="linkbtn" onClick={signOut}>{t('Sign out')}</button>
          </div>
        </div>
      </nav>
      <main className="main" id="main" tabIndex={-1}>
        <div className="topbar">
          <form
            role="search"
            onSubmit={(e) => {
              e.preventDefault();
              if (q.trim()) nav(`/search?q=${encodeURIComponent(q.trim())}`);
            }}
          >
            <input aria-label={t('Search expenses')} placeholder={t('Search expenses, notes, tables…')} value={q} onChange={(e) => setQ(e.target.value)} />
          </form>
          <div className="grow" />
          <AddExpenseButton key={groupMatch?.params.id ?? friendMatch?.params.id ?? 'none'} me={me} groupId={groupMatch?.params.id} friendId={friendMatch?.params.id} />
        </div>
        <DemoBanner me={me} />
        {!!outbox.length && (
          <div className="notice outbox" role="status">
            <p className="small">
              {navigator.onLine
                ? t('{n} saved on this device, sending now.', { n: String(outbox.length) })
                : t('You\'re offline. {n} saved on this device and will be sent when you\'re back online.', { n: String(outbox.length) })}
            </p>
            <ul className="small">
              {outbox.map((o) => (
                <li key={o.key}>
                  {o.label}
                  {o.error && <> · <span className="owe">{t('Splitmint refused this: {why}', { why: o.error })}</span>{' '}
                    <button className="linkbtn" onClick={() => discard(o.key)}>{t('Remove')}</button></>}
                </li>
              ))}
            </ul>
            {navigator.onLine && <button className="btn sm ghost" onClick={() => flush().then(() => qc.invalidateQueries())}>{t('Send now')}</button>}
          </div>
        )}
        <Outlet />
      </main>
    </div>
  );
}
