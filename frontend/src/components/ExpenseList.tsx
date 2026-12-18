import { Link } from 'react-router';
import { nameOf } from '../lib/hooks';
import type { ExpensePage, Me } from '../lib/types';
import { t } from '../lib/i18n';
import { CategoryIcon, DateChip, Empty, Money } from './ui';

export default function ExpenseList({ page, me, showGroup, emptyText }: { page: ExpensePage; me: Me; showGroup?: boolean; emptyText?: string }) {
  if (!page.items.length) return <Empty title={emptyText ?? t('Nothing on the table yet')}><p>{t('Add an expense and it will show up here.')}</p></Empty>;
  return (
    <ul className="list">
      {page.items.map((e) => {
        const mine = e.myPaid - e.myOwed;
        const payerText = e.payerIds.length > 1 ? t('{n} people paid', { n: String(e.payerIds.length) }) : t('{name} paid', { name: nameOf(page.people, e.payerIds[0] ?? '', me.id) });
        const isPay = e.kind === 'PAYMENT';
        return (
          <li key={e.id} className={`link${e.deletedAt ? ' deleted' : ''}`}>
            <Link to={`/expenses/${e.id}`} className="rowlink">
              <DateChip date={e.date} />
              <CategoryIcon category={e.category} payment={isPay} />
              <span className="grow">
                <span className="ellipsis title">{isPay && e.description === 'Payment' ? t('Payment') : e.description}</span>
                <span className="muted small">
                  <>{payerText} <Money minor={e.totalMinor} currency={e.currency} /></>
                  {showGroup && e.groupName && <> · {e.groupName}</>}
                  {e.repeat !== 'NONE' && <> · {t('repeats ' + e.repeat.toLowerCase())}</>}
                  {e.hasReceipt && <> · 📎</>}
                  {e.commentCount > 0 && <> · 💬 {e.commentCount}</>}
                </span>
              </span>
              <span className="right small nowrap">
                {mine === 0 ? <span className="muted">{isPay ? '' : e.myPaid > 0 ? t('just yours') : t('not involved')}</span> : (
                  <>
                    <span className={mine > 0 ? 'back' : 'owe'}>{isPay ? (mine > 0 ? t('you paid') : t('you received')) : mine > 0 ? t('you lent') : t('you borrowed')}</span>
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
