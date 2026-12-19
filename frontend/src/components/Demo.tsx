import { useState } from 'react';
import { useNavigate } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { errorText, get, post } from '../lib/api';
import type { Me } from '../lib/types';
import { t } from '../lib/i18n';
import { TourButton } from './Tour';

/** "Try it without signing up": makes a private set of demo tables for this visitor and signs them in to it. */
export function DemoButton({ className = 'btn ghost lg', label }: { className?: string; label?: string }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const meta = useQuery({ queryKey: ['demo-meta'], queryFn: () => get<{ enabled: boolean }>('/api/meta/demo'), staleTime: 600_000, retry: false });
  if (!meta.data?.enabled) return null;

  async function start() {
    setBusy(true);
    setError(null);
    try {
      await post('/api/auth/demo');
      qc.clear();
      const me = await get<Me>('/api/me');
      qc.setQueryData(['me'], me);
      nav('/dashboard', { replace: true });
    } catch (e) {
      setError(errorText(e));
      setBusy(false);
    }
  }

  return (
    <>
      <button type="button" className={className} onClick={start} disabled={busy} aria-busy={busy}>
        {busy ? t('Setting up the demo…') : (label ?? t('Try it without signing up'))}
      </button>
      {error && <p className="small owe" role="alert">{error}</p>}
    </>
  );
}

/** The strip at the top of every page while someone is looking around the demo. */
export function DemoBanner({ me }: { me: Me }) {
  const qc = useQueryClient();
  const nav = useNavigate();
  if (!me.demoUntil) return null;
  async function leave() {
    await post('/api/auth/logout');
    qc.clear();
    qc.setQueryData(['me'], null);
    nav('/register');
  }
  return (
    <div className="demo-banner" role="note" aria-label={t('Demo')}>
      <span className="demo-tag">{t('Demo')}</span>
      <p>
        {t('You\'re looking around with made-up people and money. Nothing here is real, nothing is emailed, and it all disappears within a day.')}
      </p>
      <div className="row wrap">
        <TourButton label={t('Watch the 90-second tour')} className="btn sm ghost" />
        <button type="button" className="btn sm" onClick={leave}>{t('Make a free account')}</button>
      </div>
    </div>
  );
}
