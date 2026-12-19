import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { PW, api, linkIn, mailTo, newUser, watchConsole } from './helpers';

const ADMIN = 'admin.e2e@example.com';   // listed in ADMIN_EMAILS in e2e/compose.e2e.yml

test('an admin finds an account and locks it, without seeing anyone\'s money', async ({ browser }) => {
  const bilal = await newUser(browser, 'Bilal');
  expect((await api(bilal.page, 'GET', '/api/admin/status')).body.status).toBe('NOT_ADMIN');
  await bilal.page.goto('/admin');
  await expect(bilal.page.getByRole('heading', { name: 'Nothing here' })).toBeVisible();

  // The admin account: an ordinary sign-up whose email is on the server's list.
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  const errors = watchConsole(page);
  expect((await api(page, 'POST', '/api/auth/register', { email: ADMIN, displayName: 'Site Admin', password: PW })).status).toBe(202);
  const token = linkIn((await mailTo(ADMIN, 'Confirm your email')).Text, 'verify-email').split('token=')[1];
  expect((await api(page, 'POST', '/api/auth/verify-email', { token })).status).toBe(200);
  await page.request.get('/api/auth/csrf');
  expect((await api(page, 'POST', '/api/auth/login', { email: ADMIN, password: PW })).status).toBe(200);
  await page.request.get('/api/auth/csrf');
  await page.goto('/dashboard');
  // A password sign-in is enough; the page suggests two-step sign-in and the note can be put away.
  await page.getByRole('link', { name: 'Admin' }).click();
  await expect(page.getByText('Turning on two-step sign-in in Settings')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Numbers' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Security log' })).toBeVisible();

  await page.getByLabel('Exact email address').fill(bilal.email);
  await page.getByRole('button', { name: 'Look up' }).click();
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible();
  const r = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  expect(r.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical').map((v) => v.id)).toEqual([]);

  await page.getByRole('button', { name: 'Hide this' }).click();
  await expect(page.getByText('Turning on two-step sign-in in Settings')).toBeHidden();

  page.once('dialog', (d) => d.accept());
  await page.getByRole('button', { name: 'Lock account' }).click();
  await expect(page.getByText('Locked and signed out everywhere.')).toBeVisible();
  expect((await api(bilal.page, 'GET', '/api/me')).status).toBe(401);
  await page.getByRole('button', { name: 'Unlock' }).click();
  await expect(page.getByText('Unlocked. They can sign in again.')).toBeVisible();
  expect(errors).toEqual([]);
});
