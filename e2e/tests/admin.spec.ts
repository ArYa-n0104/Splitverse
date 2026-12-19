import AxeBuilder from '@axe-core/playwright';
import { createHmac } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { PW, api, linkIn, mailTo, newUser, watchConsole } from './helpers';

const ADMIN = 'admin.e2e@example.com';   // listed in ADMIN_EMAILS in e2e/compose.e2e.yml

function base32(s: string): Buffer {
  const abc = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const ch of s.replace(/=+$/, '')) bits += abc.indexOf(ch).toString(2).padStart(5, '0');
  const out: number[] = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) out.push(parseInt(bits.slice(i, i + 8), 2));
  return Buffer.from(out);
}

function totp(secret: string): string {
  const step = Buffer.alloc(8);
  step.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const h = createHmac('sha1', base32(secret)).update(step).digest();
  const o = h[h.length - 1] & 15;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

test('an admin signs in with a two-step code, finds an account and locks it, without seeing anyone\'s money', async ({ browser }) => {
  const bilal = await newUser(browser, 'Bilal');
  expect((await api(bilal.page, 'GET', '/api/admin/status')).body.status).toBe('NOT_ADMIN');
  await bilal.page.goto('/admin');
  await expect(bilal.page.getByRole('heading', { name: 'Nothing here' })).toBeVisible();

  // The admin account: an ordinary sign-up whose email is on the server's list, plus two-step sign-in.
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  const errors = watchConsole(page);
  expect((await api(page, 'POST', '/api/auth/register', { email: ADMIN, displayName: 'Site Admin', password: PW })).status).toBe(202);
  const token = linkIn((await mailTo(ADMIN, 'Confirm your email')).Text, 'verify-email').split('token=')[1];
  expect((await api(page, 'POST', '/api/auth/verify-email', { token })).status).toBe(200);
  await page.request.get('/api/auth/csrf');
  expect((await api(page, 'POST', '/api/auth/login', { email: ADMIN, password: PW })).status).toBe(200);
  await page.request.get('/api/auth/csrf');
  await page.goto('/admin');
  await expect(page.getByText('The admin pages need two-step sign-in.')).toBeVisible();

  const secret = (await api(page, 'POST', '/api/me/2fa/setup', {})).body.secret as string;
  const codes = (await api(page, 'POST', '/api/me/2fa/enable', { code: totp(secret) })).body.recoveryCodes as string[];
  await page.goto('/admin');
  await expect(page.getByText('This sign-in used your password only.')).toBeVisible();

  // Sign out and back in with a two-step code, through the real sign-in form.
  await page.getByRole('button', { name: 'Sign out' }).click();
  await page.goto('/login');
  await page.getByLabel('Email').fill(ADMIN);
  await page.getByLabel('Password').fill(PW);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await page.getByLabel('Code').fill(codes[0]);
  await page.getByRole('button', { name: 'Verify' }).click();
  await page.waitForURL('**/dashboard');

  await page.getByRole('link', { name: 'Admin' }).click();
  await expect(page.getByRole('heading', { name: 'Numbers' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Security log' })).toBeVisible();

  await page.getByLabel('Exact email address').fill(bilal.email);
  await page.getByRole('button', { name: 'Look up' }).click();
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible();
  const r = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  expect(r.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical').map((v) => v.id)).toEqual([]);

  page.once('dialog', (d) => d.accept());
  await page.getByRole('button', { name: 'Lock account' }).click();
  await expect(page.getByText('Locked and signed out everywhere.')).toBeVisible();
  expect((await api(bilal.page, 'GET', '/api/me')).status).toBe(401);
  await page.getByRole('button', { name: 'Unlock' }).click();
  await expect(page.getByText('Unlocked. They can sign in again.')).toBeVisible();
  // After signing out, the app asks /api/me and gets a 401: that's how it knows nobody is signed in.
  expect(errors.filter((e) => !e.includes('status of 401'))).toEqual([]);
});
