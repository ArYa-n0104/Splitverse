// Records the 90-second tour shown in the app (frontend/src/assets/tour/). It drives the real app with made-up data,
// shows a caption for each step and a pointer for each click, and writes the raw video plus captions.json
// (when each caption started). scripts/make-tour.sh turns them into the small MP4, WebM, captions file and poster.
// Usage (inside the Playwright image, app running, data from scripts/seed_demo.py):
//   node record-tour.mjs http://localhost:8080 /tmp/demo.json /out
import { chromium } from 'playwright';
import fs from 'node:fs';

const [base, demoFile, out] = process.argv.slice(2);
const demo = JSON.parse(fs.readFileSync(demoFile, 'utf8'));
fs.mkdirSync(out, { recursive: true });
const browser = await chromium.launch();
const size = { width: 1280, height: 720 };
const ctx = await browser.newContext({ viewport: size, deviceScaleFactor: 1, recordVideo: { dir: out, size } });

// A caption bar and a pointer, drawn on top of the app. Built with the DOM, so the app's CSP is untouched.
await ctx.addInitScript(() => {
  const ready = () => {
    if (document.getElementById('tour-cap')) return;
    const cap = document.createElement('div');
    cap.id = 'tour-cap';
    Object.assign(cap.style, { position: 'fixed', left: '50%', bottom: '22px', transform: 'translateX(-50%)', zIndex: '99999',
      background: 'rgba(28,26,22,.94)', color: '#f4ede1', font: '600 21px/1.35 system-ui, sans-serif', padding: '12px 22px',
      borderRadius: '12px', maxWidth: '1000px', textAlign: 'center', boxShadow: '0 8px 30px rgba(0,0,0,.25)', pointerEvents: 'none',
      transition: 'opacity .25s', opacity: '0' });
    const dot = document.createElement('div');
    dot.id = 'tour-dot';
    Object.assign(dot.style, { position: 'fixed', left: '640px', top: '360px', width: '22px', height: '22px', margin: '-11px 0 0 -11px',
      borderRadius: '50%', border: '3px solid #1c1a16', background: 'rgba(214,167,122,.75)', zIndex: '100000', pointerEvents: 'none',
      transition: 'left .55s ease, top .55s ease, transform .15s' });
    document.body.append(cap, dot);
    const last = sessionStorage.getItem('tour-cap');
    if (last) { cap.textContent = last; cap.style.opacity = '1'; }
    const pos = sessionStorage.getItem('tour-dot');
    if (pos) { const [x, y] = JSON.parse(pos); dot.style.transition = 'none'; dot.style.left = x + 'px'; dot.style.top = y + 'px';
      requestAnimationFrame(() => { dot.style.transition = 'left .55s ease, top .55s ease, transform .15s'; }); }
  };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', ready); else ready();
  window.__tourCap = (text) => { ready(); const c = document.getElementById('tour-cap'); c.textContent = text; c.style.opacity = text ? '1' : '0';
    sessionStorage.setItem('tour-cap', text); };
  window.__tourDot = (x, y, press) => { ready(); const d = document.getElementById('tour-dot'); d.style.left = x + 'px'; d.style.top = y + 'px';
    d.style.transform = press ? 'scale(.7)' : 'scale(1)'; sessionStorage.setItem('tour-dot', JSON.stringify([x, y])); };
});

const p = await ctx.newPage();
const errors = [];
p.on('console', (m) => m.type() === 'error' && !m.text().includes('status of 401') && errors.push(m.text()));
p.on('pageerror', (e) => errors.push(String(e)));
const t0 = Date.now();
const captions = [];
async function caption(text, hold = 0) {
  captions.push({ at: (Date.now() - t0) / 1000, text });
  await p.evaluate((x) => window.__tourCap(x), text);
  if (hold) await p.waitForTimeout(hold);
}
// edge: rest the pointer just past the right end, so it doesn't cover the words being shown.
async function point(loc, edge = false) {
  await loc.scrollIntoViewIfNeeded();
  const b = await loc.boundingBox();
  await p.evaluate(([x, y]) => window.__tourDot(x, y, false), [edge ? b.x + b.width + 18 : b.x + b.width / 2, b.y + b.height / 2]);
  await p.waitForTimeout(650);
}
async function click(loc) {
  await point(loc);
  const b = await loc.boundingBox();
  await p.evaluate(([x, y]) => window.__tourDot(x, y, true), [b.x + b.width / 2, b.y + b.height / 2]);
  await p.waitForTimeout(150);
  await loc.click();
  await p.evaluate(([x, y]) => window.__tourDot(x, y, false), [b.x + b.width / 2, b.y + b.height / 2]).catch(() => {});
  await p.waitForTimeout(350);
}
async function type(loc, text) {
  await click(loc);
  await loc.fill('');
  await loc.pressSequentially(text, { delay: 55 });
  await p.waitForTimeout(250);
}

// Sign in off camera first, so the tour starts on the home page.
await p.goto(base + '/');
await caption('Splitmint splits shared costs for flats, trips and friends', 3800);
await click(p.getByRole('link', { name: 'Sign in' }).first());
await caption('Sign in, or press "Try it without signing up" to look around first');
await p.getByLabel('Email').fill(demo.email);
await p.getByLabel('Password').fill(demo.password);
await point(p.getByRole('button', { name: 'Try it without signing up' }), true);
await p.waitForTimeout(1600);
await click(p.getByRole('button', { name: 'Sign in', exact: true }));
await p.getByText('People who owe you').waitFor();
await caption('Your overview: who owes you, and whom you owe', 3200);

// 1. A table
await caption('Step 1: make a table and add your friends by email');
await click(p.getByRole('link', { name: 'Tables' }).first());
await click(p.getByRole('button', { name: 'New table' }));
const nt = p.getByRole('dialog', { name: 'New table' });
await type(nt.getByLabel('Name').first(), 'Thailand trip');
await nt.getByLabel('Kind').selectOption('TRIP');
await type(nt.getByLabel('Email').first(), demo.kabirEmail);
await click(nt.getByRole('button', { name: '+ Another person' }));
await type(nt.getByLabel('Email').nth(1), demo.taraEmail);
await click(nt.getByRole('button', { name: 'Create' }));
await p.getByRole('heading', { name: 'Thailand trip' }).waitFor();
await p.waitForTimeout(900);

// 2. A bill
await caption('Step 2: add a bill and say who paid');
await click(p.getByRole('button', { name: '+ Add expense' }));
let f = p.getByRole('dialog', { name: 'Add an expense' });
await type(f.getByLabel('What was it for?'), 'Flights to Bangkok');
await type(f.getByLabel('Amount', { exact: true }).first(), '27000');
await f.getByLabel('Who paid').scrollIntoViewIfNeeded();
await point(f.getByLabel('Who paid'));
await f.getByLabel('Who paid').selectOption({ label: 'Kabir Shah' });
await p.waitForTimeout(1200);
await click(f.getByRole('button', { name: 'Save' }));
await f.waitFor({ state: 'hidden' });
await p.waitForTimeout(900);

// 3. A split
await caption('Step 3: split it evenly, by percent, by shares or item by item');
await click(p.getByRole('button', { name: '+ Add expense' }));
f = p.getByRole('dialog', { name: 'Add an expense' });
await type(f.getByLabel('What was it for?'), 'Beach shack dinner');
await type(f.getByLabel('Amount', { exact: true }).first(), '3600');
await click(f.getByRole('button', { name: 'Shares', exact: true }));
await type(f.getByLabel(/^Value for Meera/), '2');
await type(f.getByLabel(/^Value for Kabir/), '1');
await type(f.getByLabel(/^Value for Tara/), '1');
await p.waitForTimeout(1300);
await click(f.getByRole('button', { name: 'Save' }));
await f.waitFor({ state: 'hidden' });
await p.waitForTimeout(800);

await click(p.getByRole('tab', { name: 'Balances' }));
await caption('Splitmint works out who pays whom, in as few payments as it can', 3200);

// 4. Why?
await caption('Step 4: "Why?" lists every expense behind a balance');
await click(p.getByRole('button', { name: /^Why\?/ }).first());
await p.locator('table.why').waitFor();
await p.waitForTimeout(3000);
await p.keyboard.press('Escape');
await p.waitForTimeout(400);

// 5. UPI
await caption('Step 5: settle up by UPI, with the amount already filled in');
await click(p.getByRole('button', { name: 'Pay', exact: true }).first());
const s = p.getByRole('dialog', { name: 'Settle up' });
await click(s.getByRole('button', { name: 'Pay with UPI' }));
await s.getByAltText(/UPI QR code to pay/).waitFor();
await s.getByTestId('upi-pay').scrollIntoViewIfNeeded();
await p.waitForTimeout(3600);
await p.keyboard.press('Escape');
await p.waitForTimeout(400);

// 6. Trip mode
await caption('Step 6: trip mode turns baht into rupees at the day\'s rate');
await click(p.getByRole('tab', { name: 'Settings' }));
await click(p.getByLabel(/^Trip mode/));
await click(p.getByRole('button', { name: 'Save changes' }));
await click(p.getByRole('button', { name: '+ Add expense' }));
f = p.getByRole('dialog', { name: 'Add an expense' });
await type(f.getByLabel('What was it for?'), 'Night market');
await point(f.getByLabel('Currency'));
await f.getByLabel('Currency').selectOption('THB');
await type(f.getByLabel('Amount', { exact: true }).first(), '850');
await f.getByTestId('fx-box').scrollIntoViewIfNeeded();
await f.getByTestId('fx-box').getByText('European Central Bank').waitFor();
await point(f.getByTestId('fx-box'));
await p.waitForTimeout(3000);
await click(f.getByRole('button', { name: 'Save' }));
await f.waitFor({ state: 'hidden' });
await click(p.getByRole('tab', { name: 'Expenses' }));
await click(p.getByText('Night market').first());
await p.getByText(/Paid as/).waitFor();
await point(p.getByText(/Paid as/), true);
await p.waitForTimeout(2400);

// 7. Join link
await caption('Step 7: share a join link as a QR code or on WhatsApp');
await p.goBack();
await click(p.getByRole('tab', { name: 'People' }));
await click(p.getByRole('button', { name: 'Make a join link' }));
await p.getByRole('img', { name: /QR code for the join link/ }).waitFor();
await p.getByRole('img', { name: /QR code for the join link/ }).evaluate((el) => el.scrollIntoView({ block: 'center' }));
await point(p.getByRole('link', { name: 'Share on WhatsApp' }), true);
await p.waitForTimeout(3000);

await caption('Try it without signing up, or make a free account', 3200);
await caption('');
await p.waitForTimeout(300);

const video = p.video();
await ctx.close();
fs.renameSync(await video.path(), `${out}/raw.webm`);
captions.push({ at: (Date.now() - t0) / 1000, text: '' });
fs.writeFileSync(`${out}/captions.json`, JSON.stringify(captions, null, 1));
await browser.close();
if (errors.length) { console.error(errors.join('\n')); process.exit(1); }
console.log('seconds', ((Date.now() - t0) / 1000).toFixed(1));
