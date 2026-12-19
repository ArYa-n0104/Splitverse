import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, del, errorText, get, post } from '../lib/api';
import { nameOf } from '../lib/hooks';
import type { ExpenseDetail, Me } from '../lib/types';
import { Avatar, CategoryIcon, Empty, ErrorBox, Money, when } from '../components/ui';
import ExpenseForm from '../components/ExpenseForm';
import { ChangeRequestView, HistoryCard } from '../components/Extras';
import { t } from '../lib/i18n';

const SPLIT_NAMES: Record<string, string> = { EQUAL: 'split evenly', EXACT: 'split by exact amounts', PERCENT: 'split by percent', SHARES: 'split by shares', ADJUSTMENT: 'split evenly with extras' };
const splitName = (s: string) => t(SPLIT_NAMES[s] ?? s);

export default function ExpensePage({ me }: { me: Me }) {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['expense', id], queryFn: () => get<ExpenseDetail>(`/api/expenses/${id}`) });
  const [editing, setEditing] = useState(false);
  const [comment, setComment] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);
  const [receiptNonce, setReceiptNonce] = useState(0);

  if (q.isError) return <Empty title={t('Expense not found')}><p>{t('It may have been removed, or it isn\'t shared with you.')}</p></Empty>;
  if (!q.data) return <div className="empty">{t('Loading…')}</div>;
  const e = q.data;
  const isPay = e.kind === 'PAYMENT';
  const who = (uid: string) => nameOf(e.people, uid, me.id);

  async function run(fn: () => Promise<unknown>) {
    try {
      setError(null);
      await fn();
      await qc.invalidateQueries();
    } catch (err) {
      setError(errorText(err));
    }
  }

  async function upload(file: File) {
    if (file.size > 5 * 1024 * 1024) return setError('Files can be at most 5 MB');
    const form = new FormData();
    form.append('file', file);
    setUploading(true);
    await run(() => api('POST', `/api/expenses/${id}/receipt`, undefined, { form }));
    setReceiptNonce((n) => n + 1);
    setUploading(false);
  }

  return (
    <div className="stack">
      <ErrorBox error={error} />
      {e.deletedAt && (
        <div className="notice spread">
          <span>{isPay ? t('This payment was deleted {when}. It no longer counts toward balances.', { when: when(e.deletedAt) })
            : t('This expense was deleted {when}. It no longer counts toward balances.', { when: when(e.deletedAt) })}</span>
          <button className="btn sm" onClick={() => run(() => post(`/api/expenses/${id}/restore`))}>{t('Restore')}</button>
        </div>
      )}
      {e.pendingChange && (
        <div className="card attention" role="status">
          <h3>{t('Waiting for approval')}</h3>
          <ChangeRequestView c={e.pendingChange} people={e.people} />
        </div>
      )}
      {isPay && e.paymentStatus && e.paymentStatus !== 'CONFIRMED' && (
        <div className="notice" role="status">
          {e.paymentStatus === 'PENDING'
            ? t('This UPI payment counts once {name} confirms it arrived.', { name: who(e.shares[0]?.userId ?? '') })
            : t('{name} says this UPI payment didn\'t arrive, so it doesn\'t count.', { name: who(e.shares[0]?.userId ?? '') })}
        </div>
      )}
      <div className="card">
        <div className="spread wrap">
          <div className="row">
            <CategoryIcon category={e.category} payment={isPay} />
            <div>
              <h1 className="tight">{e.description}</h1>
              <div className="big"><Money minor={e.totalMinor} currency={e.currency} /></div>
              {e.conversion && (
                <div className="small fx-note">
                  {t('Paid as')} <Money minor={e.conversion.totalMinor} currency={e.conversion.currency} />{' '}
                  {t('at 1 {cur} = {rate} {home}', { cur: e.conversion.currency, rate: e.conversion.rate, home: e.currency })}
                  {e.conversion.rateDate && <> · {e.conversion.source === 'frankfurter'
                    ? t('European Central Bank rate for {date}', { date: e.conversion.rateDate })
                    : t('rate typed in by hand')}</>}
                </div>
              )}
              <div className="muted small">
                {new Date(e.date + 'T00:00:00').toLocaleDateString(undefined, { dateStyle: 'medium' })}
                {e.groupId && <> · <Link to={`/groups/${e.groupId}`}>{e.groupName}</Link></>}
                {!isPay && <> · {splitName(e.splitType)}</>}
              </div>
              <div className="muted small">{t('Added by {name}', { name: who(e.createdBy) })} {when(e.createdAt)}{e.updatedAt !== e.createdAt && <>, {t('edited')} {when(e.updatedAt)}</>}</div>
              {e.repeat !== 'NONE' && <div className="pill">Repeats {e.repeat.toLowerCase()}{e.nextRepeatOn && <> · next on {e.nextRepeatOn}</>}</div>}
              {e.recurringSourceId && <div className="small"><Link to={`/expenses/${e.recurringSourceId}`}>Made from a repeating expense</Link></div>}
            </div>
          </div>
          {!e.deletedAt && !e.pendingChange && (
            <div className="row">
              {!isPay && <button className="btn ghost" onClick={() => setEditing(true)}>{t('Edit')}</button>}
              <button className="btn danger" onClick={() => confirm(t('Delete this? You can restore it later.')) && run(() => del(`/api/expenses/${id}`))}>{t('Delete')}</button>
            </div>
          )}
        </div>
      </div>

      <div className="grid2">
        <div className="card flush">
          <h3 className="card-head">{isPay ? t('Paid by') : t('Who paid')}</h3>
          <ul className="list">
            {e.payers.map((p) => (
              <li key={p.userId}><Avatar id={p.userId} name={who(p.userId)} /><span className="grow">{who(p.userId)}</span><Money minor={p.amountMinor} currency={e.currency} /></li>
            ))}
          </ul>
          <h3 className="card-head">{isPay ? t('Paid to') : t('Who owes what')}</h3>
          <ul className="list">
            {e.shares.map((s) => (
              <li key={s.userId}>
                <Avatar id={s.userId} name={who(s.userId)} />
                <span className="grow">{who(s.userId)}{e.splitType === 'PERCENT' && s.inputValue != null && <span className="muted small"> · {s.inputValue / 100}%</span>}{e.splitType === 'SHARES' && s.inputValue != null && <span className="muted small"> · {s.inputValue} share{s.inputValue === 1 ? '' : 's'}</span>}</span>
                <Money minor={s.amountMinor} currency={e.currency} />
              </li>
            ))}
          </ul>
          {e.notes && <p className="card-foot">{e.notes}</p>}
        </div>

        <div className="stack">
          <div className="card">
            <h3>{t('Receipt')}</h3>
            {e.receipt ? (
              <>
                {e.receipt.contentType.startsWith('image/')
                  ? <img className="receipt" src={`/api/expenses/${id}/receipt?v=${receiptNonce}`} alt={`Receipt for ${e.description}`} />
                  : <a className="btn ghost" href={`/api/expenses/${id}/receipt`}>Download PDF</a>}
                <div className="row gap-top">
                  <span className="muted small grow">{Math.ceil(e.receipt.sizeBytes / 1024)} KB · photo details like location are removed on upload</span>
                  {!e.deletedAt && <button className="btn sm danger" onClick={() => run(() => del(`/api/expenses/${id}/receipt`))}>Remove</button>}
                </div>
              </>
            ) : <p className="muted small">JPEG, PNG or PDF up to 5 MB. Only people in this expense can open it.</p>}
            {!e.deletedAt && (
              <label className="btn ghost sm gap-top">
                {uploading ? 'Uploading…' : e.receipt ? 'Replace receipt' : 'Attach receipt'}
                <input type="file" className="sr-only" accept="image/jpeg,image/png,application/pdf" onChange={(ev) => ev.target.files?.[0] && upload(ev.target.files[0])} />
              </label>
            )}
          </div>

          <div className="card">
            <h3>{t('Comments')}</h3>
            {!e.comments.length && <p className="muted small">{t('No comments yet.')}</p>}
            <ul className="list comments">
              {e.comments.map((c) => (
                <li key={c.id}>
                  <Avatar id={c.authorId} name={who(c.authorId)} />
                  <span className="grow">
                    <span className="title small">{who(c.authorId)} <span className="muted">· {when(c.createdAt)}</span></span>
                    <span className="prewrap">{c.body}</span>
                  </span>
                  {c.mine && <button className="x" aria-label="Delete comment" onClick={() => run(() => del(`/api/comments/${c.id}`))}>×</button>}
                </li>
              ))}
            </ul>
            <form className="row gap-top" onSubmit={(ev) => { ev.preventDefault(); if (comment.trim()) run(() => post(`/api/expenses/${id}/comments`, { body: comment })).then(() => setComment('')); }}>
              <input className="grow" value={comment} maxLength={1000} onChange={(ev) => setComment(ev.target.value)} placeholder={t('Add a comment')} aria-label={t('Comment')} />
              <button className="btn">{t('Post')}</button>
            </form>
          </div>
          <HistoryCard expenseId={id} people={e.people} meId={me.id} />
        </div>
      </div>
      {editing && <ExpenseForm me={me} existing={e} onClose={() => setEditing(false)} />}
    </div>
  );
}
