import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { api, newUser, table, watchConsole } from './helpers';

async function axe(page: Page) {
  const r = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  expect(r.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical').map((v) => v.id)).toEqual([]);
}

test('a visitor tries the demo without an account, and the risky parts are switched off', async ({ page }) => {
  const errors = watchConsole(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Try it without signing up' }).click();
  await expect(page.getByRole('note', { name: 'Demo' })).toContainText('Nothing here is real');
  await expect(page.getByText('Goa trip').first()).toBeVisible();
  await axe(page);

  await page.getByRole('link', { name: 'Goa trip' }).first().click();
  await expect(page.getByRole('heading', { name: 'Goa trip' })).toBeVisible();
  // Changing a UPI ID, a password or two-step sign-in is turned off in the demo.
  expect((await api(page, 'PUT', '/api/me/upi', { upiId: 'someone@okbank', password: 'x' })).body.code).toBe('demo_off_limits');
  await page.getByRole('button', { name: 'Make a free account' }).click();
  await expect(page).toHaveURL(/\/register/);
  expect((await api(page, 'GET', '/api/me')).status).toBe(401);
  expect(errors.filter((e) => !e.includes('401'))).toEqual([]);
});

test('an owner shares a join link, a friend joins with it, and turning it off stops it', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const g = await table(asha, 'Goa, Dec');
  await asha.page.goto(`/groups/${g}`);
  await asha.page.getByRole('tab', { name: 'People' }).click();
  await asha.page.getByRole('button', { name: 'Make a join link' }).click();
  await expect(asha.page.getByRole('img', { name: /QR code for the join link/ })).toBeVisible();
  const wa = asha.page.getByRole('link', { name: 'Share on WhatsApp' });
  expect(await wa.getAttribute('href')).toMatch(/^https:\/\/wa\.me\/\?text=/);
  const url = await asha.page.getByRole('textbox', { name: 'Join link' }).inputValue();
  const path = new URL(url).pathname;
  await axe(asha.page);

  // Someone who isn't signed in is asked to sign in first, then lands back on the join page.
  const ctx = await browser.newContext();
  const visitor = await ctx.newPage();
  await visitor.goto(path);
  await expect(visitor.getByRole('heading', { name: 'Sign in to join the table' })).toBeVisible();
  await ctx.close();

  const kabir = await newUser(browser, 'Kabir');
  await kabir.page.goto(path);
  await expect(kabir.page.getByRole('heading', { name: 'Goa, Dec' })).toBeVisible();
  await axe(kabir.page);
  await kabir.page.getByRole('button', { name: 'Join the table' }).click();
  await expect(kabir.page).toHaveURL(new RegExp(`/groups/${g}`));

  await asha.page.reload();
  await asha.page.getByRole('tab', { name: 'People' }).click();
  await expect(asha.page.getByText('1 joined so far.')).toBeVisible();
  await asha.page.getByRole('button', { name: 'Turn the link off' }).click();
  await expect(asha.page.getByRole('button', { name: 'Make a join link' })).toBeVisible();
  const tara = await newUser(browser, 'Tara');
  await tara.page.goto(path);
  await expect(tara.page.getByRole('heading', { name: "This join link doesn't work" })).toBeVisible();
});

test('trip mode turns a baht expense into rupees and keeps what was really paid', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Bangkok', bilal);
  expect((await api(asha.page, 'PATCH', `/api/groups/${g}`, { tripMode: true })).status).toBe(200);
  await asha.page.goto(`/groups/${g}`);
  await asha.page.getByRole('button', { name: /add/i }).first().click();
  const form = asha.page.getByRole('dialog', { name: 'Add an expense' });
  await expect(form.getByText('Trip mode is on')).toBeVisible();
  await form.getByLabel('What was it for?').fill('Night market');
  await form.getByLabel('Currency').selectOption('THB');
  await form.getByLabel('Amount', { exact: true }).fill('850');
  // The rate comes from the bank's daily list when the server can reach it; here we type our own.
  await form.getByLabel('1 THB in INR').fill('2.5');
  await expect(form.getByTestId('fx-box')).toContainText('2,125.00');
  await axe(asha.page);
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();

  await asha.page.getByText('Night market').first().click();
  await expect(asha.page.getByText(/Paid as\s*(THB|฿)\s*850/)).toBeVisible();
  await asha.page.goto(`/groups/${g}`);
  await asha.page.getByRole('tab', { name: 'Balances' }).click();
  await expect(asha.page.locator('.list').first()).toContainText('1,062.50');
});

test('the 90-second tour opens from the home page and the demo, with controls and captions, and never plays by itself', async ({ page }) => {
  const errors = watchConsole(page);
  await page.goto('/');
  await page.getByRole('button', { name: 'Watch how it works (90 sec)' }).click();
  const dialog = page.getByRole('dialog', { name: 'How Splitmint works, in 90 seconds' });
  const video = dialog.locator('video');
  await expect(video).toHaveAttribute('controls', '');
  await expect(video).not.toHaveAttribute('autoplay');
  // Each file's name carries a hash of its content, so a new version is never hidden by a cached old one.
  const files = await video.evaluate((v: HTMLVideoElement) => [
    ...[...v.querySelectorAll('source')].map((s) => [s.getAttribute('src')!, s.getAttribute('type')!]),
    [v.querySelector('track')!.getAttribute('src')!, 'text/vtt'], [v.getAttribute('poster')!, 'image/jpeg']]);
  for (const [path] of files) expect(path).toMatch(/^\/assets\/(splitmint-tour|poster)-[\w-]+\.(mp4|webm|vtt|jpg)$/);
  expect(files.map(([, type]) => type)).toEqual(['video/mp4', 'video/webm', 'text/vtt', 'image/jpeg']);
  expect(await video.evaluate((v: HTMLVideoElement) => v.paused)).toBe(true);
  await axe(page);
  for (const [path, type] of files) {
    const r = await page.request.get(path);
    expect(r.status(), path).toBe(200);
    expect(r.headers()['content-type'], path).toContain(type);
  }
  // The video plays in the page (the CSP allows it) once someone presses play.
  await video.evaluate(async (v: HTMLVideoElement) => { v.muted = true; await v.play(); });
  await expect.poll(() => video.evaluate((v: HTMLVideoElement) => v.currentTime)).toBeGreaterThan(0.5);
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();

  await page.getByRole('button', { name: 'Try it without signing up' }).first().click();
  await page.getByRole('note', { name: 'Demo' }).getByRole('button', { name: 'Watch the 90-second tour' }).click();
  await expect(page.getByRole('dialog', { name: 'How Splitmint works, in 90 seconds' }).locator('video')).toBeVisible();
  expect(errors.filter((e) => !e.includes('401'))).toEqual([]);
});
