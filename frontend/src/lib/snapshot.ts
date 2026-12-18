// A small copy of what you last saw (who you are, your tables and their members, people, currencies),
// kept on this device so the installed app can open and take new expenses without a connection.
// Balances shown offline are marked as possibly out of date. Cleared when you sign out.
import type { QueryClient } from '@tanstack/react-query';

const KEY = 'splitmint.snapshot';
const KEEP = new Set(['me', 'groups', 'group', 'friends', 'currencies', 'dashboard']);

export function restoreSnapshot(qc: QueryClient) {
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) ?? '[]') as [unknown[], unknown][];
    for (const [key, data] of saved) qc.setQueryData(key, data, { updatedAt: 1 });
  } catch {
    localStorage.removeItem(KEY);
  }
}

export function keepSnapshot(qc: QueryClient) {
  let timer: ReturnType<typeof setTimeout> | undefined;
  qc.getQueryCache().subscribe((ev) => {
    if (ev.type !== 'updated' || !KEEP.has(String(ev.query.queryKey[0]))) return;
    clearTimeout(timer);
    timer = setTimeout(() => {
      const me = qc.getQueryData(['me']);
      if (!me) return localStorage.removeItem(KEY);
      const rows = qc.getQueryCache().getAll()
        .filter((q) => KEEP.has(String(q.queryKey[0])) && q.state.status === 'success' && q.state.data != null)
        .map((q) => [q.queryKey, q.state.data]);
      try {
        localStorage.setItem(KEY, JSON.stringify(rows));
      } catch {
        /* storage full: the app still works online */
      }
    }, 500);
  });
}

export function dropSnapshot() {
  localStorage.removeItem(KEY);
}
