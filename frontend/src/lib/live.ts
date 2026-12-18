import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { noteAnswer } from './wake';

/** While the live stream is down (a proxy that cuts it, a waking server), refresh this often instead. */
export const FALLBACK_REFRESH_MS = 30_000;

/**
 * Listens to /api/events (Server-Sent Events, same origin, session cookie) and refreshes whatever is
 * on screen when someone at your table changes something. No data travels over the stream, only
 * "something changed here", so the normal access-checked API calls stay the one source of truth.
 * If the stream can't stay open (some hosts or networks cut long requests), the screen still refreshes
 * every 30 seconds until the stream is back.
 */
export function useLiveUpdates(enabled: boolean) {
  const qc = useQueryClient();
  useEffect(() => {
    if (!enabled || typeof EventSource === 'undefined') return;
    let es: EventSource | null = null;
    let retry = 1000;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let pending: ReturnType<typeof setTimeout> | undefined;
    let stopped = false;
    let ready = false;   // the stream has actually delivered something (a buffering proxy would hold it back)
    let poll: ReturnType<typeof setInterval> | undefined;
    const startPolling = () => { if (!poll && !stopped) poll = setInterval(refresh, FALLBACK_REFRESH_MS); };
    const stopPolling = () => { clearInterval(poll); poll = undefined; };

    const refresh = () => {
      // Several changes often land together (an expense and its activity row); refresh once.
      clearTimeout(pending);
      pending = setTimeout(() => qc.invalidateQueries({ predicate: (q) => q.queryKey[0] !== 'me' && q.queryKey[0] !== 'currencies' }), 150);
    };
    const connect = () => {
      if (stopped) return;
      es = new EventSource('/api/events');
      es.addEventListener('ready', () => { ready = true; retry = 1000; noteAnswer(); stopPolling(); });
      es.addEventListener('change', refresh);
      es.onerror = () => {
        es?.close();
        ready = false;
        startPolling();
        // Back off up to a minute; a signed-out session gets 401 and stops trying once 'me' turns null.
        timer = setTimeout(connect, retry);
        retry = Math.min(retry * 2, 60_000);
        qc.invalidateQueries({ queryKey: ['me'] });
      };
    };
    connect();
    // Until the first 'ready' arrives, keep the screen fresh the slow way.
    const firstCheck = setTimeout(() => { if (!ready) startPolling(); }, 10_000);
    return () => {
      stopped = true;
      clearTimeout(firstCheck);
      stopPolling();
      clearTimeout(timer);
      clearTimeout(pending);
      es?.close();
    };
  }, [enabled, qc]);
}
