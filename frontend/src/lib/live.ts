import { useEffect } from 'react';
import { useQueryClient } from '@tanstack/react-query';

/**
 * Listens to /api/events (Server-Sent Events, same origin, session cookie) and refreshes whatever is
 * on screen when someone at your table changes something. No data travels over the stream, only
 * "something changed here", so the normal access-checked API calls stay the one source of truth.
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

    const refresh = () => {
      // Several changes often land together (an expense and its activity row); refresh once.
      clearTimeout(pending);
      pending = setTimeout(() => qc.invalidateQueries({ predicate: (q) => q.queryKey[0] !== 'me' && q.queryKey[0] !== 'currencies' }), 150);
    };
    const connect = () => {
      if (stopped) return;
      es = new EventSource('/api/events');
      es.addEventListener('ready', () => { retry = 1000; });
      es.addEventListener('change', refresh);
      es.onerror = () => {
        es?.close();
        // Back off up to a minute; a signed-out session gets 401 and stops trying once 'me' turns null.
        timer = setTimeout(connect, retry);
        retry = Math.min(retry * 2, 60_000);
        qc.invalidateQueries({ queryKey: ['me'] });
      };
    };
    connect();
    return () => {
      stopped = true;
      clearTimeout(timer);
      clearTimeout(pending);
      es?.close();
    };
  }, [enabled, qc]);
}
