import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { get } from '../lib/api';
import type { Dashboard, ExpensePage, Me } from '../lib/types';
import { Avatar, BalanceLine, Empty, Money } from '../components/ui';
import ExpenseList from '../components/ExpenseList';

export default function DashboardPage({ me }: { me: Me }) {
  const dash = useQuery({ queryKey: ['dashboard'], queryFn: () => get<Dashboard>('/api/dashboard') });
  const recent = useQuery({ queryKey: ['expenses', 'all'], queryFn: () => get<ExpensePage>('/api/expenses') });
  const owe = dash.data?.people.filter((p) => p.balance.some((b) => b.amount < 0)) ?? [];
  const owed = dash.data?.people.filter((p) => p.balance.some((b) => b.amount > 0)) ?? [];

  return (
    <div className="stack">
      <div className="card hero-card">
        <div className="spread wrap">
          <div>
            <p className="muted small">Hi {me.displayName.split(' ')[0]}</p>
            <h1>Here's where things stand</h1>
          </div>
        </div>
        {dash.data && !dash.data.totals.length && <p>You're all square with everyone. Nice.</p>}
        <div className="grid2">
          {dash.data?.totals.map((t) => (
            <div key={t.currency} className="row wrap">
              <div className="grow">
                <div className="muted small">You get back</div>
                <div className="big"><Money minor={t.owedToMe} currency={t.currency} /></div>
              </div>
              <div className="grow">
                <div className="muted small">You owe</div>
                <div className="big"><Money minor={t.iOwe} currency={t.currency} /></div>
              </div>
            </div>
          ))}
        </div>
      </div>

      <div className="grid2">
        <PeopleCard title="People who owe you" people={owed} sign={1} />
        <PeopleCard title="People you owe" people={owe} sign={-1} />
      </div>

      <div className="card flush">
        <div className="spread card-head"><h2>Latest</h2><Link to="/activity" className="small">All activity</Link></div>
        {recent.data && <ExpenseList page={recent.data} me={me} showGroup emptyText="No expenses yet" />}
      </div>
    </div>
  );
}

function PeopleCard({ title, people, sign }: { title: string; people: Dashboard['people']; sign: 1 | -1 }) {
  return (
    <div className="card flush">
      <h3 className="card-head">{title}</h3>
      {!people.length ? <Empty title="No one right now" /> : (
        <ul className="list">
          {people.map((p) => (
            <li key={p.user.id} className="link">
              <Link to={`/friends/${p.user.id}`} className="rowlink">
                <Avatar id={p.user.id} name={p.user.displayName} />
                <span className="grow ellipsis">{p.user.displayName}</span>
                <span className="small right">
                  <BalanceLine amounts={p.balance.filter((b) => Math.sign(b.amount) === sign)} who={p.user.displayName.split(' ')[0]} />
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
