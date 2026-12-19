import { expect, test } from '@playwright/test';
import { api, email, expense, linkIn, mailTo, newUser, PW, table, watchConsole } from './helpers';

test('a new person signs up from the email link, makes a table and splits a bill by percent', async ({ page, browser }) => {
  const errors = watchConsole(page);
  const bilal = await newUser(browser, 'Bilal');
  const me = email('Asha');

  await page.goto('/register');
  await page.getByLabel('Your name').fill('Asha');
  await page.getByLabel('Email').fill(me);
  await page.getByLabel('Password').fill(PW);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('heading', { name: 'Check your inbox' })).toBeVisible();

  await page.goto(linkIn((await mailTo(me, 'Confirm your email')).Text, 'verify-email'));
  await expect(page.getByText(/confirmed|verified/i).first()).toBeVisible();
  await page.goto('/login');
  await page.getByLabel('Email').fill(me);
  await page.getByLabel('Password').fill(PW);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/dashboard/);

  await page.goto('/groups');
  await page.getByRole('button', { name: 'New table' }).click();
  const dialog = page.getByRole('dialog', { name: 'New table' });
  await dialog.getByLabel('Name').first().fill('Flat 4B');
  await dialog.getByLabel('Email').first().fill(bilal.email);
  await dialog.getByRole('button', { name: 'Create' }).click();
  await expect(page.getByRole('heading', { name: 'Flat 4B' })).toBeVisible();

  await page.getByRole('button', { name: /add/i }).first().click();
  const form = page.getByRole('dialog', { name: 'Add an expense' });
  await form.getByLabel('What was it for?').fill('Groceries');
  await form.getByLabel('Amount').fill('1000');
  await form.getByRole('button', { name: 'Percent', exact: true }).click();
  await form.getByLabel('Value for Asha').fill('70');
  await form.getByLabel('Value for Bilal').fill('30');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();

  await page.getByRole('tab', { name: 'Balances' }).click();
  await expect(page.getByText('Bilal pays You')).toBeVisible();
  await expect(page.locator('.list').first()).toContainText('300.00');
  // While signed out, the app asks "who am I?" and gets the expected 401; anything else is a real error.
  expect(errors.filter((e) => !e.includes('status of 401'))).toEqual([]);
});

test('settling up with someone who has a UPI ID shows a QR code and a UPI link', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha', { upi: `asha.${Date.now()}@okdemo` });
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Goa trip', bilal);
  await expense(asha, g, 'Train tickets', 60000, [asha, bilal]);

  const p = bilal.page;
  await p.goto(`/groups/${g}`);
  await p.getByRole('tab', { name: 'Balances' }).click();
  await p.getByRole('button', { name: 'Pay', exact: true }).click();
  await p.getByRole('button', { name: 'Pay with UPI' }).click();
  await expect(p.getByAltText('UPI QR code to pay Asha')).toBeVisible();
  const href = await p.getByRole('link', { name: 'Open UPI app' }).getAttribute('href');
  expect(href).toMatch(/^upi:\/\/pay\?pa=asha\.\d+%40okdemo&pn=Asha&am=300\.00&cu=INR&tn=Splitmint%3A%20Goa%20trip$/);
  // After paying in the UPI app, Bilal says so here. It only counts once Asha confirms the money arrived.
  await p.getByRole('button', { name: "I've paid, ask Asha to confirm" }).click();
  await expect(p.getByText('Waiting for Asha to confirm. It counts once they do.')).toBeVisible();
  await expect(p.getByText('Everyone is square')).toBeHidden();

  await asha.page.goto('/dashboard');
  const card = asha.page.getByRole('region', { name: 'UPI payments to confirm' });
  await expect(card.getByText('Bilal says they paid you')).toBeVisible();
  await card.getByRole('button', { name: 'Got it' }).click();
  await expect(card).toBeHidden();

  await p.reload();
  await p.getByRole('tab', { name: 'Balances' }).click();
  await expect(p.getByText('Everyone is square')).toBeVisible();
  expect(bilal.errors).toEqual([]);
  expect(asha.errors).toEqual([]);
});

test('scanning a bill photo fills in the expense and keeps the photo as the receipt', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat', bilal);
  const p = asha.page;
  await p.goto(`/groups/${g}`);

  // Draw a printed-looking bill in the browser and hand it to the file picker as a PNG.
  const png = await p.evaluate(async () => {
    const lines = ['FRESH BASKET SUPERMARKET', 'MG Road, Pune', 'Date: 12/11/2026', '', 'Milk 1L              62.00',
      'Bread                45.00', 'Eggs (12)            96.00', '', 'Sub Total           203.00', 'CGST 2.5%             5.08',
      'SGST 2.5%             5.08', 'Grand Total         213.16', '', 'Thank you'];
    const c = document.createElement('canvas');
    c.width = 900; c.height = 60 + lines.length * 48;
    const x = c.getContext('2d')!;
    x.fillStyle = '#fff'; x.fillRect(0, 0, c.width, c.height);
    x.fillStyle = '#000'; x.font = '30px monospace';
    lines.forEach((l, i) => x.fillText(l, 40, 60 + i * 48));
    return c.toDataURL('image/png').split(',')[1];
  });
  await p.getByRole('button', { name: /add/i }).first().click();
  const form = p.getByRole('dialog', { name: 'Add an expense' });
  await form.getByTestId('scan-input').setInputFiles({ name: 'bill.png', mimeType: 'image/png', buffer: Buffer.from(png, 'base64') });
  await expect(form.getByLabel('Amount')).toHaveValue('213.16', { timeout: 30_000 });
  await expect(form.getByLabel('What was it for?')).toHaveValue('Fresh Basket Supermarket');
  await expect(form.getByLabel('Date')).toHaveValue('2026-11-12');
  await expect(form.getByLabel('Category')).toHaveValue('groceries');
  await expect(form.getByLabel('Items read from the bill')).toContainText('Bread');
  await form.getByRole('button', { name: 'Save' }).click();
  await expect(form).toBeHidden();

  await p.getByText('Fresh Basket Supermarket').first().click();
  await expect(p.getByAltText('Receipt for Fresh Basket Supermarket')).toBeVisible();
  expect(asha.errors).toEqual([]);
});

test('a tablemate sees a new expense appear without reloading', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat', bilal);
  await bilal.page.goto(`/groups/${g}`);
  await expect(bilal.page.getByRole('heading', { name: 'Flat' })).toBeVisible();
  await bilal.page.waitForTimeout(500); // let the live stream connect

  await expense(asha, g, 'Late night biryani', 84000, [asha, bilal]);
  await expect(bilal.page.getByText('Late night biryani')).toBeVisible({ timeout: 5_000 });
  await expect(bilal.page.locator('.rail .badge')).toBeVisible(); // unread activity count updates too
  expect(bilal.errors).toEqual([]);
});

test('a reminder reaches the other person by email and in the app, once a day', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat', bilal);
  await expense(asha, g, 'Electricity bill', 250000, [asha, bilal]);

  const p = asha.page;
  await p.goto(`/groups/${g}`);
  await p.getByRole('tab', { name: 'Balances' }).click();
  await p.getByRole('button', { name: 'Remind' }).click();
  await expect(p.getByRole('status').filter({ hasText: 'Reminder sent' })).toContainText('Reminder sent to Bilal for INR 1250.00');
  await expect(p.getByRole('button', { name: 'Reminded' })).toBeDisabled();

  const mail = await mailTo(bilal.email, 'A friendly reminder from Asha');
  expect(mail.Text).toContain('you owe INR 1250.00 in Flat');
  await bilal.page.goto('/activity');
  await expect(bilal.page.getByText('Asha sent Bilal a reminder about INR 1250.00 in Flat')).toBeVisible();
  // A second one the same day is refused by the server.
  expect((await api(p, 'POST', '/api/reminders', { toUserId: bilal.id, groupId: g })).status).toBe(429);
  expect(asha.errors).toEqual([]);
});

test('insights chart a table\'s spending by month and category', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const bilal = await newUser(browser, 'Bilal');
  const g = await table(asha, 'Flat', bilal);
  const now = new Date();
  const monthsAgo = (k: number) => new Date(now.getFullYear(), now.getMonth() - k, 5).toLocaleDateString('en-CA');
  await expense(asha, g, 'Groceries', 300000, [asha, bilal], monthsAgo(2), 'groceries');
  await expense(bilal, g, 'Power', 200000, [asha, bilal], monthsAgo(1), 'utilities');
  await expense(asha, g, 'Dinner', 100000, [asha, bilal], monthsAgo(0), 'food');

  const p = asha.page;
  await p.goto('/insights');
  await expect(p.locator('.tile').first()).toContainText('3,000.00');
  await expect(p.locator('.chart svg')).toBeVisible();
  await expect(p.locator('.chart .bar')).toHaveCount(3);

  await p.goto(`/groups/${g}`);
  await p.getByRole('tab', { name: 'Insights' }).click();
  await expect(p.locator('.tile').first()).toContainText('6,000.00');
  await expect(p.locator('.hbars li').first()).toContainText('Groceries');
  await p.getByLabel('Show as tables').check();
  await expect(p.getByRole('cell', { name: 'Power' })).toHaveCount(0);
  await expect(p.getByRole('cell', { name: 'Utilities' })).toBeVisible();
  expect(asha.errors).toEqual([]);
});

test('the phone layout has no sideways scrolling', async ({ browser }) => {
  const asha = await newUser(browser, 'Asha');
  const p = asha.page;
  await p.setViewportSize({ width: 412, height: 915 });
  for (const path of ['/dashboard', '/insights', '/settings']) {
    await p.goto(path);
    await expect(p.locator('.main')).toBeVisible();
    const overflow = await p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    expect(overflow, path).toBeLessThanOrEqual(0);
  }
  expect(asha.errors).toEqual([]);
});
