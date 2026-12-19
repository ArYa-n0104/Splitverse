import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { api, expense, newUser, table } from './helpers';

/** Serious and critical accessibility problems on the page, as axe-core reports them (WCAG 2.1 A and AA). */
async function a11y(page: Page) {
  const r = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze();
  return r.violations
    .filter((v) => v.impact === 'serious' || v.impact === 'critical')
    .map((v) => `${v.id}: ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join(' | ')}`);
}

test('plain words fill in an expense, and a table budget warns when spending gets close', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat 4B', bilal);
  expect((await api(asha.page, 'PUT', `/api/groups/${g}/budget`, { amountMinor: 100000, currency: 'INR' })).status).toBe(200);

  const p = asha.page;
  await p.goto(`/groups/${g}`);
  await p.getByRole('button', { name: '+ Add expense' }).click();
  const form = p.getByRole('dialog', { name: 'Add an expense' });
  await form.getByLabel('Type it in plain words').fill('900 for dinner with Bilal, I paid');
  await form.getByRole('button', { name: 'Fill in' }).click();
  await expect(form.getByLabel('Amount', { exact: true }).first()).toHaveValue(/^900(\.00)?$/);
  await expect(form.getByLabel('What was it for?')).toHaveValue(/dinner/i);
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();

  await expect(p.getByText('This table has used 90% of its budget.')).toBeVisible();
  await expect(p.getByRole('progressbar', { name: 'Share of the budget used' })).toHaveAttribute('value', '90');
  // Bilal sees the same warning.
  await bilal.page.goto(`/groups/${g}`);
  await expect(bilal.page.getByText('This table has used 90% of its budget.')).toBeVisible();
  expect(asha.errors).toEqual([]);
});

test('"Why?" lists every expense behind a balance with a running total', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Trip', bilal);
  await expense(asha, g, 'Hotel', 400000, [asha, bilal]);
  await expense(bilal, g, 'Cab', 60000, [asha, bilal]);

  const p = asha.page;
  await p.goto('/dashboard');
  await p.getByRole('button', { name: 'Why? See every expense with Bilal' }).click();
  const dialog = p.getByRole('dialog');
  await expect(dialog.getByRole('row')).toHaveCount(3);
  await expect(dialog.getByRole('row').nth(1)).toContainText('Hotel');
  await expect(dialog.getByRole('row').nth(2)).toContainText('Cab');
  // 2,000 owed to Asha for the hotel, less 300 she owes for the cab.
  await expect(dialog.getByRole('row').nth(2)).toContainText('1,700.00');
  await p.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  // Focus goes back to the button that opened it.
  await expect(p.getByRole('button', { name: 'Why? See every expense with Bilal' })).toBeFocused();
});

test('with approval on, an edit waits for someone else to approve it and the history shows both', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat 4B', bilal);
  const id = await expense(asha, g, 'Internet', 60000, [asha, bilal]);

  await asha.page.goto(`/groups/${g}`);
  await asha.page.getByRole('tab', { name: 'Settings' }).click();
  await asha.page.getByLabel(/Ask for approval/).check();
  await asha.page.getByRole('button', { name: 'Save changes' }).click();
  await expect(asha.page.getByLabel(/Ask for approval/)).toBeChecked();

  const b = bilal.page;
  await b.goto(`/expenses/${id}`);
  await b.getByRole('button', { name: 'Edit', exact: true }).click();
  const form = b.getByRole('dialog', { name: 'Edit expense' });
  await form.getByLabel('Amount', { exact: true }).first().fill('900');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();
  await expect(b.getByText('Waiting for approval')).toBeVisible();
  await expect(b.getByText('Amount: INR 600.00 → INR 900.00')).toBeVisible();
  await expect(b.getByRole('button', { name: 'Approve' })).toHaveCount(0);

  const a = asha.page;
  await a.goto(`/expenses/${id}`);
  await a.getByRole('button', { name: 'Approve' }).click();
  await expect(a.getByText('Waiting for approval')).toBeHidden();
  await expect(a.getByRole('heading', { level: 1 })).toContainText('Internet');
  const history = a.locator('.history');
  await expect(history).toContainText('approved by You');
  await expect(history).toContainText('Amount: INR 600.00 → INR 900.00');
  expect(asha.errors).toEqual([]);
  expect(bilal.errors).toEqual([]);
});

test('a Splitwise CSV export is previewed, names are matched, and the rows are imported once', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Old flat', bilal);
  const csv = [
    'Date,Description,Category,Cost,Currency,Asha,Bilal',
    '2025-03-01,Groceries,Groceries,800.00,INR,400.00,-400.00',
    '2025-03-04,"=HYPERLINK(""x"")",Dining out,300.00,INR,-150.00,150.00',
    '2025-03-09,Bilal paid Asha,Payment,250.00,INR,-250.00,250.00',
    '',
    ',Total balance,,,INR,0.00,0.00',
  ].join('\n');

  const p = asha.page;
  await p.goto(`/groups/${g}`);
  await p.getByRole('tab', { name: 'Settings' }).click();
  await p.getByLabel('CSV file from Splitwise').setInputFiles({ name: 'old-flat.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
  await expect(p.getByText('2 expenses and 1 payments from 2025-03-01 to 2025-03-09.')).toBeVisible();
  await expect(p.getByText('The totals line matches the rows.')).toBeVisible();
  // Both names were matched to the people at the table by themselves; check before importing.
  const pickers = p.locator('.card', { hasText: 'Who is who?' }).getByRole('combobox');
  await expect(pickers).toHaveCount(2);
  await expect(pickers.nth(0)).toHaveValue(asha.id);
  await expect(pickers.nth(1)).toHaveValue(bilal.id);
  await p.getByRole('button', { name: 'Import 3 rows' }).click();
  await expect(p.getByText('Imported 2 expenses and 1 payments.')).toBeVisible();

  await p.getByRole('tab', { name: 'Expenses' }).click();
  await expect(p.getByText('Groceries').first()).toBeVisible();
  // The spreadsheet formula was turned into plain text, never kept as a formula.
  await expect(p.getByText('HYPERLINK("x")')).toBeVisible();

  // The same file can't be imported twice.
  await p.getByRole('tab', { name: 'Settings' }).click();
  await p.getByLabel('CSV file from Splitwise').setInputFiles({ name: 'old-flat.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
  await expect(p.getByText('This file was already imported into this table.')).toBeVisible();
});

test('an expense added offline waits on the device and is sent once the connection is back', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Hostel', bilal);
  const p = asha.page;
  await p.goto(`/groups/${g}`);
  await expect(p.getByRole('heading', { name: 'Hostel' })).toBeVisible();

  await asha.ctx.setOffline(true);
  await p.getByRole('button', { name: '+ Add expense' }).click();
  const form = p.getByRole('dialog', { name: 'Add an expense' });
  await form.getByLabel('What was it for?').fill('Laundry');
  await form.getByLabel('Amount', { exact: true }).first().fill('240');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();
  await expect(p.getByText("You're offline. 1 saved on this device and will be sent when you're back online.")).toBeVisible();

  await asha.ctx.setOffline(false);
  await expect(p.getByText(/saved on this device/)).toBeHidden({ timeout: 15_000 });
  await expect(p.getByText('Laundry')).toBeVisible();
  // Sent exactly once, even though the app may have retried.
  const list = await api(p, 'GET', `/api/expenses?groupId=${g}`);
  const items = list.body.items as { description: string }[];
  expect(items.filter((e) => e.description === 'Laundry')).toHaveLength(1);
});

for (const look of [
  { name: 'light, English', prefs: { theme: 'light', lang: 'en' } },
  { name: 'dark, English', prefs: { theme: 'dark', lang: 'en' } },
  { name: 'dark, Hindi', prefs: { theme: 'dark', lang: 'hi' } },
]) {
  test(`no serious accessibility problems on the main screens (${look.name})`, async ({ browser }) => {
    const asha = await newUser(browser, 'Asha');
    const bilal = await newUser(browser, 'Bilal');
    const g = await table(asha, 'Flat 4B', bilal);
    const id = await expense(asha, g, 'Rent', 2000000, [asha, bilal]);
    const p = asha.page;
    await p.addInitScript((prefs) => localStorage.setItem('splitmint.prefs', JSON.stringify(prefs)), look.prefs);

    const found: Record<string, string[]> = {};
    for (const path of ['/dashboard', `/groups/${g}`, `/expenses/${id}`, '/settings']) {
      await p.goto(path);
      await expect(p.locator('main h1').first()).toBeVisible();
      found[path] = await a11y(p);
    }
    await p.goto(`/groups/${g}`);
    await p.getByRole('button', { name: look.prefs.lang === 'hi' ? '+ खर्च जोड़ें' : '+ Add expense' }).click();
    await expect(p.getByRole('dialog')).toBeVisible();
    found['add expense'] = await a11y(p);
    expect(found).toEqual({ '/dashboard': [], [`/groups/${g}`]: [], [`/expenses/${id}`]: [], '/settings': [], 'add expense': [] });

    if (look.prefs.lang === 'hi') {
      await expect(p.locator('html')).toHaveAttribute('lang', 'hi');
      await expect(p.getByRole('link', { name: 'सेटिंग्स' })).toBeVisible();
    }
    if (look.prefs.theme === 'dark') await expect(p.locator('html')).toHaveAttribute('data-theme', 'dark');
    expect(asha.errors).toEqual([]);
  });
}

test('no serious accessibility problems on the home page, sign-in and sign-up', async ({ page }) => {
  const found: Record<string, string[]> = {};
  for (const path of ['/', '/login', '/register']) {
    await page.goto(path);
    await expect(page.locator('h1').first()).toBeVisible();
    found[path] = await a11y(page);
  }
  await page.goto('/');
  await page.getByText('Is it really free?').click();
  await expect(page.getByText('There are no paid plans and no ads.', { exact: false })).toBeVisible();
  found['questions open'] = await a11y(page);
  expect(found).toEqual({ '/': [], '/login': [], '/register': [], 'questions open': [] });
});

test('the keyboard alone can reach the main content and add an expense', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const p = asha.page;
  await p.goto('/dashboard');
  await expect(p.locator('main h1').first()).toBeVisible();
  await p.keyboard.press('Tab');
  const skip = p.getByRole('link', { name: 'Skip to content' });
  await expect(skip).toBeFocused();
  await p.keyboard.press('Enter');
  await expect(p.locator('#main')).toBeFocused();

  // Tab inside a dialog stays inside it.
  await p.goto('/dashboard?add=1');
  const dialog = p.getByRole('dialog', { name: 'Add an expense' });
  await expect(dialog).toBeVisible();
  for (let i = 0; i < 60; i++) {
    await p.keyboard.press('Tab');
    expect(await dialog.evaluate((d) => d.contains(document.activeElement))).toBe(true);
  }
  await p.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
});
