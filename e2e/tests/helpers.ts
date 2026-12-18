import { expect, type Browser, type BrowserContext, type Page } from '@playwright/test';

export const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
export const PW = 'a long passphrase for tests';
const run = Math.random().toString(36).slice(2, 7);
let n = 0;
export const email = (name: string) => `${name.toLowerCase()}.${run}${n++}@example.com`;

/** Polls Mailpit for the newest message to an address whose subject contains the text. */
export async function mailTo(to: string, subject: string): Promise<{ Subject: string; Text: string }> {
  for (let i = 0; i < 40; i++) {
    const res = await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}`);
    const list = (await res.json()).messages as { ID: string; Subject: string }[];
    const hit = list.find((m) => m.Subject.includes(subject));
    if (hit) return (await fetch(`${MAILPIT}/api/v1/message/${hit.ID}`)).json();
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error(`no "${subject}" email to ${to}`);
}

export function linkIn(text: string, path: string): string {
  const m = text.match(new RegExp(`https?://\\S*${path}\\?token=[A-Za-z0-9_-]+`));
  if (!m) throw new Error(`no ${path} link in email`);
  return m[0];
}

async function xsrf(ctx: BrowserContext) {
  return (await ctx.cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
}

/** Calls the API from inside a browser context, the way the app does: session cookie plus the CSRF header. */
export async function api(page: Page, method: string, path: string, data?: unknown) {
  if (!(await xsrf(page.context()))) await page.request.get('/api/auth/csrf');
  const res = await page.request.fetch(path, { method, data, headers: { 'X-XSRF-TOKEN': await xsrf(page.context()) } });
  const body = res.headers()['content-type']?.includes('json') ? await res.json() : null;
  return { status: res.status(), body };
}

export type User = { ctx: BrowserContext; page: Page; id: string; email: string; name: string; errors: string[] };

/** A signed-in person in their own browser, set up through the API so tests stay quick. */
export async function newUser(browser: Browser, name: string, opts: { upi?: string } = {}): Promise<User> {
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  const errors = watchConsole(page);
  const address = email(name);
  expect((await api(page, 'POST', '/api/auth/register', { email: address, displayName: name, password: PW })).status).toBe(202);
  const token = linkIn((await mailTo(address, 'Confirm your email')).Text, 'verify-email').split('token=')[1];
  expect((await api(page, 'POST', '/api/auth/verify-email', { token })).status).toBe(200);
  await page.request.get('/api/auth/csrf');
  const login = await api(page, 'POST', '/api/auth/login', { email: address, password: PW });
  expect(login.status).toBe(200);
  await page.request.get('/api/auth/csrf'); // the session changed, so get the new CSRF token
  if (opts.upi) expect((await api(page, 'PUT', '/api/me/upi', { upiId: opts.upi, password: PW })).status).toBe(200);
  return { ctx, page, id: login.body.id, email: address, name, errors };
}

export async function table(owner: User, name: string, ...others: User[]): Promise<string> {
  const r = await api(owner.page, 'POST', '/api/groups', {
    name, kind: 'HOME', defaultCurrency: 'INR', members: others.map((o) => ({ email: o.email })),
  });
  expect(r.status).toBe(201);
  return r.body.group.id;
}

export async function expense(by: User, groupId: string, description: string, totalMinor: number, sharers: User[], date?: string, category = 'food') {
  const r = await api(by.page, 'POST', '/api/expenses', {
    groupId, description, category, currency: 'INR', totalMinor, date: date ?? new Date().toISOString().slice(0, 10),
    splitType: 'EQUAL', payers: [{ userId: by.id, amountMinor: totalMinor }], shares: sharers.map((s) => ({ userId: s.id })),
  });
  expect(r.status).toBe(201);
  return r.body.id as string;
}

/** Collects console errors and failed page scripts, so a test can assert the page ran cleanly. */
export function watchConsole(page: Page): string[] {
  const errors: string[] = [];
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', (e) => errors.push(e.message));
  return errors;
}
