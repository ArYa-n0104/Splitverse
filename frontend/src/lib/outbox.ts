// Expenses and payments added without a connection wait here, on this device, until they can be sent.
// Each one keeps the Idempotency-Key it was created with, so sending it twice (a flaky connection, two
// tabs, a retry after a timeout) still creates it only once on the server.
import { useSyncExternalStore } from 'react';
import { ApiError, post } from './api';

export type Outgoing = { key: string; path: '/api/expenses' | '/api/payments'; body: unknown; label: string; createdAt: string; error?: string };

const listeners = new Set<() => void>();
let userId: string | null = null;
let items: Outgoing[] = [];
let sending = false;

const storageKey = () => `splitmint.outbox.${userId}`;

function save() {
  if (userId) localStorage.setItem(storageKey(), JSON.stringify(items));
  items = [...items];
  listeners.forEach((l) => l());
}

/** Loads the outbox of the person who is signed in (each person on a shared device has their own). */
export function openOutbox(id: string | null) {
  if (id === userId) return;
  userId = id;
  try {
    items = id ? (JSON.parse(localStorage.getItem(storageKey()) ?? '[]') as Outgoing[]) : [];
  } catch {
    items = [];
  }
  save();
}

export function queue(o: Omit<Outgoing, 'createdAt'>) {
  items.push({ ...o, createdAt: new Date().toISOString() });
  save();
}

export function discard(key: string) {
  items = items.filter((i) => i.key !== key);
  save();
}

export function clearOutbox(id: string) {
  localStorage.removeItem(`splitmint.outbox.${id}`);
  if (id === userId) {
    items = [];
    save();
  }
}

/** True for "couldn't reach the server", as opposed to the server saying no. */
export function isOffline(e: unknown): boolean {
  return !(e instanceof ApiError) || e.status === 0 || e.status === 502 || e.status === 503 || e.status === 504;
}

/** Sends everything waiting, oldest first. Stops at the first network failure and tries again later. */
export async function flush(): Promise<number> {
  if (sending || !userId || !items.length || (typeof navigator !== 'undefined' && !navigator.onLine)) return 0;
  sending = true;
  let sent = 0;
  try {
    for (const it of [...items]) {
      if (it.error) continue;
      try {
        await post(it.path, it.body, { idempotencyKey: it.key });
        items = items.filter((i) => i.key !== it.key);
        sent++;
        save();
      } catch (e) {
        if (isOffline(e)) break;
        if (e instanceof ApiError && e.status === 401) break; // signed out: keep it for after sign-in
        // The server refused it (say, someone left the table). Keep it so it isn't lost silently.
        it.error = e instanceof ApiError ? e.message : 'Could not send';
        save();
      }
    }
  } finally {
    sending = false;
  }
  return sent;
}

export function useOutbox(): Outgoing[] {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => items,
  );
}
