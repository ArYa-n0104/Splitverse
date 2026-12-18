// One small fetch wrapper for the whole app.
// - Cookies carry the session (HttpOnly, the script never sees it).
// - Spring Security's SPA CSRF mode sets a readable XSRF-TOKEN cookie; we echo it in X-XSRF-TOKEN.
// - Requests go through wake.track, so a server that is still waking up can be shown as such.
// - Errors come back as { code, message, fields } and are thrown as ApiError.

import { track } from './wake';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fields?: Record<string, string>) {
    super(message);
  }
}

function cookie(name: string): string | null {
  const m = document.cookie.split('; ').find((c) => c.startsWith(name + '='));
  return m ? decodeURIComponent(m.slice(name.length + 1)) : null;
}

let csrfReady: Promise<void> | null = null;
export function ensureCsrf(force = false): Promise<void> {
  if (force || !csrfReady || !cookie('XSRF-TOKEN')) {
    csrfReady = track(fetch('/api/auth/csrf', { credentials: 'same-origin' })).then(() => undefined);
  }
  return csrfReady;
}

type Opts = { idempotencyKey?: string; form?: FormData };

export async function api<T>(method: string, path: string, body?: unknown, opts: Opts = {}): Promise<T> {
  const unsafe = method !== 'GET' && method !== 'HEAD';
  if (unsafe) await ensureCsrf();
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (unsafe) headers['X-XSRF-TOKEN'] = cookie('XSRF-TOKEN') ?? '';
  if (opts.idempotencyKey) headers['Idempotency-Key'] = opts.idempotencyKey;
  let payload: BodyInit | undefined;
  if (opts.form) payload = opts.form;
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  const res = await track(fetch(path, { method, headers, body: payload, credentials: 'same-origin' }));
  // The session id changes on sign-in and sign-out, and the CSRF token with it.
  if (path.startsWith('/api/auth/') && unsafe) csrfReady = null;
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const data = text ? safeJson(text) : undefined;
  if (!res.ok) {
    const d = (data ?? {}) as { code?: string; message?: string; fields?: Record<string, string> };
    throw new ApiError(res.status, d.code ?? 'http_' + res.status, d.message ?? 'Something went wrong', d.fields);
  }
  return data as T;
}

function safeJson(t: string): unknown {
  try {
    return JSON.parse(t);
  } catch {
    return undefined;
  }
}

export const get = <T,>(p: string) => api<T>('GET', p);
export const post = <T,>(p: string, b?: unknown, o?: Opts) => api<T>('POST', p, b ?? {}, o);
export const put = <T,>(p: string, b: unknown) => api<T>('PUT', p, b);
export const patch = <T,>(p: string, b: unknown) => api<T>('PATCH', p, b);
export const del = <T,>(p: string) => api<T>('DELETE', p);

export function newKey(): string {
  return crypto.randomUUID();
}

export function errorText(e: unknown): string {
  if (e instanceof ApiError) {
    if (e.fields && Object.keys(e.fields).length) return e.message + ': ' + Object.values(e.fields).join(', ');
    return e.message;
  }
  return 'Could not reach Splitmint. Check your connection and try again.';
}
