import { Link } from 'react-router';
import { nameOf } from '../lib/hooks';
import type { ExpensePage, Me } from '../lib/types';
import { CategoryIcon, DateChip, Empty, Money } from './ui';

export default function ExpenseList({ page, me, showGroup, emptyText }: { page: ExpensePage; me: Me; showGroup?: boolean; emptyText?: string }) {
  if (!page.items.length) return <Empty title={emptyText ?? 'Nothing on the table yet'}><p>Add an expense and it will show up here.</p></Empty>;
  return (
    <ul className="list">
      {page.items.map((e) => {
        const mine = e.myPaid - e.myOwed;
        const payerText = e.payerIds.length > 1 ? `${e.payerIds.length} people paid` : `${nameOf(page.people, e.payerIds[0] ?? '', me.id)} paid`;
        const isPay = e.kind === 'PAYMENT';
        return (
          <li key={e.id} className={`link${e.deletedAt ? ' deleted' : ''}`}>
            <Link to={`/expenses/${e.id}`} className="rowlink">
              <DateChip date={e.date} />
              <CategoryIcon category={e.category} payment={isPay} />
              <span className="grow">
                <span className="ellipsis title">{e.description}</span>
                <span className="muted small">
                  <>{payerText} <Money minor={e.totalMinor} currency={e.currency} /></>
                  {showGroup && e.groupName && <> · {e.groupName}</>}
                  {e.repeat !== 'NONE' && <> · repeats {e.repeat.toLowerCase()}</>}
                  {e.hasReceipt && <> · 📎</>}
                  {e.commentCount > 0 && <> · 💬 {e.commentCount}</>}
                </span>
              </span>
              <span className="right small nowrap">
                {mine === 0 ? <span className="muted">{isPay ? '' : e.myPaid > 0 ? 'just yours' : 'not involved'}</span> : (
                  <>
                    <span className={mine > 0 ? 'back' : 'owe'}>{isPay ? (mine > 0 ? 'you paid' : 'you received') : mine > 0 ? 'you lent' : 'you borrowed'}</span>
                    <br />
                    <Money minor={mine} currency={e.currency} signed />
                  </>
                )}
              </span>
            </Link>
          </li>
        );
      })}
    </ul>
  );
}
