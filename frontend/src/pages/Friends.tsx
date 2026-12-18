import { t } from '../lib/i18n';
import { useState } from 'react';
import { Link } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { errorText, get, post } from '../lib/api';
import type { Person } from '../lib/types';
import { Avatar, BalanceLine, Empty, ErrorBox } from '../components/ui';

export default function FriendsPage() {
  const qc = useQueryClient();
  const people = useQuery({ queryKey: ['friends'], queryFn: () => get<Person[]>('/api/friends') });
  const [email, setEmail] = useState('');
  const [name, setName] = useState('');
  const [error, setError] = useState<string | null>(null);
  const add = useMutation({
    mutationFn: () => post<Person>('/api/friends', { email, name: name || null }),
    onSuccess: () => { setEmail(''); setName(''); setError(null); qc.invalidateQueries(); },
    onError: (e) => setError(errorText(e)),
  });
  return (
    <div className="stack">
      <h1>People</h1>
      <div className="card">
        <h3>{t('Add someone')}</h3>
        <p className="muted small">If they're not on Splitmint yet, they get a one-time email invite.</p>
        <ErrorBox error={error} />
        <form className="row wrap" onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
          <input className="grow" placeholder="Name" aria-label="Name" value={name} onChange={(e) => setName(e.target.value)} />
          <input className="grow" type="email" placeholder="email@example.com" aria-label="Email" value={email} onChange={(e) => setEmail(e.target.value)} required />
          <button className="btn" disabled={add.isPending}>{t('Add')}</button>
        </form>
      </div>
      <div className="card flush">
        {people.data && !people.data.length && <Empty title="No one here yet"><p>Add a friend, or join a table someone else made.</p></Empty>}
        <ul className="list">
          {people.data?.map((p) => (
            <li key={p.user.id} className="link">
              <Link to={`/friends/${p.user.id}`} className="rowlink">
                <Avatar id={p.user.id} name={p.user.displayName} />
                <span className="grow">
                  <span className="title ellipsis">{p.user.displayName} {p.user.invited && <span className="pill grey">invited</span>}</span>
                  <span className="muted small">{p.friend ? 'Friend' : 'Shares a table with you'}</span>
                </span>
                <span className="small right"><BalanceLine amounts={p.balance} who={p.user.displayName.split(' ')[0]} /></span>
              </Link>
            </li>
          ))}
        </ul>
      </div>
    </div>
  );
}
