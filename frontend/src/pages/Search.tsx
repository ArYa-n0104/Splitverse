import { useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { get } from '../lib/api';
import type { ExpensePage, Me } from '../lib/types';
import ExpenseList from '../components/ExpenseList';

export default function SearchPage({ me }: { me: Me }) {
  const [params] = useSearchParams();
  const q = params.get('q') ?? '';
  const r = useQuery({ queryKey: ['search', q], queryFn: () => get<ExpensePage>(`/api/search?q=${encodeURIComponent(q)}`), enabled: q.length > 0 });
  return (
    <div className="stack">
      <h1>Results for “{q}”</h1>
      <div className="card flush">
        {r.data ? <ExpenseList page={r.data} me={me} showGroup emptyText="No matches" /> : <div className="empty">Searching…</div>}
      </div>
    </div>
  );
}
