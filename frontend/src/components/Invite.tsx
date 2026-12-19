import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import QRCode from 'qrcode';
import { del, errorText, get, post } from '../lib/api';
import type { GroupDetail, InviteLinkStatus, InvitePreview } from '../lib/types';
import { Empty, ErrorBox } from './ui';
import { t } from '../lib/i18n';

const KEY = (groupId: string) => `splitmint.joinLink.${groupId}`;
export const PENDING_JOIN = 'splitmint.pendingJoin';
const until = (iso: string) => new Date(iso).toLocaleString(undefined, { weekday: 'short', day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });

/** The owner's card for a table's join link: make one, show it as a QR code, share it on WhatsApp, or turn it off. */
export function InviteLinkCard({ d }: { d: GroupDetail }) {
  const qc = useQueryClient();
  const id = d.group.id;
  const status = useQuery({ queryKey: ['invite-link', id], queryFn: () => get<InviteLinkStatus>(`/api/groups/${id}/invite-link`) });
  // The link itself is only shown when it's made, so this device keeps a copy to show it again.
  const [url, setUrl] = useState<string | null>(() => localStorage.getItem(KEY(id)));
  const [qr, setQr] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const active = !!status.data?.active;

  useEffect(() => {
    if (status.data && !status.data.active) { localStorage.removeItem(KEY(id)); setUrl(null); }
  }, [status.data, id]);
  useEffect(() => {
    if (!url || !active) { setQr(null); return; }
    QRCode.toDataURL(url, { margin: 1, width: 220, color: { dark: '#1c1a16', light: '#f8f4ec' } }).then(setQr, () => setQr(null));
  }, [url, active]);

  async function make() {
    if (active && !confirm(t('Make a new link? The old one stops working.'))) return;
    setBusy(true);
    setError(null);
    try {
      const r = await post<InviteLinkStatus>(`/api/groups/${id}/invite-link`);
      localStorage.setItem(KEY(id), r.url!);
      setUrl(r.url!);
      await qc.invalidateQueries({ queryKey: ['invite-link', id] });
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function turnOff() {
    setBusy(true);
    try {
      await del(`/api/groups/${id}/invite-link`);
      localStorage.removeItem(KEY(id));
      setUrl(null);
      await qc.invalidateQueries({ queryKey: ['invite-link', id] });
    } catch (e) {
      setError(errorText(e));
    } finally {
      setBusy(false);
    }
  }
  async function copy() {
    if (!url) return;
    await navigator.clipboard?.writeText(url).catch(() => undefined);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  }
  const wa = url ? `https://wa.me/?text=${encodeURIComponent(t('Join "{name}" on Splitmint so we can split costs: {url}', { name: d.group.name, url }))}` : null;

  return (
    <div className="card">
      <h2>{t('Join link')}</h2>
      <p className="muted small">
        {t('Anyone with the link can join this table after they sign in or make an account. It stops working after 7 days, or as soon as you turn it off.')}
      </p>
      <ErrorBox error={error} />
      {active && url ? (
        <div className="invite">
          {qr && <img className="invite-qr" src={qr} width="180" height="180" alt={t('QR code for the join link to {name}', { name: d.group.name })} />}
          <div className="stack-sm">
            <input readOnly value={url} aria-label={t('Join link')} onFocus={(e) => e.currentTarget.select()} />
            <div className="row wrap">
              <a className="btn accent" href={wa!} target="_blank" rel="noopener noreferrer">{t('Share on WhatsApp')}</a>
              <button type="button" className="btn ghost" onClick={copy}>{copied ? t('Copied') : t('Copy link')}</button>
            </div>
            <p className="muted small" role="status">
              {t('Works until {when}.', { when: until(status.data!.expiresAt!) })} {t('{n} joined so far.', { n: String(status.data!.joins) })}
            </p>
            <div className="row wrap">
              <button type="button" className="btn sm ghost" onClick={make} disabled={busy}>{t('Make a new link')}</button>
              <button type="button" className="btn sm danger" onClick={turnOff} disabled={busy}>{t('Turn the link off')}</button>
            </div>
          </div>
        </div>
      ) : active ? (
        <div className="stack-sm">
          <p className="small">{t('A link is on until {when}, and {n} people have joined with it. It was made on another device, so make a new one to share it from here.', { when: until(status.data!.expiresAt!), n: String(status.data!.joins) })}</p>
          <div className="row wrap">
            <button type="button" className="btn" onClick={make} disabled={busy}>{t('Make a new link')}</button>
            <button type="button" className="btn ghost danger" onClick={turnOff} disabled={busy}>{t('Turn the link off')}</button>
          </div>
        </div>
      ) : (
        <button type="button" className="btn" onClick={make} disabled={busy || status.isLoading}>{t('Make a join link')}</button>
      )}
    </div>
  );
}

/** /join/:token, opened from a QR code or a shared link. */
export function JoinPage() {
  const { token = '' } = useParams();
  const nav = useNavigate();
  const qc = useQueryClient();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => localStorage.removeItem(PENDING_JOIN), []);
  const p = useQuery({ queryKey: ['invite', token], queryFn: () => get<InvitePreview>(`/api/invites/${encodeURIComponent(token)}`), retry: false });

  if (p.isError) {
    return (
      <Empty title={t('This join link doesn\'t work')}>
        <p>{t('It may have run out, or the person who made it turned it off. Ask them for a new one.')}</p>
      </Empty>
    );
  }
  if (!p.data) return <div className="empty">{t('Loading…')}</div>;
  const v = p.data;
  async function join() {
    setBusy(true);
    setError(null);
    try {
      const r = await post<{ groupId: string }>(`/api/invites/${encodeURIComponent(token)}/join`);
      await qc.invalidateQueries();
      nav(`/groups/${r.groupId}`, { replace: true });
    } catch (e) {
      setError(errorText(e));
      setBusy(false);
    }
  }
  return (
    <div className="card join-card">
      <p className="muted small">{t('{who} invited you to a table', { who: v.invitedBy })}</p>
      <h1>{v.groupName}</h1>
      <p>{t('{n} people are splitting costs here.', { n: String(v.memberCount) })}</p>
      <ErrorBox error={error} />
      {v.alreadyMember ? (
        <Link className="btn" to={`/groups/${v.groupId}`}>{t('You\'re already at this table. Open it')}</Link>
      ) : (
        <div className="row wrap">
          <button type="button" className="btn accent" onClick={join} disabled={busy}>{busy ? t('Joining…') : t('Join the table')}</button>
          <Link className="btn ghost" to="/dashboard">{t('Not now')}</Link>
        </div>
      )}
      <p className="muted small gap-top">{t('Joining shows your name and email to the people at this table.')}</p>
    </div>
  );
}
