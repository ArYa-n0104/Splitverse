import { useState } from 'react';
import { NavLink, Outlet, useMatch, useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { get, post } from '../lib/api';
import type { GroupListItem, Me } from '../lib/types';
import { Logo } from './ui';
import AddExpenseButton from './AddExpenseButton';
import { useLiveUpdates } from '../lib/live';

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

  async function signOut() {
    await post('/api/auth/logout');
    qc.clear();
    qc.setQueryData(['me'], null);
    nav('/login');
  }

  const close = () => setOpen(false);
  return (
    <div className="shell">
      <div className="mobilebar">
        <NavLink to="/dashboard" className="brand"><Logo size={28} /> Splitmint</NavLink>
        <button className="btn sm accent" onClick={() => setOpen((o) => !o)} aria-expanded={open}>Menu</button>
      </div>
      <nav className={`rail${open ? ' open' : ''}`} aria-label="Main">
        <NavLink to="/dashboard" className="brand" onClick={close}><Logo /> Splitmint</NavLink>
        <NavLink to="/dashboard" className="nav" onClick={close}>🍲 Overview</NavLink>
        <NavLink to="/activity" className="nav" onClick={close}>
          🔔 Activity {!!unread.data?.unread && <span className="badge">{unread.data.unread}</span>}
        </NavLink>
        <NavLink to="/friends" end className="nav" onClick={close}>👥 People</NavLink>
        <NavLink to="/groups" end className="nav" onClick={close}>🍽️ Tables</NavLink>
        <NavLink to="/insights" className="nav" onClick={close}>📊 Insights</NavLink>
        {!!groups.data?.length && <div className="section">Your tables</div>}
        {groups.data?.slice(0, 8).map((g) => (
          <NavLink key={g.id} to={`/groups/${g.id}`} className="nav" onClick={close}>
            <span className="ellipsis">{g.name}</span>
          </NavLink>
        ))}
        <div className="footer">
          <div className="ellipsis">{me.displayName}</div>
          <div className="row gap-top">
            <NavLink to="/settings" className="nav" onClick={close}>Settings</NavLink>
            <button className="linkbtn" onClick={signOut}>Sign out</button>
          </div>
        </div>
      </nav>
      <main className="main">
        <div className="topbar">
          <form
            role="search"
            onSubmit={(e) => {
              e.preventDefault();
              if (q.trim()) nav(`/search?q=${encodeURIComponent(q.trim())}`);
            }}
          >
            <input aria-label="Search expenses" placeholder="Search expenses, notes, tables…" value={q} onChange={(e) => setQ(e.target.value)} />
          </form>
          <div className="grow" />
          <AddExpenseButton key={groupMatch?.params.id ?? friendMatch?.params.id ?? 'none'} me={me} groupId={groupMatch?.params.id} friendId={friendMatch?.params.id} />
        </div>
        <Outlet />
      </main>
    </div>
  );
}
