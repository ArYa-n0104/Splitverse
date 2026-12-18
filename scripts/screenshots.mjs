// Drives the running app in headless Chromium and saves screenshots to docs/screenshots.
// Also fails loudly on any browser console error (CSP violations show up there).
// Usage (inside the Playwright image): node screenshots.mjs http://localhost:8080 /tmp/demo.json /out
import { chromium } from 'playwright';
import fs from 'node:fs';

const [base, demoFile, out] = process.argv.slice(2);
const demo = JSON.parse(fs.readFileSync(demoFile, 'utf8'));
const browser = await chromium.launch();
const errors = [];
async function newPage(w = 1280, h = 860) {
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 1 });
  const p = await ctx.newPage();
  // A 401 from /api/me is how a signed-out visitor is detected, so it isn't an error here.
  p.on('console', (m) => m.type() === 'error' && !m.text().includes('status of 401') && errors.push(m.text()));
  p.on('pageerror', (e) => errors.push(String(e)));
  return p;
}
const shot = async (p, name, full = false) => { await p.waitForTimeout(400); await p.screenshot({ path: `${out}/${name}.png`, fullPage: full }); console.log('saved', name); };

const anon = await newPage();
await anon.goto(base + '/');
await shot(anon, '01-landing', true);
await anon.goto(base + '/register');
await shot(anon, '02-sign-up');

const p = await newPage();
await p.goto(base + '/login');
await p.getByLabel('Email').fill(demo.email);
await p.getByLabel('Password').fill(demo.password);
await p.getByRole('button', { name: 'Sign in' }).click();
await p.waitForURL('**/dashboard');
await p.getByText('People who owe you').waitFor();
await shot(p, '03-overview', true);

await p.goto(`${base}/groups/${demo.goa}`);
await p.getByText('Homestay, 3 nights').waitFor();
await shot(p, '04-table-expenses', true);
await p.getByRole('tab', { name: 'Balances' }).click();
await shot(p, '05-table-balances-simplified', true);

await p.goto(`${base}/groups/${demo.flat}`);
await p.getByText('December rent').waitFor();
await p.getByRole('button', { name: '+ Add expense' }).click();
await p.getByLabel('What was it for?').fill('Cooking gas cylinder');
await p.getByLabel('Amount', { exact: true }).first().fill('1105.50');
await p.getByRole('button', { name: 'Percent', exact: true }).click();
const inputs = p.locator('.splitgrid input[aria-label^="Value for"]');
await inputs.nth(0).fill('50');
await inputs.nth(1).fill('25');
await inputs.nth(2).fill('25');
await shot(p, '06-add-expense-percent');
await p.getByRole('button', { name: 'Save' }).click();
await p.getByText('Cooking gas cylinder').waitFor();

await p.goto(`${base}/expenses/${demo.stay}`);
await p.getByText('Worth it for the sunrise view').waitFor();
await shot(p, '07-expense-detail', true);

await p.goto(`${base}/friends/${demo.kabir}`);
await p.getByRole('button', { name: 'Settle up' }).click();
await shot(p, '08-settle-up');
await p.keyboard.press('Escape');

await p.goto(`${base}/activity`);
await shot(p, '09-activity', true);

await p.goto(`${base}/settings`);
await p.getByRole('button', { name: 'Set up' }).click();
await p.getByText('Scan the code').waitFor();
await shot(p, '10-settings-2fa', true);

// Round two: reading a bill photo, spending insights and paying by UPI.
await p.goto(`${base}/groups/${demo.flat}`);
await p.getByText('December rent').waitFor();
const bill = await p.evaluate(async () => {
  const lines = ['FRESH BASKET SUPERMARKET', 'MG Road, Pune', 'Date: 12/11/2026', '', 'Milk 1L              62.00',
    'Bread                45.00', 'Eggs (12)            96.00', '', 'Sub Total           203.00', 'CGST 2.5%             5.08',
    'SGST 2.5%             5.08', 'Grand Total         213.16', '', 'Thank you'];
  const c = document.createElement('canvas');
  c.width = 900; c.height = 60 + lines.length * 48;
  const x = c.getContext('2d');
  x.fillStyle = '#fff'; x.fillRect(0, 0, c.width, c.height);
  x.fillStyle = '#000'; x.font = '30px monospace';
  lines.forEach((l, i) => x.fillText(l, 40, 60 + i * 48));
  return c.toDataURL('image/png').split(',')[1];
});
await p.getByRole('button', { name: '+ Add expense' }).click();
const form = p.getByRole('dialog', { name: 'Add an expense' });
await form.getByTestId('scan-input').setInputFiles({ name: 'bill.png', mimeType: 'image/png', buffer: Buffer.from(bill, 'base64') });
await form.getByLabel('Items read from the bill').waitFor({ timeout: 30000 });
await shot(p, '12-scan-a-bill');
// Round four: who had what. Tax is shared in proportion to each person's items.
await form.getByRole('button', { name: 'Split by item' }).click();
await form.locator('.items-editor').scrollIntoViewIfNeeded();
await shot(p, '15-split-by-item');
await p.keyboard.press('Escape');

await p.goto(`${base}/insights`);
await p.locator('.chart').first().waitFor();
await shot(p, '13-insights', true);

const k = await newPage();
await k.goto(base + '/login');
await k.getByLabel('Email').fill(demo.kabirEmail);
await k.getByLabel('Password').fill(demo.password);
await k.getByRole('button', { name: 'Sign in' }).click();
await k.waitForURL('**/dashboard');
await k.goto(`${base}/groups/${demo.flat}`);
await k.getByRole('tab', { name: 'Balances' }).click();
await k.getByRole('button', { name: 'Pay', exact: true }).first().click();
await k.getByRole('button', { name: 'Pay with UPI' }).click();
await k.getByAltText(/UPI QR code to pay/).waitFor();
await shot(k, '14-pay-with-upi');

// Round four: budget warning, "Why?", Splitwise import, edit approval, dark mode and Hindi.
async function call(page, method, path, data) {
  const xsrf = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const r = await page.request.fetch(base + path, { method, data, headers: { 'X-XSRF-TOKEN': xsrf } });
  if (!r.ok()) throw new Error(`${method} ${path} -> ${r.status()}`);
  return r.headers()['content-type']?.includes('json') ? r.json() : null;
}
const flat = await call(p, 'GET', `/api/groups/${demo.flat}`);
await call(p, 'PUT', `/api/groups/${demo.flat}/budget`, { amountMinor: 3500000, currency: 'INR' });
await p.goto(`${base}/groups/${demo.flat}`);
await p.locator('.budget').waitFor();
await shot(p, '16-table-budget');

await p.goto(`${base}/dashboard`);
await p.getByRole('button', { name: /^Why\? See every expense with Kabir/ }).first().click();
await p.locator('table.why').waitFor();
await shot(p, '17-why-do-i-owe-this');
await p.keyboard.press('Escape');

const csv = ['Date,Description,Category,Cost,Currency,Meera,Kabir,Tara',
  '2026-06-02,Electricity June,Utilities,2400.00,INR,1600.00,-800.00,-800.00',
  '2026-06-05,Groceries,Groceries,1350.00,INR,-450.00,900.00,-450.00',
  '2026-06-11,Kabir paid Meera,Payment,800.00,INR,-800.00,800.00,0.00',
  '', ',Total balance,,,INR,350.00,900.00,-1250.00'].join('\n');
await p.goto(`${base}/groups/${demo.flat}`);
await p.getByRole('tab', { name: 'Settings' }).click();
await p.getByLabel('CSV file from Splitwise').setInputFiles({ name: 'flat.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
await p.getByText('Who is who?').waitFor();
await p.locator('.card', { hasText: 'Import from Splitwise' }).scrollIntoViewIfNeeded();
await shot(p, '18-import-from-splitwise');

await call(p, 'PATCH', `/api/groups/${demo.flat}`, { name: flat.group.name, kind: flat.group.kind, defaultCurrency: flat.group.defaultCurrency, simplifyDebts: flat.group.simplifyDebts, editApproval: true });
await k.goto(`${base}/groups/${demo.flat}`);
const rent = (await call(k, 'GET', `/api/expenses?groupId=${demo.flat}`)).items.find((e) => e.description === 'December rent');
await k.goto(`${base}/expenses/${rent.id}`);
await k.getByRole('button', { name: 'Edit', exact: true }).click();
const edit = k.getByRole('dialog', { name: 'Edit expense' });
await edit.getByLabel('What was it for?').fill('December rent and maintenance');
await edit.getByLabel('Amount', { exact: true }).first().fill('47500');
await edit.getByRole('button', { name: 'Save' }).click();
await k.getByText('Waiting for approval').waitFor();
await p.goto(`${base}/expenses/${rent.id}`);
await p.getByRole('button', { name: 'Approve' }).waitFor();
await shot(p, '19-edit-waiting-for-approval', true);

const dark = await newPage();
await dark.addInitScript(() => localStorage.setItem('splitmint.prefs', JSON.stringify({ theme: 'dark', lang: 'en' })));
await dark.goto(base + '/login');
await dark.getByLabel('Email').fill(demo.email);
await dark.getByLabel('Password').fill(demo.password);
await dark.getByRole('button', { name: 'Sign in' }).click();
await dark.waitForURL('**/dashboard');
await dark.getByText('People who owe you').waitFor();
await shot(dark, '20-dark-mode', true);

const hi = await newPage();
await hi.addInitScript(() => localStorage.setItem('splitmint.prefs', JSON.stringify({ theme: 'light', lang: 'hi' })));
await hi.goto(base + '/login');
await hi.locator('input[type=email]').fill(demo.email);
await hi.locator('input[type=password]').fill(demo.password);
await hi.locator('form button[type=submit], form button.btn').first().click();
await hi.waitForURL('**/dashboard');
await hi.goto(`${base}/groups/${demo.goa}`);
await hi.locator('main h1').waitFor();
await shot(hi, '21-hindi', true);

const m = await newPage(390, 800);
await m.goto(base + '/login');
await m.getByLabel('Email').fill(demo.email);
await m.getByLabel('Password').fill(demo.password);
await m.getByRole('button', { name: 'Sign in' }).click();
await m.waitForURL('**/dashboard');
await m.getByText('People who owe you').waitFor();
await shot(m, '11-mobile-overview', true);

await browser.close();
if (errors.length) { console.error('BROWSER ERRORS:\n' + errors.join('\n')); process.exit(1); }
console.log('no browser console errors');
