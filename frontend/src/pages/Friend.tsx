import { useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { del, errorText, get } from '../lib/api';
import type { Me, Person } from '../lib/types';
import { Avatar, BalanceLine, Empty, ErrorBox } from '../components/ui';
import ExpenseFeed from '../components/ExpenseFeed';
import SettleForm from '../components/SettleForm';
import RemindButton from '../components/RemindButton';
import { WhyButton } from '../components/Extras';
import { t } from '../lib/i18n';

export default function FriendPage({ me }: { me: Me }) {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const nav = useNavigate();
  const p = useQuery({ queryKey: ['friend', id], queryFn: () => get<Person>(`/api/friends/${id}`) });
  const [settle, setSettle] = useState(false);
  const [error, setError] = useState<string | null>(null);
  if (p.isError) return <Empty title="Person not found" />;
  if (!p.data) return <div className="empty">Loading…</div>;
  const f = p.data;
  const first = f.user.displayName.split(' ')[0];
  const owing = f.balance.find((b) => b.amount !== 0);

  async function unfriend() {
    if (!confirm(`Remove ${f.user.displayName} from your people? You need to be settled up first.`)) return;
    try {
      await del(`/api/friends/${id}`);
      await qc.invalidateQueries();
      nav('/friends');
    } catch (e) {
      setError(errorText(e));
    }
  }

  return (
    <div className="stack">
      <div className="card">
        <ErrorBox error={error} />
        <div className="spread wrap">
          <div className="row">
            <Avatar id={f.user.id} name={f.user.displayName} lg />
            <div>
              <h1 className="tight">{f.user.displayName}</h1>
              <div className="small"><BalanceLine amounts={f.balance} who={first} /></div>
              <div className="muted small">Across all tables and shared expenses</div>
            </div>
          </div>
          <div className="row wrap">
            {f.balance.some((b) => b.amount > 0) && !f.user.invited && <RemindButton to={f.user.id} name={first} />}
            <WhyButton withId={f.user.id} name={f.user.displayName} label={t('Why this balance?')} />
            <button className="btn ghost" onClick={() => setSettle(true)}>{t('Settle up')}</button>
            {f.friend && <button className="btn danger" onClick={unfriend}>Remove</button>}
          </div>
        </div>
      </div>
      <div className="card flush">
        <h2 className="card-head">Shared with {first}</h2>
        <ExpenseFeed me={me} query={`friendId=${id}`} showGroup />
      </div>
      {settle && (
        <SettleForm me={me} people={[{ id: me.id, displayName: me.displayName, email: me.email, invited: false }, f.user]}
          initial={owing ? { from: owing.amount < 0 ? me.id : id, to: owing.amount < 0 ? id : me.id, currency: owing.currency, amount: Math.abs(owing.amount) } : undefined}
          onClose={() => setSettle(false)} />
      )}
    </div>
  );
}
