// Records the README's short demo: the "Try it" button, adding and splitting a bill, and settling by UPI.
// It saves numbered frames plus frames.json (how long each one shows); scripts/make-gif.py turns them into docs/demo.gif.
// Usage (inside the Playwright image, with the app running): node record-demo.mjs http://localhost:8080 /out
import { chromium } from 'playwright';
import fs from 'node:fs';

const [base, out] = process.argv.slice(2);
fs.mkdirSync(out, { recursive: true });
const browser = await chromium.launch();
const ctx = await browser.newContext({ viewport: { width: 1100, height: 720 }, deviceScaleFactor: 1 });
const p = await ctx.newPage();
const errors = [];
p.on('console', (m) => m.type() === 'error' && !m.text().includes('status of 401') && errors.push(m.text()));
p.on('pageerror', (e) => errors.push(String(e)));

const frames = [];
let n = 0;
async function frame(ms, caption) {
  await p.waitForTimeout(250);
  const file = `f${String(n++).padStart(3, '0')}.png`;
  await p.screenshot({ path: `${out}/${file}` });
  frames.push({ file, ms, caption });
}
async function typeIn(locator, text, ms = 160) {
  await locator.click();
  for (let i = 1; i <= text.length; i++) {
    await locator.fill(text.slice(0, i));
    if (i % 3 === 0 || i === text.length) await frame(ms);
  }
}

await p.goto(base + '/');
await frame(3500, 'Open Splitmint and press "Try it without signing up"');
await p.getByRole('button', { name: 'Try it without signing up' }).first().hover();
await frame(1200);
await p.getByRole('button', { name: 'Try it without signing up' }).first().click();
await p.getByRole('note', { name: 'Demo' }).waitFor();
await p.getByText('Goa trip').first().waitFor();
await frame(4500, 'A private demo with made-up flatmates, ready in a second');

await p.getByRole('link', { name: 'Goa trip' }).first().click();
await p.getByRole('heading', { name: 'Goa trip' }).waitFor();
await frame(4000, 'The Goa trip table');

await p.getByRole('button', { name: '+ Add expense' }).click();
const form = p.getByRole('dialog', { name: 'Add an expense' });
await form.waitFor();
await frame(1500, 'Add a bill');
await typeIn(form.getByLabel('What was it for?'), 'Parasailing');
await typeIn(form.getByLabel('Amount', { exact: true }).first(), '4800');
await frame(1500, 'Split it evenly, or by percent, shares or item');
await form.getByRole('button', { name: 'Shares', exact: true }).click();
await form.getByLabel(/^Value for Meera/).fill('2');
await form.getByLabel(/^Value for Kabir/).fill('1');
await form.getByLabel(/^Value for Tara/).fill('1');
await form.getByLabel(/^Value for Ishaan/).fill('0');
await frame(3500, 'Shares: Meera went twice, Ishaan sat it out');
await form.getByRole('button', { name: 'Save' }).click();
await form.waitFor({ state: 'hidden' });
await p.getByText('Parasailing').first().waitFor();
await frame(3000, 'Saved. Everyone at the table sees it straight away');

await p.getByRole('tab', { name: 'Balances' }).click();
await p.waitForTimeout(400);
await frame(4000, 'Balances update, with the fewest payments to settle');

await p.getByRole('button', { name: 'Settle up' }).first().click();
const settle = p.getByRole('dialog', { name: 'Settle up' });
await settle.waitFor();
const people = await settle.getByLabel('Who got the money').locator('option').allTextContents();
await settle.getByLabel('Who paid').selectOption({ label: 'You' });
await settle.getByLabel('Who got the money').selectOption({ label: people.find((x) => x.startsWith('Kabir')) });
await settle.getByLabel('Amount', { exact: true }).fill('');
await typeIn(settle.getByLabel('Amount', { exact: true }), '1200');
await frame(1800, 'Settle up with Kabir');
await settle.getByRole('button', { name: 'Pay with UPI' }).click();
await settle.getByAltText(/UPI QR code to pay/).waitFor();
await settle.getByTestId('upi-pay').scrollIntoViewIfNeeded();
await frame(5500, 'Scan the QR or tap the UPI link: the amount is already filled in');

fs.writeFileSync(`${out}/frames.json`, JSON.stringify(frames, null, 1));
await browser.close();
if (errors.length) { console.error(errors.join('\n')); process.exit(1); }
console.log('frames', frames.length, 'seconds', frames.reduce((a, f) => a + f.ms, 0) / 1000);
