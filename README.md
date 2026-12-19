# Splitmint

**Split costs with the people you share life with, and keep the maths honest.**

**No daily limits, no waiting timers, no ads, no paid tier.** Add as many expenses as you like, scan as many bills as you like, and every feature on this page is in the free app. It runs on one small server you control. [DEPLOY-RENDER.md](DEPLOY-RENDER.md) puts it online on Render's and Neon's free plans with no card, and [DEPLOY.md](DEPLOY.md) on Oracle Cloud's Always Free tier.

Splitmint is a web app for shared expenses: flatmates, trips, couples and friends. You add what you paid, choose how to split it, and Splitmint keeps running balances and works out the fewest payments to settle up.

The name joins *split* with *mint* (fresh, and a nod to money being minted): a word that says "splitting costs" without borrowing anyone's name. It is a portfolio project built from scratch. The name, logo, colours, layout, wording and illustrations are original to this project. It is **not affiliated with, endorsed by or based on the assets of Splitwise** or any other expense-sharing product, and it uses none of their code, design, screenshots or text. The feature set (splitting expenses among a group) is a common idea shared by many apps. The name Splitwise appears in this project only to say which export file the import feature reads.

![A 35-second tour: trying the demo, adding a bill split by shares, and settling up by UPI](docs/demo.gif)

*A 35-second tour, recorded from the app with its made-up demo data: "Try it without signing up", adding a bill split by shares, and settling up with a UPI QR code.*

**[Watch the 90-second video tour](frontend/src/assets/tour/splitmint-tour.mp4)** (MP4, 1.4 MB, with a spoken guide and captions): making a table, adding and splitting a bill, "Why do I owe this?", settling up by UPI, trip mode and a join link. The same video opens from **Watch how it works** on the home page and **Watch the 90-second tour** in the demo. It's recorded from the app with `scripts/record-tour.mjs`, made small with `scripts/make-tour.py`, and voiced offline with the open-weight Kokoro model by `scripts/make-voiceover.py`. The narration is in [`docs/tour-script.md`](docs/tour-script.md), with steps for recording your own voice instead.

![Home page](docs/screenshots/00-home.png)

![Overview](docs/screenshots/03-overview.png)

| | |
|---|---|
| ![Table expenses](docs/screenshots/04-table-expenses.png) | ![Balances, simplified](docs/screenshots/05-table-balances-simplified.png) |
| ![Add expense, percent split](docs/screenshots/06-add-expense-percent.png) | ![Two-step sign-in](docs/screenshots/10-settings-2fa.png) |
| ![Scan a bill](docs/screenshots/12-scan-a-bill.png) | ![Pay with UPI](docs/screenshots/14-pay-with-upi.png) |

![Insights](docs/screenshots/13-insights.png)

| | |
|---|---|
| ![Split by item, tax shared fairly](docs/screenshots/15-split-by-item.png) | ![Why do I owe this?](docs/screenshots/17-why-do-i-owe-this.png) |
| ![Edit waiting for approval, with history](docs/screenshots/19-edit-waiting-for-approval.png) | ![Import from Splitwise](docs/screenshots/18-import-from-splitwise.png) |
| ![Dark mode](docs/screenshots/20-dark-mode.png) | ![Hindi](docs/screenshots/21-hindi.png) |

| | |
|---|---|
| ![Trip mode: paying in baht, saved in rupees](docs/screenshots/25-trip-mode-rate.png) | ![A join link with a QR code and WhatsApp sharing](docs/screenshots/27-join-link.png) |

More in [`docs/screenshots`](docs/screenshots) (admin page, full home page, home page on a phone, sign-up, expense detail with comments, settle up, activity, table budget, mobile).

---

## What it does

- **Tables and people.** A *table* is a group (Home, Trip, Couple, Work, Other). You can also split one-to-one with a person outside any table. Invite people by email. Anyone who hasn't signed up yet gets an account the moment they confirm their email.
- **Five ways to split**: evenly, exact amounts, percentages, shares (for example 2:1:1), and "even, plus extras" (an even split with per-person adjustments). There is a live preview as you type, and the server checks every split again.
- **Several payers** on one expense (for example two people put cards down for dinner).
- **Balances** per table, per person and overall, in every currency you used.
- **Simplify debts.** Per table, you can turn on settling the whole table in the fewest transfers.
- **Settle up**: record a payment in cash or by bank transfer. It counts against balances like any other entry.
- **Multiple currencies.** Each expense keeps its own currency, and balances are kept per currency. Splitmint only converts when a table's trip mode is on, and then at a real day's rate that it shows and saves.
- **Recurring expenses**: weekly, fortnightly, monthly or yearly. A background job creates each new copy, once.
- **Receipts**: upload a JPEG, PNG or PDF and view it later.
- **Scan a bill.** Take or pick a photo of a printed bill, and Splitmint reads the shop name, total (after tax), date and line items, guesses the category, and fills in the form for you to check. The photo is attached as the receipt. Reading runs on the server with the open-source Tesseract engine: no paid OCR service and no outside API.
- **Pay with UPI.** Add your UPI ID in Settings. When someone owes you in rupees, their settle-up screen shows a QR code and an "Open UPI app" button (a `upi://pay` link) with the amount and a note filled in. Splitmint never touches the money and stores no bank details. After paying in their UPI app, the payer taps "I've paid"; the payment counts only once **you confirm it arrived** (or you can say it didn't). Your UPI ID is visible only to people you share a table or a split with.
- **Live updates.** When a tablemate adds, edits or settles something, your balances, lists and unread badge update in a second or so, without a reload (Server-Sent Events).
- **Reminders.** A Remind button next to anyone who owes you sends them a polite, fixed-wording email and an in-app note. One per person per day, so it can't turn into nagging; people can turn reminder emails off.
- **Insights.** Your share of spending by month, by category and by table, for 3, 6 or 12 months, per currency. Each chart can be switched to a plain table, which also helps screen readers.
- **Comments, activity feed and unread badge.** Every change shows up in the activity of the people it affects.
- **Search** across expenses, notes and tables, and **CSV export** per table.
- **Edit, delete and restore.** Deleted expenses can be brought back, and edits are checked against the latest version.

Added in round four:

- **Split by item.** After scanning a bill, tap Split by item and tick who had what. Tax, service and tip are shared in proportion to what each person had, to the paisa. "Evenly, but leave someone out of an item" (the friend who skipped the drinks) is one tap.
- **Type it in plain words.** "600 for dinner with Riya and Arjun, I paid" fills in the form. The parser runs in your browser: no AI service, nothing sent anywhere until you press Save. It leaves blank anything it isn't sure of.
- **Why do I owe this?** Next to every balance, a Why button lists each expense and payment between you and that person, oldest first, with a running total, and explains when a table's simplified debts make the overview figure differ.
- **Full edit history.** Every add, edit, delete, restore and import is kept with who did it and exactly what changed ("Amount: INR 600.00 → INR 900.00"), and everyone in the expense is told.
- **Approval for edits (optional, per table).** Turn it on in a table's Settings and changes to existing expenses wait until someone else in that expense, or the table's owner, approves them.
- **Table budgets.** Set a spending limit for a table, say ₹40,000 for a trip. Everyone sees a bar, a warning at 80% and another if spending goes over. Settle-up payments don't count as spending.
- **Import from Splitwise.** Upload the CSV that Splitwise's "Export as spreadsheet" gives you. Splitmint shows a preview, checks the file's totals line against the rows, asks you to match each name to a person at the table, and only then imports. The same file can't be imported twice.
- **Install it like an app, and add expenses offline.** It's a Progressive Web App. Without a connection you can still open it, see your last balances and add expenses; they wait on the device and are sent when you're back online, each with its own idempotency key so a retry can never create a duplicate.
- **Beige by default, a charcoal dark mode, and Hindi.** The app opens in beige; choose dark or follow the device, and English or हिन्दी, in Settings. Messages from the server stay in English for now.
- **Admin pages, without a peek at anyone's money.** An account becomes an admin only when its email is in `ADMIN_EMAILS` on the server. Two-step sign-in is suggested on the page and can be made compulsory with `ADMIN_REQUIRE_2FA=true`. Admins see counts (accounts, sign-ups, active people, tables, expenses), look up an account by exact email to lock, unlock or resend its confirmation, and read the security log. They can't see expenses, amounts, balances, receipts or UPI IDs, and every admin action is itself logged.
- **Accessible.** Keyboard-only use (skip link, focus kept inside dialogs and returned after), screen reader labels, at least 4.5:1 contrast in both themes, reduced motion respected, and automated axe-core checks in the browser tests.

Added in round seven:

- **Try it without signing up.** A button on the home page and the sign-in page opens a private demo: four made-up people, a flat, a Goa trip and a Bangkok trip, already full of expenses, payments and a budget. Every visitor gets their own copy, so nobody sees anyone else's changes. A banner on every page says it's a demo. Nothing in it is real or emailed, and it is deleted within a day (an hourly job removes demos older than 24 hours). In a demo you can't set a UPI ID, a password or two-step sign-in, add real people, make join links, upload files or open the admin pages, and you can add at most 300 expenses and payments. The server makes at most `DEMO_DAILY_LIMIT` demos a day (200 by default), and `DEMO_ENABLED=false` hides the button and turns it off.
- **Trip mode.** Turn it on in a table's Settings. You can then add an expense in the currency you really paid in, say THB 850 at a night market. Splitmint fetches that day's rate, turns the amount into the table's currency, and saves both: the rupee amount that counts toward balances, and the original amount with the rate and date used, shown on the expense. Everyone still settles in rupees. The rates are the European Central Bank's daily reference rates from [Frankfurter](https://frankfurter.dev), which is free and needs no key or card. Each rate is fetched once and kept in the database. If it can't be reached, or for a weekend or holiday (when the bank publishes nothing new), you can type the rate from your bill or card statement instead, and the expense notes that you typed it. The server checks the conversion itself, so a wrong rate or a rounding trick is refused.
- **A monthly email summary.** Early each month, everyone gets a short email: their share of last month's spending, where it went (the top three tables) and who owes whom today. It can be turned off in Settings. It's sent only while email is on, never to demo accounts, and to at most `SUMMARY_DAILY_CAP` people a day (250 by default), to stay inside Brevo's free 300 emails a day. A free server that's asleep on the 1st sends it when it next wakes up during the first week of the month.
- **A video tour in the app.** "Watch how it works" on the home page and "Watch the 90-second tour" in the demo open a short captioned video of the main steps. It has a spoken guide and captions, never plays by itself (so sound only starts when you press play), and only downloads once it's opened. The steps are also written out under it.
- **Join by QR code or WhatsApp.** A table's owner can make a join link in the People tab. It comes as a QR code to show across the table, a WhatsApp share button and a copy button. Anyone who opens it is asked to sign in or make an account, then sees the table's name and who invited them before they join. Links stop working after 7 days, the owner can turn one off at any time, a new link replaces the old one, and only a hash of the link is stored. A table can't grow past 100 people this way.

## Security

| Area | What Splitmint does |
|---|---|
| Passwords | Argon2id (Spring Security's encoder). At least 10 characters. Common passwords, and passwords that contain your email or name, are rejected. Hashes are upgraded automatically if the cost settings change. |
| Sign-up | Email confirmation before the account works. The password is held on the confirmation token, not the account, so **someone who signs up first with your email can't plant a password you'd inherit** (pre-account-takeover). Signing up with an email that already has an account sends that person a heads-up instead, and the response looks the same either way, so the form can't be used to check which emails have accounts. |
| Brute force | 5 wrong passwords pause the account for 15 minutes and email the owner. A per-IP rate limit (Bucket4j) applies to all auth endpoints, plus a looser one for the whole API. Error messages are the same for an unknown email, a wrong password and a paused account. |
| Two-step sign-in | Optional TOTP (RFC 6238), set up with a QR code. The secret is encrypted at rest with AES-256-GCM. A code can't be replayed: the last used time-step is stored. 10 single-use recovery codes are stored as hashes. |
| Sessions | Server-side sessions in Postgres (Spring Session JDBC). The cookie is HttpOnly and SameSite=Lax, and Secure with the `__Host-` prefix in production. The session ID is changed at sign-in. You can see your active sessions and sign the others out. Changing or resetting your password signs out every other session. |
| CSRF | Spring Security's SPA mode: a cookie-to-header token on every state-changing request. |
| Authorization | Every query is scoped to the signed-in user's tables and friends. Anything you can't see returns **404**, not 403, so IDs can't be probed. Tested for groups, expenses, receipts, comments, exports and edits. |
| Input | Every field is length- and format-checked on the server. Money is parsed as integers. Search escapes `%` and `_`. All SQL uses bound parameters. |
| UPI ID | Changing or removing it needs your password (so someone at an unlocked laptop can't redirect payments to themselves), is written to the audit log, and emails you. Only people you share a table with, or have split with directly, can get a payment link for you; anyone else gets 404. The app shows the payee's name next to the QR code and tells payers to check that name in their UPI app. |
| Reminders | The text is fixed, so the feature can't be used to send arbitrary messages from Splitmint's address. Only to someone who actually owes you, once per 24 hours per person, 20 a day in total. Recipients can turn the emails off. |
| Live updates | The stream only says "something changed in table X"; the browser then fetches through the normal, permission-checked API. A stream is tied to the session that opened it, so signing a device out also ends its live feed. At most 5 streams per person. |
| Bill scanning | The photo is re-decoded and re-encoded by Java before Tesseract sees it, so the OCR engine never parses the original bytes. Tesseract runs as a separate process with no shell, in a private temp folder, with a 20 second timeout (90 on the `lite` profile), an output cap, at most 2 at a time per server and 15 scans per person per 10 minutes. Nothing from a scan is stored unless you save the expense. |
| Uploads | Max 5 MB. The type is decided by **magic bytes**, not the filename or browser. SVG and HTML are refused. Image size is checked before decoding (no decompression bombs). Files are stored under random names in a private bucket (or folder) that is never public, and served only through the app, after the same permission check as the expense, with `nosniff`, a sandboxing CSP and download disposition for PDFs. |
| CSV export | Cells starting with `=`, `+`, `-`, `@`, tab or CR are neutralised, so a spreadsheet can't run a formula from an expense name. |
| Headers | Strict CSP (`script-src 'self'`, no inline scripts, `frame-ancestors 'none'`), HSTS, `Referrer-Policy: no-referrer`, `Permissions-Policy`, `X-Content-Type-Options`. |
| Audit log | Sign-ins, failures, lockouts, 2FA changes, password changes and session revokes are recorded with time, IP and device, and shown to the user in Settings. |
| Errors | No stack traces or internal messages reach the client. |
| Secrets | Nothing secret is in the repo. `.env` is generated locally by `scripts/make-env.sh` and git-ignored. The app refuses to start without an encryption key outside dev mode. |
| Shared limits | With Redis configured, rate limits are shared by every app server, so running two servers doesn't double an attacker's attempts. If Redis is briefly unreachable the limiter lets requests through and logs it, rather than taking the whole app down; the per-account lockout in Postgres still applies. |
| Container | Multi-stage build, non-root user, JRE-only runtime image, OS security updates applied at build time, health check. |
| UPI confirmation | A UPI payment is stored as pending and doesn't change any balance until the person receiving it confirms. Only the receiver can confirm or say it didn't arrive. No bank account numbers are ever stored, only the UPI ID the receiver chose to share. |
| Edit approval and history | History rows are written in the same transaction as the change, so there is no change without a record. An approval is checked against the expense's version: if the expense changed after the request, nothing is applied. Nobody can approve their own request. |
| Splitwise import | Max 1 MB and 5,000 rows, strict column and date checks, and the file's totals line must match the rows. Every text cell is cleaned of leading `= + - @` and control characters, so a formula in the file is stored as plain text. Nothing is written until every name is matched to a different person at the table. A hash of the file prevents importing it twice. |
| Offline outbox | Waiting expenses and the last-seen balances are kept in the browser's local storage for the signed-in person only, and both are cleared on sign-out (after a warning if anything is unsent). The service worker caches the app's own files, never `/api` responses. |
| Plain-words entry | Parsed in the browser with a small, tested set of rules. Nothing typed is sent anywhere until you save the form. |
| Email when mail is off | With `MAIL_LOG=true` (the default in the Oracle kit if you skip SMTP), emails are written to the server's own log instead of being sent, so you can still confirm accounts. `deploy/mail-log.sh` shows them. |

## Tech stack, and why

| Layer | Choice | Why |
|---|---|---|
| API | **Java 21 + Spring Boot 4** (Spring Security 7, JdbcClient, Flyway, Spring Session JDBC) | The most common back-end stack in Indian campus and enterprise hiring. Spring Security does the heavy, well-reviewed parts (CSRF, sessions, password encoding, headers), so the app code focuses on the domain. |
| Database | **PostgreSQL 16** | Money needs transactions, constraints and row-level locking. |
| Web | **React 19 + TypeScript + Vite**, TanStack Query | Typed client and server, with cache handling for a data-heavy UI. Built into the Spring jar so the app and API share one origin (no CORS, simple cookies). |
| Shared state | **Redis** (Valkey in Compose), via Lettuce and Bucket4j | Rate limits and live-update fan-out shared across app servers. Optional: without it, one server keeps both in memory. |
| Receipts | **S3-compatible object storage** (AWS SDK v2; SeaweedFS in Compose) | Works with AWS S3, Cloudflare R2, MinIO or SeaweedFS. Optional: without it, receipts go to a local folder. |
| Bill reading | **Tesseract 5** (open source, runs on the server) | Free, offline, good on printed bills. A small parser turns its text into a total, date, shop and items. |
| Browser tests | **Playwright** | Drives real Chromium through the flows a person would use. |
| Packaging | Docker Compose: Postgres, Valkey, SeaweedFS, the app, and Mailpit to catch emails | One command to a working stack with real email flows. |

Plain `JdbcClient` SQL instead of JPA was chosen on purpose. The balance queries are aggregate SQL, and it's easier to explain exactly what hits the database in an interview.

## Architecture

```
browser (React SPA) ──same origin──> Spring Boot
                                        ├─ SecurityConfig (CSRF, headers, sessions, Argon2id)
                                        ├─ RateLimitFilter (Bucket4j)
                                        ├─ auth/      sign-up, verify, sign-in, 2FA, reset, sessions
                                        ├─ groups/ people/   tables, members, friends, Access checks
                                        ├─ expenses/  SplitCalculator, Allocation, receipts, CSV, RecurringJob
                                        ├─ balances/  PairwiseLedger, DebtSimplifier
                                        ├─ activity/  feed, comments, unread count
                                        ├─ live/      SSE streams (LiveHub) + EventBus (local or Redis pub/sub)
                                        ├─ upi/ reminders/ insights/ scan/   round-two features
                                        ├─ storage/   BlobStore: local folder or S3
                                        └─ security/  audit log, TOTP, CryptoBox (AES-GCM), RateLimiter (local or Redis)
                                     PostgreSQL (Flyway V1, V2; sessions in spring_session)
                                     Redis (optional)   S3 bucket (optional)   tesseract (local process)
```

The schema is in `backend/src/main/resources/db/migration/`.

**Running more than one server.** Sessions are in Postgres, rate limits in Redis, receipts in S3, and live updates go through Redis pub/sub: a change saved on server A reaches a browser connected to server B. `docker compose --profile two-servers up` starts a second app server on port 8081 to try it.

## Design decisions worth talking about

1. **Money is an integer number of minor units** (paise, cents) in a `BIGINT`, never a float. Each currency knows its own number of decimal places (JPY 0, INR 2, KWD 3). The client parses typed amounts exactly, without `parseFloat`.
2. **Splits always add up exactly.** ₹100 split three ways must be 33.34 + 33.33 + 33.33. `Allocation.byWeights` uses the *largest remainder* method for all weighted splits (even, percent, shares, adjustments). The leftover paisa is given out by a rotation seeded from the expense ID, so the same person doesn't always pay the extra paisa. A 5,000-case random property test checks that the parts always sum to the total and each part is within one unit of its fair share.
3. **Balances come from a pairwise ledger.** Each expense is turned into "A owes B x" pairs from what each person paid and owes. Payments are stored as expenses of kind `PAYMENT`, so settling up needs no special cases.
4. **Debt simplification** is a greedy match of the largest creditor with the largest debtor. It needs at most *n − 1* transfers, and the test suite checks this on thousands of random tables. (Finding the true minimum is NP-hard, so greedy is the standard practical choice.)
5. **Idempotency keys.** Adding an expense or payment sends an `Idempotency-Key` header. A double-tap or retry on a bad connection can't create two entries.
6. **Optimistic locking.** Each expense has a `version`. If two people edit at once, the second save gets a clear "someone changed this" message (HTTP 409) instead of silently overwriting.
7. **Soft delete with restore**, and the activity feed records who did what.
8. **Live updates carry no data.** An event says only which table changed; the browser refetches through the normal API. That keeps one permission check in one place, and a dropped event costs nothing because the next fetch is complete anyway.
9. **Scanning only suggests.** OCR is never trusted to save anything. It fills the form, highlights that it did, and the person saves. The parser prefers "Grand total" over "Sub total", reads both 12/11/2026 and 12-Nov-26, and ignores tax, change and savings lines.
10. **Recurring expenses** are created by an hourly job that claims due rows with `FOR UPDATE SKIP LOCKED`, so running several app instances won't create duplicates.
11. **A look with a point of view.** Beige paper and near-black ink, with black blocks for contrast (the side menu, the balance card, the buttons), green for money coming back and rust for money owed, a bookish serif for headings beside the system sans, one 12px corner everywhere, and flat colours with no gradients or glass. Dark mode is a matching charcoal with beige type. The home page shows a real screenshot of the app, a hand-drawn underline and one small icon set drawn for it, and the copy talks about rent, Goa trips and the chai fund. Fonts are system fonts, because the CSP allows no font hosts.

## Interview talking points

- **"Why integers for money?"** Floats can't represent 0.1 exactly. Rounding drift shows up as a paisa nobody owns. Then the explanation of largest remainder, and why the remainder is rotated.
- **A real bug I found and fixed:** pairs of people were keyed as `(min(a,b), max(a,b))`. Java compares UUIDs as *signed* 64-bit numbers, but Postgres compares them as bytes, so the two sides disagreed about which person was "first" for some IDs. Balances came out with the wrong sign for those pairs. The fix was doing the ordering in SQL with `LEAST/GREATEST`, so there's one source of truth. A good story about testing with random data instead of hand-picked IDs.
- **Pre-account-takeover**, and why the pending password lives on the email token.
- **Why 404 instead of 403** for things you aren't allowed to see.
- **Why the TOTP step is stored:** a code stays valid for about 30–90 seconds, so without that, someone who shoulder-surfs a code could reuse it.
- **Scaling out, already done:** shared rate limits and live updates through Redis, receipts in S3, and a second app server in Compose to prove it. What's next: a read model for balances once tables get large, and exchange-rate snapshots for an optional "show everything in INR" view.
- **Why the UPI ID needs a password to change:** the attack is quiet. Someone with a minute at your unlocked laptop swaps your UPI ID for theirs, and your friends pay them.
- **Why SSE and not WebSockets:** the server only ever pushes, SSE works over plain HTTP with the same cookie and CSRF rules, and browsers reconnect by themselves.

## Run it

### With Docker (recommended)

Needs Docker with Compose v2.

```bash
./scripts/make-env.sh          # creates .env with a random DB password and encryption key
docker compose up --build
```

- App: http://localhost:8080
- Emails (verification, reset, lockout, reminders): http://localhost:8025 (Mailpit)
- Two app servers sharing Redis, S3 and Postgres: `docker compose --profile two-servers up --build` (second one on http://localhost:8081)

Sign up, open the confirmation email in Mailpit, click the link, and sign in.

### Locally, for development

Needs Java 21, Maven 3.9+, Node 22+ and a Postgres 16 database `splitmint` (user `splitmint`, password `splitmint`). For bill scanning, install Tesseract (`sudo apt install tesseract-ocr`, or `brew install tesseract`); without it the Scan button is hidden and everything else works.

```bash
# API, with emails printed to the log instead of sent
cd backend
DEV_MODE=true MAIL_ENABLED=false mvn spring-boot:run

# Web, with hot reload on http://localhost:5173 (proxies /api to :8080)
cd frontend
npm install
npm run dev
```

Optional demo data, with the API running in dev mode and its log written to a file:

```bash
python3 scripts/seed_demo.py http://localhost:8080 /path/to/app.log
```

It prints a sign-in for "Meera" with two tables of sample expenses.

### On Render's free plan, with no card

[`DEPLOY-RENDER.md`](DEPLOY-RENDER.md) is a beginner's guide that needs no credit or debit card: the app runs on Render's free web service from the `render.yaml` blueprint, and the data lives in a free Neon Postgres (Render's own free database is deleted after 30 days). It uses the `lite` profile, built for 512 MB of memory and a tenth of a CPU: receipts are kept in Postgres and shrunk, there's no Redis, and the database is left alone between visits so Neon's free database can sleep. An optional GitHub Actions job (`.github/workflows/keep-alive.yml`) keeps the site from sleeping; the guide explains why Render discourages that before you turn it on.

The same guide can also put the page on Vercel's free Hobby plan while the server stays on Render. `vercel.json` builds the page and passes `/api` on to Render, so the browser still talks to one address and the cookies and CSRF checks are unchanged. The page sends a wake-up request as soon as it opens and shows "Waking up the server…" while a sleeping server starts. If live updates can't stay connected, the page refreshes every 30 seconds instead. A shared secret (`PROXY_SECRET` on Render, `SPLITMINT_PROXY_SECRET` on Vercel) lets the server trust Vercel's note of each visitor's address, so rate limits stay per visitor.

### On a free Oracle Cloud server

[`DEPLOY.md`](DEPLOY.md) is a step-by-step guide for beginners: create an Always Free Ampere (arm64) VM, open ports 80 and 443, run `deploy/setup.sh`, and get HTTPS from Let's Encrypt automatically through Caddy, with a free DuckDNS address. The database, cache and file store are never reachable from the internet, and a daily backup of the database and receipts is kept on the server.

### Configuration

All set by environment variable (see `.env.example` and `backend/src/main/resources/application.yml`):

| Variable | Meaning |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Postgres connection |
| `DATABASE_URL` | A `postgresql://user:password@host/db` connection string, as Neon and Render give it. Used when `DB_URL` is empty. |
| `SPRING_PROFILES_ACTIVE` | `lite` for one small free server (see `application-lite.yml`) |
| `APP_ENCRYPTION_KEY` | 32 random bytes, base64. Encrypts 2FA secrets. Required unless `DEV_MODE=true`. |
| `APP_BASE_URL` | Used in email links |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USER`, `MAIL_PASSWORD`, `MAIL_FROM` | SMTP |
| `SECURE_COOKIES` | `true` behind HTTPS (adds `Secure` and the `__Host-` prefix) |
| `FORWARD_HEADERS` | `native` behind a reverse proxy, so the real client IP is used for rate limits and the audit log |
| `ADMIN_EMAILS` | Comma-separated emails of confirmed accounts that may open `/admin`. Empty means no admins; there are no built-in admin accounts. |
| `ADMIN_REQUIRE_2FA` | `false` by default. `true` makes admins turn on two-step sign-in and sign in with a code before the admin pages open. |
| `DEMO_ENABLED`, `DEMO_DAILY_LIMIT` | "Try it without signing up": `true` by default (`false` hides the button and turns it off), and at most 200 new demos a day |
| `FX_ENABLED`, `FX_URL` | Trip mode's exchange rates. `true` and `https://api.frankfurter.dev/v1` by default. With `false`, people type the rate themselves. |
| `SUMMARY_DAILY_CAP`, `SUMMARY_TIME_ZONE` | The monthly email: at most 250 a day by default, and the month is counted in `Asia/Kolkata` time |
| `PROXY_SECRET` | Only with the page on Vercel: at least 24 random characters, the same as `SPLITMINT_PROXY_SECRET` in Vercel. Requests carrying it may name the visitor's address in `X-Vercel-Forwarded-For`. Empty turns this off. |
| `UPLOAD_DIR` | Where receipts are stored when no S3 bucket is set |
| `RECEIPT_STORAGE` | `auto` (S3 if `S3_BUCKET` is set, else `UPLOAD_DIR`), `file`, `s3` or `database` (inside Postgres; the `lite` default) |
| `RECEIPTS_MAX_TOTAL_MB`, `RECEIPT_MAX_SIDE` | With database storage: total space for receipts (default 300), and the longest side photos are shrunk to (0 keeps them as they are; `lite` uses 1600) |
| `OCR_ENABLED`, `OCR_TIMEOUT_SECONDS` | Switch bill scanning off, or give slow CPUs longer (default 20 s; `lite` uses 90 s) |
| `RECURRING_CRON`, `SESSION_CLEANUP_CRON` | When repeating expenses are added and expired sign-ins cleared (Spring cron format) |
| `REDIS_URL` | For example `redis://cache:6379`. Shares rate limits and live updates across servers. Leave empty for one server. |
| `S3_BUCKET`, `S3_ENDPOINT`, `S3_REGION`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` | Store receipts in S3 or any S3-compatible service. Leave `S3_BUCKET` empty to use `UPLOAD_DIR`. |
| `S3_PATH_STYLE`, `S3_CREATE_BUCKET`, `S3_ENCRYPT` | `true` for MinIO or SeaweedFS; create the bucket on start; ask S3 to encrypt objects (default `true`) |
| `TESSERACT_PATH` | Path to the `tesseract` program if it isn't on `PATH` |
| `MAIL_SMTP_AUTH`, `MAIL_STARTTLS` | `true` for a real SMTP service such as Brevo |
| `MAIL_LOG` | `true` writes emails to the server log when no SMTP service is set up |

## Tests

```bash
cd backend && mvn test      # needs Postgres; set TEST_DB_URL / TEST_DB_USER / TEST_DB_PASSWORD
                            # (default jdbc:postgresql://localhost:5432/splitmint_test, splitmint/splitmint)
cd frontend && npm test

# Browser tests, against a running stack and its Mailpit. The extra file raises the
# per-IP limits, because the tests sign up many people from one machine.
docker compose -f docker-compose.yml -f e2e/compose.e2e.yml up --build -d
./scripts/e2e.sh http://localhost:8080 http://localhost:8025   # runs in Playwright's own container

# The production stack (Caddy, HTTPS, private network, backups), once it's up:
./scripts/check-prod.sh

# The Render setup: the lite profile in 512 MB and a tenth of a CPU, with its own Postgres
docker build -t splitmint-app:local . && ./scripts/check-lite.sh splitmint-app:local
```

The Redis and S3 tests run when those are available: `REDIS_TEST_URL` (default `redis://localhost:6379`) and `S3_TEST_ENDPOINT`, `S3_TEST_BUCKET`, `S3_TEST_ACCESS_KEY`, `S3_TEST_SECRET_KEY`.

| Suite | Tests | Covers |
|---|---|---|
| `SplitCalculatorTest` | 10 | All five split types, rejections, multiple payers, rounding fairness, 5,000-case property test, 100-person split |
| `LedgerAndSimplifierTest` | 5 | Ledger totals and simplification on 3,000 random tables each, at most n − 1 transfers, unbalanced input rejected |
| `SecurityUnitsTest` | 9 | RFC 6238 TOTP vectors, clock drift, CSV formula neutralising, magic-byte sniffing, AES-GCM tamper detection, password policy, input validation |
| `ApiSecurityTest` (real HTTP + Postgres) | 12 | CSRF and auth required, security headers, outsiders can't see or touch another table, balances and settle-up, idempotency, stale edits refused, lockout with identical messages, pre-account-takeover, single-use links, 2FA replay and recovery codes, session revoke, upload checks, CSV export |
| `EnhancementsApiTest` (real HTTP + Postgres) | 5 | UPI ID needs the password and is hidden from strangers, reminders (once a day, only to someone who owes you), insights totals, a live update arriving over SSE and the stream closing after sign-out, scanning a real rendered bill with Tesseract |
| `ReceiptParserTest` | 8 | Totals, tax lines, Indian and other date formats, shop name, categories, item names |
| `TesseractOcrTest` | 2 | The real Tesseract program reads a rendered bill; missing Tesseract is handled |
| `UpiTest` | 5 | UPI ID validation and the `upi://pay` link encoding |
| `RedisSharingTest` | 2 | Two separate clients share one rate limit and one event bus through real Redis |
| `DatabaseUrlTest` | 3 | Neon and Render connection strings become JDBC settings; the password stays out of the address; `DB_URL` wins |
| `BlobStoreTest` | 3 | Folder store and S3 store (put, get, delete, bad keys refused) |
| `RoundFourApiTest` (real HTTP + Postgres) | 2 | Budget warns once at 80% and once when over, only members can set it; a UPI payment counts only after the receiver confirms |
| `RoundFourBApiTest` (real HTTP + Postgres) | 5 | "Why" lines and running total, full edit history with notifications, approval from someone else in the expense (and stale approvals refused), Splitwise import only after names are matched, bad or tampered files rejected |
| `LiteProfileApiTest` (real HTTP + Postgres) | 2 | The `lite` profile: receipts stored in Postgres and shrunk to 1600 pixels, refused with a clear message past the space cap, and the keep-alive address answers without a session |
| `TrustedProxyFilterTest` | 2 | The visitor's address is used only with the right secret, a valid address and a secret of 24 characters or more |
| `ProxySecretApiTest` (real HTTP + Postgres) | 1 | Behind Vercel each visitor keeps their own rate limit, and a wrong secret can't be used to dodge it |
| `AdminApiTest` (real HTTP + Postgres) | 4 | Only listed, confirmed accounts get in (others get a 404), with a password sign-in by default; an admin can't open anyone's table, expense, receipt, CSV or pay link, and the admin pages return no amounts or UPI IDs; locking signs the person out and unlocking lets them back in, both logged; a resent confirmation keeps the password the person chose and the old link stops working |
| `AdminTwoStepRequiredApiTest` (real HTTP + Postgres) | 1 | With `ADMIN_REQUIRE_2FA=true`, an admin needs two-step sign-in on and a sign-in that used a code |
| `FiveAdditionsApiTest` (real HTTP + Postgres) | 4 | The demo is private to each visitor, blocks UPI, password, 2FA, people, join links and admin, can't be pulled into a real table, sends no email and is fully deleted after a day; trip mode with a stand-in rate service (rates cached, outages and missing currencies reported, conversion checked and stored, balances in rupees); the monthly summary's wording, once a month, and the opt-out; join links only for the owner, sign-in needed, replaced, turned off and expired |
| `money.test.ts` (Vitest) | 5 | Exact money parsing and the client-side split preview |
| `itemsplit.test.ts` (Vitest) | 3 | Tax and tip shared in proportion, never a paisa lost or invented, discounts |
| `quickadd.test.ts` (Vitest) | 5 | The plain-words parser: amounts, currencies, who paid, dates, names it doesn't know |
| `wake.test.ts` (Vitest) | 5 | The "Waking up the server…" note shows only for a slow first request or after a quiet spell, never for a slow scan on an awake server; the wake-up ping never throws |
| `fx.test.ts` (Vitest) | 3 | Trip mode's conversion rounds exactly like the server, split amounts are rescaled without losing a paisa, only valid rates are accepted |
| `i18n.test.ts` (Vitest) | 2 | Every Hindi sentence keeps the English sentence's {placeholders}; language switching and fallback |
| `scripts/smoke.py` | 19 checks | End-to-end run against a live server: sign-up through settle-up and export |
| `e2e/` (Playwright, Chromium) | 22 | Sign-up from the email link and a percent split, UPI QR and link then "I've paid" and the receiver confirming, scanning a bill, live updates, reminders, insights, phone layout, plain-words entry and a budget warning, "Why?", edit approval with history, Splitwise import (and a second import refused), adding an expense offline and it arriving once, keyboard-only use, axe-core accessibility checks of five screens in light, dark and Hindi, and of the home page, sign-in and sign-up, plus an admin finding an account, hiding the two-step note and locking and unlocking the account, with an axe check of the admin page; a visitor trying the demo and leaving it for sign-up; the tour video opening from the home page and the demo, with controls and captions, playing only when asked; a join link with its QR code and WhatsApp link, a signed-out visitor sent to sign in, a friend joining and the link turned off; trip mode turning baht into rupees with the original kept |
| `scripts/check-prod.sh` | 10 checks | The production stack: HTTPS, http→https redirect, security headers, only Caddy reachable from outside, the database unreachable even from Caddy, sign-up confirmed through the mail log, live updates through Caddy, Secure cookies, a backup that `pg_restore` can read |
| `scripts/check-lite.sh` | 7 checks | The Render setup under 512 MB, no swap and a tenth of a CPU: start-up time, keep-alive address, sign-up through the log, a receipt stored in Postgres and shrunk, a bill scanned, peak memory, no idle database connections, and keep-alive visits that never touch the database |

Totals: 85 server tests, 23 web unit tests, 22 browser tests, 10 production checks, 7 lite checks.

CI is described in `.github/workflows/ci.yml` (tests with Postgres, Redis and Tesseract, build, `npm audit`, Docker build). A second job builds the image on a native arm64 runner, the same kind of processor as Oracle's free server, starts the production stack and runs `scripts/check-prod.sh` against it. A third runs `scripts/check-lite.sh` with Render's free-plan limits. All three run on every push to GitHub.

## Dependency and security scan

See [`docs/SECURITY-SCAN.md`](docs/SECURITY-SCAN.md).
