import { useState } from 'react';
import { useNavigate } from 'react-router';
import type { Me } from '../lib/types';
import ExpenseForm from './ExpenseForm';
import { t } from '../lib/i18n';

export default function AddExpenseButton({ me, groupId, friendId, label }: { me: Me; groupId?: string; friendId?: string; label?: string }) {
  const [open, setOpen] = useState(false);
  const nav = useNavigate();
  return (
    <>
      <button className="btn accent" onClick={() => setOpen(true)}>{label ?? t('+ Add expense')}</button>
      {open && <ExpenseForm me={me} groupId={groupId} friendId={friendId} onClose={() => setOpen(false)} onSaved={(e) => !groupId && !friendId && nav(`/expenses/${e.id}`)} />}
    </>
  );
}
