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
await p.getByLabel('Amount', { exact: true }).fill('1105.50');
await p.getByRole('tab', { name: 'Percent' }).click();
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
