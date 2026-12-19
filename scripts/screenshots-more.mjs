// The screenshots for the demo, trip mode, join links and the monthly email switch (22 to 27).
// Usage (inside the Playwright image): node screenshots-more.mjs http://localhost:8080 /tmp/demo.json /out
import { chromium } from 'playwright';
import fs from 'node:fs';
const [base, demoFile, out] = process.argv.slice(2);
const demo = JSON.parse(fs.readFileSync(demoFile, 'utf8'));
const browser = await chromium.launch();
const errors = [];
async function newPage(w = 1280, h = 860) {
  const ctx = await browser.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 1 });
  const p = await ctx.newPage();
  p.on('console', (m) => m.type() === 'error' && !m.text().includes('status of 401') && !m.text().includes('status of 503') && errors.push(m.text()));
  p.on('pageerror', (e) => errors.push(String(e)));
  return p;
}
const shot = async (p, name, full = false) => { await p.waitForTimeout(400); await p.screenshot({ path: `${out}/${name}.png`, fullPage: full }); console.log('saved', name); };
async function call(page, method, path, data) {
  const xsrf = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const r = await page.request.fetch(base + path, { method, data, headers: { 'X-XSRF-TOKEN': xsrf } });
  if (!r.ok()) throw new Error(`${method} ${path} -> ${r.status()}`);
  return r.headers()['content-type']?.includes('json') ? r.json() : null;
}

const p = await newPage();
await p.goto(base + '/login');
await p.getByLabel('Email').fill(demo.email);
await p.getByLabel('Password').fill(demo.password);
await p.getByRole('button', { name: 'Sign in' }).click();
await p.waitForURL('**/dashboard');

// Trip mode
await call(p, 'PATCH', `/api/groups/${demo.goa}`, { tripMode: true });
await p.goto(`${base}/groups/${demo.goa}`);
await p.getByRole('button', { name: '+ Add expense' }).click();
const form = p.getByRole('dialog', { name: 'Add an expense' });
await form.getByLabel('What was it for?').fill('Dinner in Bangkok');
await form.getByLabel('Currency').selectOption('THB');
await form.getByLabel('Amount', { exact: true }).first().fill('1850');
await form.getByLabel('1 THB in INR').fill('2.4567');
await form.getByTestId('fx-box').scrollIntoViewIfNeeded();
await shot(p, '23-trip-mode-rate');
await form.getByRole('button', { name: 'Save' }).click();
await form.waitFor({ state: 'hidden' });
await p.getByText('Dinner in Bangkok').first().click();
await p.getByText(/Paid as/).waitFor();
await shot(p, '24-trip-mode-expense');
await call(p, 'PATCH', `/api/groups/${demo.goa}`, { tripMode: false });

// Join link
await p.goto(`${base}/groups/${demo.flat}`);
await p.getByRole('tab', { name: 'People' }).click();
await p.getByRole('button', { name: 'Make a join link' }).click();
await p.getByRole('img', { name: /QR code for the join link/ }).waitFor();
await p.getByRole('img', { name: /QR code for the join link/ }).scrollIntoViewIfNeeded();
await shot(p, '25-join-link');
const url = await p.getByRole('textbox', { name: 'Join link' }).inputValue();

const ph = await newPage(390, 760);
await ph.goto(base + '/register');
// a fresh person on a phone opening the link
const email = `riya.${Date.now()}@example.com`;
await call(ph, 'GET', '/api/auth/csrf').catch(() => {});
await ph.request.get(base + '/api/auth/csrf');
await call(ph, 'POST', '/api/auth/register', { email, displayName: 'Riya', password: demo.password });
const mails = await (await fetch('http://localhost:8025/api/v1/search?query=' + encodeURIComponent('to:' + email))).json();
const msg = await (await fetch('http://localhost:8025/api/v1/message/' + mails.messages[0].ID)).json();
const token = msg.Text.match(/verify-email\?token=([\w-]+)/)[1];
await call(ph, 'POST', '/api/auth/verify-email', { token });
await ph.request.get(base + '/api/auth/csrf');
await call(ph, 'POST', '/api/auth/login', { email, password: demo.password });
await ph.goto(base + new URL(url).pathname);
await ph.getByRole('button', { name: 'Join the table' }).waitFor();
await shot(ph, '26-join-page-phone');

// Monthly summary switch
await p.goto(`${base}/settings`);
await p.getByText('Send me the monthly summary').scrollIntoViewIfNeeded();
await shot(p, '27-settings-emails');

const a = await newPage();
await a.goto(base + '/');
await shot(a, '22-try-the-demo');

await browser.close();
if (errors.length) { console.error(errors.join('\n')); process.exit(1); }
