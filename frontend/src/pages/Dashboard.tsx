import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { get } from '../lib/api';
import type { Dashboard, ExpensePage, Me } from '../lib/types';
import { Avatar, BalanceLine, Empty, Money } from '../components/ui';
import ExpenseList from '../components/ExpenseList';
import ExpenseForm from '../components/ExpenseForm';
import { PendingPayments, WhyButton } from '../components/Extras';
import { t } from '../lib/i18n';

export default function DashboardPage({ me }: { me: Me }) {
  const dash = useQuery({ queryKey: ['dashboard'], queryFn: () => get<Dashboard>('/api/dashboard') });
  const recent = useQuery({ queryKey: ['expenses', 'all'], queryFn: () => get<ExpensePage>('/api/expenses') });
  const owe = dash.data?.people.filter((p) => p.balance.some((b) => b.amount < 0)) ?? [];
  const owed = dash.data?.people.filter((p) => p.balance.some((b) => b.amount > 0)) ?? [];
  // The installed app's "Add an expense" shortcut opens /dashboard?add=1.
  const [params, setParams] = useSearchParams();
  const [adding, setAdding] = useState(false);
  useEffect(() => {
    if (params.get('add') === '1') { setAdding(true); setParams({}, { replace: true }); }
  }, [params, setParams]);

  return (
    <div className="stack">
      <div className="card hero-card">
        <div className="spread wrap">
          <div>
            <p className="muted small">{t('Hi {name}', { name: me.displayName.split(' ')[0] })}</p>
            <h1>{t('Here\'s where things stand')}</h1>
          </div>
        </div>
        {dash.data && !dash.data.totals.length && <p>{t('You\'re all square with everyone. Nice.')}</p>}
        <div className="grid2">
          {dash.data?.totals.map((tot) => (
            <div key={tot.currency} className="row wrap">
              <div className="grow">
                <div className="muted small">{t('You get back')}</div>
                <div className="big"><Money minor={tot.owedToMe} currency={tot.currency} /></div>
              </div>
              <div className="grow">
                <div className="muted small">{t('You owe')}</div>
                <div className="big"><Money minor={tot.iOwe} currency={tot.currency} /></div>
              </div>
            </div>
          ))}
        </div>
      </div>

      <PendingPayments me={me} />

      <div className="grid2">
        <PeopleCard title={t('People who owe you')} people={owed} sign={1} />
        <PeopleCard title={t('People you owe')} people={owe} sign={-1} />
      </div>

      <div className="card flush">
        <div className="spread card-head"><h2>{t('Latest')}</h2><Link to="/activity" className="small">{t('All activity')}</Link></div>
        {recent.data && <ExpenseList page={recent.data} me={me} showGroup emptyText={t('No expenses yet')} />}
      </div>
      {adding && <ExpenseForm me={me} onClose={() => setAdding(false)} />}
    </div>
  );
}

function PeopleCard({ title, people, sign }: { title: string; people: Dashboard['people']; sign: 1 | -1 }) {
  return (
    <div className="card flush">
      <h3 className="card-head">{title}</h3>
      {!people.length ? <Empty title={t('No one right now')} /> : (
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
              <WhyButton withId={p.user.id} name={p.user.displayName} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
