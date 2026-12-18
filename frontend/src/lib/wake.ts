import { useSyncExternalStore } from 'react';

/**
 * On a free host the server goes to sleep after about 15 minutes with no visitors and takes up to a
 * minute to start again. This module
 *  - sends one small request the moment the page opens, so the server starts while the page draws
 *    (the page itself can come from Vercel or the app's offline copy, so it shows at once), and
 *  - tells the screen when a request has been waiting a while on a server that may be asleep, so it
 *    can say "Waking up the server…" instead of looking stuck.
 * It never shows for a slow request on a server that answered recently (a receipt scan, say).
 */

export const SLOW_AFTER_MS = 2500;
export const ASLEEP_AFTER_MS = 14 * 60_000;

let pending = 0;
let slow = false;
let lastAnswer = 0;              // when the server last answered anything; 0 = not yet this visit
let timer: ReturnType<typeof setTimeout> | undefined;
const listeners = new Set<() => void>();

function emit() { listeners.forEach((l) => l()); }
function setSlow(v: boolean) { if (slow !== v) { slow = v; emit(); } }

export function mayBeAsleep(now = Date.now()): boolean {
  return lastAnswer === 0 || now - lastAnswer > ASLEEP_AFTER_MS;
}

/** Wraps a request to the server. Resolves or rejects exactly like the promise it is given. */
export function track<T>(p: Promise<T>): Promise<T> {
  const cold = mayBeAsleep();
  pending++;
  if (cold && pending === 1) {
    clearTimeout(timer);
    timer = setTimeout(() => { if (pending > 0 && mayBeAsleep()) setSlow(true); }, SLOW_AFTER_MS);
  }
  const done = (answered: boolean) => {
    pending = Math.max(0, pending - 1);
    if (answered) lastAnswer = Date.now();
    if (answered || pending === 0) { clearTimeout(timer); setSlow(false); }
  };
  return p.then(
    (v) => { done(true); return v; },
    (e) => { done(false); throw e; },
  );
}

/** Any reply at all, even an error page, means the server is up. */
export function noteAnswer() { lastAnswer = Date.now(); }

/** The wake-up call: fire and forget, as soon as the page starts. */
export function wakeServer(fetcher: typeof fetch = fetch): Promise<void> {
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return Promise.resolve();
  return track(fetcher('/actuator/health/liveness', { cache: 'no-store', credentials: 'omit' }))
    .then(() => undefined, () => undefined);
}

export function subscribeWaking(l: () => void): () => void {
  listeners.add(l);
  return () => { listeners.delete(l); };
}
export function isWaking(): boolean { return slow; }

export function useWaking(): boolean {
  return useSyncExternalStore(subscribeWaking, isWaking, () => false);
}

/** For tests. */
export function resetWake() { pending = 0; slow = false; lastAnswer = 0; clearTimeout(timer); listeners.clear(); }
