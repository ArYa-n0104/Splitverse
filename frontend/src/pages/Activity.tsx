import { useEffect } from 'react';
import { Link } from 'react-router';
import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query';
import { get, post } from '../lib/api';
import type { ActivityItem } from '../lib/types';
import { Avatar, Empty, when } from '../components/ui';

export default function ActivityPage() {
  const qc = useQueryClient();
  const q = useInfiniteQuery({
    queryKey: ['activity'],
    initialPageParam: '' as string,
    queryFn: ({ pageParam }) => get<ActivityItem[]>(`/api/activity?limit=40${pageParam ? '&before=' + encodeURIComponent(pageParam) : ''}`),
    getNextPageParam: (last) => (last.length === 40 ? last[last.length - 1].createdAt : undefined),
  });
  useEffect(() => {
    // Opening the page counts as reading what's on it.
    post('/api/activity/mark-read').then(() => qc.invalidateQueries({ queryKey: ['unread'] }));
  }, [qc]);
  const items = q.data?.pages.flat() ?? [];
  return (
    <div className="stack">
      <h1>Activity</h1>
      <div className="card flush">
        {q.data && !items.length && <Empty title="Quiet so far"><p>When someone adds, edits or comments on something you share, it shows up here.</p></Empty>}
        <ul className="list">
          {items.map((a) => {
            const to = a.expenseId ? `/expenses/${a.expenseId}` : a.groupId ? `/groups/${a.groupId}` : null;
            const body = (
              <>
                <Avatar id={a.actorId} name={a.actorName} />
                <span className="grow">
                  <span className="title">{a.summary}</span>
                  <span className="muted small">{when(a.createdAt)}{a.groupName && <> · {a.groupName}</>}</span>
                </span>
                {a.unread && <span className="pill">new</span>}
              </>
            );
            return <li key={a.id} className={to ? 'link' : ''}>{to ? <Link to={to} className="rowlink">{body}</Link> : body}</li>;
          })}
        </ul>
        {q.hasNextPage && <div className="empty"><button className="btn ghost" onClick={() => q.fetchNextPage()}>Older</button></div>}
      </div>
    </div>
  );
}
