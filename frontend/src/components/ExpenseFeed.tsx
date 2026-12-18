import { useInfiniteQuery } from '@tanstack/react-query';
import { get } from '../lib/api';
import type { ExpensePage, Me } from '../lib/types';
import ExpenseList from './ExpenseList';

/** Paged expense list for a table or a person, 30 at a time. */
export default function ExpenseFeed({ me, query, showGroup, includeDeleted }: { me: Me; query: string; showGroup?: boolean; includeDeleted?: boolean }) {
  const q = useInfiniteQuery({
    queryKey: ['expenses', query, !!includeDeleted],
    initialPageParam: 0,
    queryFn: ({ pageParam }) => get<ExpensePage>(`/api/expenses?${query}&includeDeleted=${!!includeDeleted}&page=${pageParam}`),
    getNextPageParam: (last, all) => (last.hasMore ? all.length : undefined),
  });
  if (!q.data) return <div className="empty">Loading…</div>;
  const merged: ExpensePage = {
    items: q.data.pages.flatMap((p) => p.items),
    people: q.data.pages.flatMap((p) => p.people),
    hasMore: !!q.hasNextPage,
  };
  return (
    <>
      <ExpenseList page={merged} me={me} showGroup={showGroup} />
      {q.hasNextPage && (
        <div className="empty"><button className="btn ghost" onClick={() => q.fetchNextPage()} disabled={q.isFetchingNextPage}>Show older</button></div>
      )}
    </>
  );
}
