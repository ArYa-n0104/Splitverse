# Put Splitmint online for free on Render, with no card

This guide puts Splitmint on the internet at an address like `https://splitmint-abcd.onrender.com`, for ₹0 a month and without a credit or debit card. It takes about 30 minutes, most of it waiting for the first build.

You use two free services:

| Service | What it does | Free allowance |
|---|---|---|
| [Render](https://render.com) | Runs the Splitmint server | 512 MB memory, a tenth of a CPU, 750 hours a month |
| [Neon](https://neon.com) | Keeps the data (accounts, tables, expenses, receipts) | 1 GB of storage, 100 compute hours a month |

Render's own free database is deleted 30 days after you create it, so Splitmint keeps its data in Neon, which has no such deadline.

You need a GitHub account with the Splitwise repository in it. Nothing else is installed on your computer.

## What to expect from free hosting

- **The first visit after a quiet spell is slow.** Render puts a free site to sleep after 15 minutes without visitors. The next visit wakes it, which takes about a minute. The section *Faster page with Vercel* makes the page itself open at once and shows a note while the server wakes, and *Keeping it awake* covers how to avoid the wait altogether and what that risks.
- **The database also sleeps** after 5 quiet minutes and wakes in under a second, so you won't notice it. Splitmint is built to leave it asleep when nobody is using the site, which keeps you well inside Neon's 100 hours.
- **Receipts are stored in the database**, shrunk to 1600 pixels on the long side. Splitmint stops taking new receipt photos at 300 MB, so the rest of your data always has room. Expenses keep working without a receipt.
- **Email is off at first.** Sign-up links are written to Render's log, where you can copy them. Adding a free Brevo account turns real email on (step 4).

## Step 1: Make the database on Neon

1. Go to [neon.com](https://neon.com) and choose **Sign up**. Signing up with GitHub is the quickest. Neon's free plan doesn't ask for a card.
2. Create a project. Name it `splitmint`, and pick the region **AWS Asia Pacific (Singapore)**, which is closest to Render's Singapore servers. Any recent Postgres version works.
3. Open **Connect** (or **Connection details**) on the project dashboard. Turn **Connection pooling** off, so the address doesn't contain `-pooler`. Splitmint works either way, but the direct address is simpler.
4. Copy the connection string. It looks like this:

   ```
   postgresql://neondb_owner:npg_XXXXXXXX@ep-something-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require
   ```

   Keep it private. It contains the database password.

5. Optional, to make the free hours go furthest: in the project's **Compute** settings, set the compute size to the smallest one (0.25).

## Step 2: Create the site on Render

1. Go to [render.com](https://render.com) and choose **Get Started**, then sign up with GitHub. A free web service doesn't need a card.
2. When Render asks for access to your repositories, allow access to **aayushi-29/Splitwise**.
3. In the Render dashboard choose **New**, then **Blueprint**. Pick the Splitwise repository. Render reads the `render.yaml` file in it and shows one web service named `splitmint`, on the **Free** plan, in **Singapore**.
4. Render asks for a value for **DATABASE_URL**. Paste the Neon connection string from step 1.
5. Choose **Apply** (or **Deploy Blueprint**). Render now builds the app. The first build takes about 10 to 15 minutes. You can watch it in the service's **Events** and **Logs** tabs.
6. When the log shows `Started SplitmintApplication`, open the address at the top of the service page, like `https://splitmint-abcd.onrender.com`. You should see the Splitmint sign-in page.

Render made a random encryption key (`APP_ENCRYPTION_KEY`) for you during setup. Don't change or delete it later, or people who turned on two-step sign-in will have to set it up again.

## Step 3: Make your account

1. On your new site, choose **Sign up** and fill in your name, email and a password.
2. In Render, open the service's **Logs** tab and search for `verify-email`. You'll see the email Splitmint would have sent, with a link like `https://splitmint-abcd.onrender.com/verify-email?token=...`.
3. Open that link in your browser. Your account is confirmed and you can sign in.

Until email is on, do the same for each friend who signs up, and send them their link yourself. The links are only in your Render log, which only you can see.

## Step 4 (optional): Turn on email with Brevo

Brevo's free plan sends up to 300 emails a day without a card. With it, sign-up links, password resets and reminders reach people directly.

1. Sign up at [brevo.com](https://www.brevo.com).
2. Add and confirm a **sender**: the email address Splitmint's emails will come from, such as your own Gmail address. Brevo sends a confirmation link to it.
3. Open **SMTP & API**, then the **SMTP** tab. Note the **Login** (an address ending in `@smtp-brevo.com`) and create an **SMTP key**.
4. In Render, open your service, then **Environment**, and set:

   | Key | Value |
   |---|---|
   | `MAIL_ENABLED` | `true` |
   | `MAIL_USER` | the Brevo SMTP login |
   | `MAIL_PASSWORD` | the Brevo SMTP key |
   | `MAIL_FROM` | `Splitmint <the sender address you confirmed>` |

   `MAIL_HOST` and `MAIL_PORT` are already filled in. The port is 2525 because Render's free plan blocks the usual mail ports.

5. Choose **Save, rebuild and deploy**. After it restarts, sign up with a second email address to check that the email arrives. If it doesn't, check Brevo's **Transactional > Logs** page and the Render log.

With email on, everyone also gets a **monthly summary** early each month: their share of last month's spending and who owes whom today. People can turn it off in **Settings**. To stay inside Brevo's 300 emails a day, Splitmint sends at most 250 summaries a day (change it with `SUMMARY_DAILY_CAP`) and sends the rest the next day. The free server sleeps when nobody visits, so the summaries go out the first time it's awake during days 1 to 7 of the month. If nobody opens the site in that week, that month's summary is skipped. Demo accounts never get one.

## Admin pages (optional)

Splitmint has no built-in admin account and no admin password. You make your own account an admin by putting its email on a list on Render.

1. Make your account as in Step 3, and confirm its email.
2. In Render, open your service, then **Environment**. Set `ADMIN_EMAILS` to your email, for example `you@example.com`, and choose **Save Changes**. Render restarts the site. For more than one admin, separate the emails with commas.
3. On Splitmint, reload the page. An **Admin** link appears next to Settings.

Two-step sign-in is optional for admins. It's still a good idea, because an admin can lock accounts and read the security log, and the admin page shows a small note suggesting it until you hide the note. To make it compulsory for every admin, also set `ADMIN_REQUIRE_2FA` to `true`. Admins then need two-step sign-in on, and need to have signed in with their code.

On the admin pages you can:
- see how many accounts, sign-ups, active people, tables and expenses there are, with no amounts
- look up an account by its exact email, then lock it (this signs the person out everywhere), unlock it, or send a fresh confirmation email
- read the security log of sign-ins and changes, filtered by event or email

Admins can't see anyone's expenses, amounts, balances, receipts or UPI IDs, and being an admin doesn't open any table. Every look-up and action you take is written to the security log under your email. To remove an admin, take their email off `ADMIN_EMAILS` and save.

## The demo, trip mode and join links

These work without any extra setup, and each has a switch in **Environment** if you want it off.

- **Try it without signing up.** The home page and sign-in page have a button that opens a private demo with made-up people and money. Each visitor gets their own copy, nothing is emailed, and it's deleted within a day. At most 200 demos are made a day (`DEMO_DAILY_LIMIT`). To turn the demo off, set `DEMO_ENABLED` to `false`; the button disappears.
- **Trip mode.** In a table's **Settings**, trip mode lets people add an expense in another currency. Splitmint fetches that day's European Central Bank rate from Frankfurter (free, no key, no card), turns the amount into the table's currency, and keeps the original amount and rate on the expense. If Frankfurter can't be reached, people type the rate from their bill or card statement. `FX_ENABLED=false` stops the fetching; typing the rate still works.
- **Join links.** A table's owner can make a link from the **People** tab, with a QR code and a WhatsApp button. Links last 7 days and can be turned off. The link uses `APP_BASE_URL`, so with the Vercel page set `APP_BASE_URL` to the Vercel address (see below), or the link opens the Render address.

## Faster page with Vercel (optional)

Render serves both the page and the server unless you add this. With Vercel, the page (the screens, scripts and pictures) comes from Vercel, which opens fast from anywhere and never sleeps, and the server stays on Render. Your data and accounts don't move.

How it behaves:

- The page opens at once, even while the Render server is asleep.
- The moment it opens, the page sends a small wake-up request to Render, so the server is starting while you look at the page.
- If the server takes a while, a small note at the top says "Waking up the server… this can take up to a minute after a quiet spell". It goes away as soon as the server answers.
- Vercel passes every `/api` request on to Render, so the browser only ever talks to the Vercel address. Sign-in cookies and the security checks work the same as before.
- Vercel waits up to 2 minutes for a sleeping server to answer, which is longer than Render's usual one-minute wake-up.
- Live updates (when a friend adds an expense, your screen changes) pass through Vercel too. If a network cuts that connection, the page refreshes every 30 seconds instead, so nothing goes stale.

The wake-up request only happens when someone opens the page, so it doesn't keep the server running on purpose. *Keeping it awake* below is separate and still optional.

Vercel's free **Hobby** plan needs no card. If a monthly limit is ever reached, Vercel pauses the site instead of charging. Proxied traffic counts toward Hobby's 10 GB of "Fast Origin Transfer", which is far more than a group of friends will use.

**Before you start:** finish steps 1 to 3, so the site already works at its Render address.

1. Go to [vercel.com](https://vercel.com) and choose **Sign Up**. Pick **Hobby**, and continue with GitHub.
2. Choose **Add New**, then **Project**, and import the **Splitwise** repository. Leave **Root Directory** as it is; the `vercel.json` file in the repository already tells Vercel how to build the page.
3. Before choosing **Deploy**, open **Environment Variables** and add two:
   - `SPLITMINT_API_URL`: your Render address, like `https://splitmint-abcd.onrender.com`. Start it with `https://` and leave off the `/` at the end.
   - `SPLITMINT_PROXY_SECRET`: open your Render service, then **Environment**, and copy the value of `PROXY_SECRET` (Render made it for you). Paste it here. Without it the site still works, but Render sees every visitor as coming from Vercel, so all visitors share one sign-in attempt limit.
4. Choose **Deploy**. When it finishes, Vercel shows your address, like `https://splitwise-xyz.vercel.app`.
5. Back on Render, open **Environment** and add `APP_BASE_URL` with your Vercel address (again with no `/` at the end), then save. Links in emails (verify, reset password, invites) then open the Vercel page.
6. Open the Vercel address and sign in.

Good to know:

- Your account works at both addresses, but each address keeps its own sign-in, so you sign in once on the Vercel one.
- After you change a variable in Vercel, open **Deployments** and choose **Redeploy** on the latest one, because Vercel reads variables when it deploys.
- If `PROXY_SECRET` isn't in Render's **Environment** list (a service made before this guide was updated), add it yourself with a long random value of at least 24 characters, and put the same value in Vercel.
- To go back to Render only, give out the Render address again. Nothing on Render needs to change, apart from `APP_BASE_URL` if you set it.

## Keeping it awake (optional, read this first)

Without anything extra, your site sleeps after 15 quiet minutes and the next visitor waits about a minute. Visiting the site every 10 minutes stops that. One site running all month uses about 744 of Render's 750 free hours, so keep only one free web service in your Render account if you do this.

**The risk:** Render's free plan is meant for trying things out, and Render staff have said in their community forum that keeping a free service awake on purpose goes against the spirit of the free plan. Render's [acceptable use policy](https://render.com/acceptable-use) lets it act against attempts to get around usage limits, and its terms let it suspend a service. Nothing in Render's free plan page forbids regular visits, and many people do this, but Render could suspend your site for it. Your data is in Neon, so it would survive, but the site would be offline until you moved it. The choice is yours. Leaving it off is the safe option, and the site still works with a slow first visit.

**To turn it on with GitHub (already set up in the repository):**

1. On GitHub, open the Splitwise repository, then **Settings**, **Secrets and variables**, **Actions**, and the **Variables** tab.
2. Choose **New repository variable**. Name: `SPLITMINT_URL`. Value: your Render address, like `https://splitmint-abcd.onrender.com`.
3. Open the **Actions** tab, choose **keep-alive**, then **Run workflow** once to check it. It should finish with a green tick.

From then on GitHub visits the site every 10 minutes. Two things to know about GitHub's timer:

- GitHub sometimes runs scheduled jobs late when it is busy, so the site may still fall asleep now and then.
- GitHub switches off scheduled jobs in a repository that has had no commits for 60 days, and emails you. Choose **Enable workflow** on the keep-alive page, or push any change, to turn it back on.

To turn it off, delete the `SPLITMINT_URL` variable.

**A backup timer (optional):** a free website monitor can visit too, so a late GitHub run doesn't matter. Two that have free plans without a card are [UptimeRobot](https://uptimerobot.com) (checks every 5 minutes) and [cron-job.org](https://cron-job.org). Create an HTTP check for `https://your-address.onrender.com/actuator/health/liveness`. This address answers without touching the database, so the database still sleeps between real visits. Check each service's own terms before you rely on it.

## Updating the site

Each push to the `main` branch on GitHub is deployed by itself once GitHub's checks pass (the `autoDeployTrigger: checksPass` line in `render.yaml`). Your data stays in Neon through every update. If you added Vercel, it also builds the page again on each push to `main`.

## Keeping a copy of your data

Open each table in Splitmint and use **Export CSV** now and then.

## If something goes wrong

| What you see | What to do |
|---|---|
| The build fails | Open **Events**, then the failed deploy, and read the last lines of the build log. Choose **Manual Deploy > Deploy latest commit** to try again. |
| `DATABASE_URL must start with postgresql://` in the log | Paste the whole Neon connection string into `DATABASE_URL` in **Environment**, including `postgresql://` at the start. |
| `password authentication failed` or `Connection refused` in the log | Copy the connection string from Neon again. If you reset the database password in Neon, the old string stops working. |
| The first visit is slow or shows a Render loading page | That's the free plan waking the site. Wait about a minute. With the Vercel page, the page opens at once and a note shows while the server wakes. |
| `Out of memory` or `exited with status 137` | Open a GitHub issue with the log lines; the memory settings are the `JAVA_OPTS` line in `render.yaml`. |
| "Receipt space on this server is full" | The 300 MB receipt space is used up. Raise `RECEIPTS_MAX_TOTAL_MB` in **Environment** if Neon's usage page shows room (the free plan has 1 GB), or delete old expenses' receipts. |
| The Vercel page opens, but every action says it could not reach Splitmint | Check `SPLITMINT_API_URL` in Vercel: it must start with `https://` and have no `/` at the end. Then choose **Redeploy**. |
| The Vercel page shows "Waking up the server…" for more than 2 minutes | Open the Render address directly to see whether the server is up, and check Render's **Logs** tab. |
| Email links open the Render address instead of the Vercel one | Set `APP_BASE_URL` on Render to the Vercel address. |
| No **Admin** link | Check that `ADMIN_EMAILS` has exactly the email you sign in with, and that the account's email is confirmed. If you set `ADMIN_REQUIRE_2FA` to `true`, also turn on two-step sign-in in **Settings**, then sign out and in again with your code. |
| The "Try it without signing up" button is missing | Check that `DEMO_ENABLED` isn't `false`. If the page says too many people tried the demo today, it opens again the next day, or raise `DEMO_DAILY_LIMIT`. |
| Trip mode always asks for the rate | Frankfurter couldn't be reached, or `FX_ENABLED` is `false`. Weekend and holiday dates use the last working day's rate. Typing the rate works either way. |
| No monthly summary arrived | It needs email on (Step 4), the person's switch on in **Settings**, the server awake on some day from the 1st to the 7th, and something to report from last month. |
| Neon says the compute-hour limit was reached | The database pauses until next month. Check that no other app uses the same Neon project, and that nothing else (like a monitor) visits pages other than `/actuator/health/liveness`. |

## What's switched on in the light setup

`render.yaml` turns on the `lite` profile (`SPRING_PROFILES_ACTIVE=lite`). Compared with the full setup in [DEPLOY.md](DEPLOY.md):

- The server's memory is capped to fit 512 MB; in testing it peaked at about 215 to 340 MB, including a receipt scan.
- No Redis. Rate limits and live updates run inside the one server, which is all a single free server needs.
- Receipts live in Postgres instead of a separate file store.
- The database connection pool keeps no idle connections, and expired sign-ins are cleared once a day, so the database can sleep.
- Repeating expenses are added once a day (00:05 UTC) and each time the server starts.
- Receipt scanning stays on, with a longer time limit for the slow free CPU. Set `OCR_ENABLED=false` to switch it off.
- Old demos are cleared once a day and at start-up, and the monthly summary is tried every 6 hours during the first week of the month, so neither keeps the database awake.

Every setting can be changed in Render's **Environment** tab using the names in the README's configuration table.
