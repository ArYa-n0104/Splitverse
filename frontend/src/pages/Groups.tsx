import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { errorText, get, post } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import { GROUP_KINDS, type GroupDetail, type GroupListItem } from '../lib/types';
import { BalanceLine, Empty, ErrorBox, Field, Modal } from '../components/ui';

export const KIND_ICON: Record<string, string> = { HOME: '🏠', TRIP: '🧳', COUPLE: '💞', WORK: '💼', OTHER: '🍽️' };

export default function GroupsPage() {
  const groups = useQuery({ queryKey: ['groups'], queryFn: () => get<GroupListItem[]>('/api/groups') });
  const [open, setOpen] = useState(false);
  return (
    <div className="stack">
      <div className="spread"><h1>Your tables</h1><button className="btn" onClick={() => setOpen(true)}>New table</button></div>
      <div className="card flush">
        {groups.data && !groups.data.length && <Empty title="No tables yet"><p>A table is a group: a flat, a trip, a couple, a team lunch.</p></Empty>}
        <ul className="list">
          {groups.data?.map((g) => (
            <li key={g.id} className="link">
              <Link to={`/groups/${g.id}`} className="rowlink">
                <span className="cat" aria-hidden="true">{KIND_ICON[g.kind] ?? '🍽️'}</span>
                <span className="grow">
                  <span className="title ellipsis">{g.name}</span>
                  <span className="muted small">{g.memberCount} people · {g.defaultCurrency}</span>
                </span>
                <span className="small right"><BalanceLine amounts={g.myBalance} /></span>
              </Link>
            </li>
          ))}
        </ul>
      </div>
      {open && <NewGroup onClose={() => setOpen(false)} />}
    </div>
  );
}

function NewGroup({ onClose }: { onClose: () => void }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  const { list } = useCurrencies();
  const [name, setName] = useState('');
  const [kind, setKind] = useState('HOME');
  const [currency, setCurrency] = useState('');
  const [members, setMembers] = useState([{ name: '', email: '' }]);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      const g = await post<GroupDetail>('/api/groups', {
        name, kind, defaultCurrency: currency || null,
        members: members.filter((m) => m.email.trim()).map((m) => ({ email: m.email.trim(), name: m.name.trim() || null })),
      });
      await qc.invalidateQueries({ queryKey: ['groups'] });
      onClose();
      nav(`/groups/${g.group.id}`);
    } catch (err) {
      setError(errorText(err));
      setBusy(false);
    }
  }

  return (
    <Modal title="New table" onClose={onClose} footer={
      <><button className="btn ghost" onClick={onClose}>Cancel</button><button className="btn" form="group-form" disabled={busy}>Create</button></>
    }>
      <form id="group-form" onSubmit={submit}>
        <ErrorBox error={error} />
        <Field label="Name"><input value={name} onChange={(e) => setName(e.target.value)} maxLength={80} placeholder="Flat 4B" required /></Field>
        <div className="grid2">
          <Field label="Kind">
            <select value={kind} onChange={(e) => setKind(e.target.value)}>
              {GROUP_KINDS.map((k) => <option key={k} value={k}>{KIND_ICON[k]} {k[0] + k.slice(1).toLowerCase()}</option>)}
            </select>
          </Field>
          <Field label="Main currency">
            <select value={currency} onChange={(e) => setCurrency(e.target.value)}>
              <option value="">My default</option>
              {list.map((c) => <option key={c.code} value={c.code}>{c.code} · {c.name}</option>)}
            </select>
          </Field>
        </div>
        <h3>Who's at the table?</h3>
        <p className="muted small">People without an account get an email invite. You can add more later.</p>
        {members.map((m, i) => (
          <div className="row field" key={i}>
            <input aria-label="Name" placeholder="Name" value={m.name} onChange={(e) => setMembers(members.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))} />
            <input aria-label="Email" type="email" placeholder="email@example.com" value={m.email} onChange={(e) => setMembers(members.map((x, j) => (j === i ? { ...x, email: e.target.value } : x)))} />
          </div>
        ))}
        <button type="button" className="btn ghost sm" onClick={() => setMembers([...members, { name: '', email: '' }])}>+ Another person</button>
      </form>
    </Modal>
  );
}
