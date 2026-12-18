# Putting Splitmint online for free (Oracle Cloud Always Free)

This guide puts Splitmint on the internet at its own `https://` address, on a server that costs nothing.
It is written for someone who has never set up a server. Plan for about an hour the first time.

**What you end up with**

- One small Linux server from Oracle Cloud's *Always Free* tier: an Ampere (arm64) machine with 2 CPUs and 12 GB of memory.
- Splitmint, its Postgres database, a Redis-compatible cache and a store for receipt photos, all on that one server.
- Caddy in front, which gets a free HTTPS certificate from Let's Encrypt and renews it by itself.
- A copy of the database and the receipts written to the server every night, kept for 14 days.
- Only ports 80 and 443 open to the internet. The database, cache and photo store have no public ports at all.

**Things to know before you start**

- Oracle's free allowance is 2 OCPUs and 12 GB of memory in total, in your *home region* (the region you pick when you sign up). Oracle halved it from 4 OCPUs and 24 GB in June 2026, so older guides show bigger numbers. Check the current numbers on Oracle's [Always Free Resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/resourceref.htm) page.
- Oracle says it **may reclaim** an Always Free server that looks idle for 7 days (CPU, network and memory all under 20%). A quiet hobby site can look idle. Keep copies of your backups somewhere else (step 9 shows how) so you can rebuild if that ever happens.
- Oracle blocks outgoing email on port 25. Splitmint uses port 587 for email, which works.
- Oracle asks for a card when you sign up, to check who you are. Stay on the shapes marked *Always Free* and nothing is charged.

The files this guide uses are in the `deploy/` folder:

| File | What it does |
|---|---|
| `deploy/setup.sh` | First-time setup: installs Docker, opens ports 80 and 443 on the server, writes `deploy/.env` with fresh secrets, starts everything |
| `deploy/docker-compose.prod.yml` | The production stack: Caddy, app, database, cache, photo store, backups |
| `deploy/Caddyfile` | HTTPS and forwarding to the app |
| `deploy/backup.sh` | The nightly backup (runs inside its own container) |
| `deploy/restore.sh` | Puts a backup back |
| `deploy/update.sh` | Gets the newest Splitmint from GitHub and restarts it |
| `deploy/mail-log.sh` | While email is off, shows the emails Splitmint would have sent |

---

## 1. Create your Oracle Cloud account

1. Go to [oracle.com/cloud/free](https://www.oracle.com/cloud/free/) and sign up.
2. Pick a **home region** close to the people who will use Splitmint (for India, Mumbai or Hyderabad). You can't change it later, and free servers only run there.
3. Finish the identity check and wait for the email saying your account is ready.

## 2. Create the server

1. In the Oracle Cloud console, open the menu, then **Compute → Instances → Create instance**.
2. **Name:** `splitmint`.
3. **Image and shape → Edit:**
   - Image: **Canonical Ubuntu 24.04** (Oracle picks the arm64 build for you once the shape is Ampere).
   - Shape: **Ampere → VM.Standard.A1.Flex**, set **2 OCPUs** and **12 GB** memory. It should say *Always Free-eligible*.
4. **Networking:** keep *Create new virtual cloud network* and *Create new public subnet*, and make sure **Assign a public IPv4 address** is on.
5. **Add SSH keys:** choose **Generate a key pair for me** and click **Save private key**. Keep this file safe: it is the only way into the server.
6. **Boot volume:** the default (about 50 GB) is plenty and is inside the free 200 GB.
7. Click **Create**. After a minute or two the server shows **Running**. Write down its **Public IP address**.

If Oracle says **Out of capacity**, there are no free Ampere machines in that spot right now. Try again later, or pick another *availability domain* in step 3.

## 3. Open ports 80 and 443 in Oracle's firewall

Oracle has a firewall in front of the server (the *Security List*). It only allows SSH at first.

1. On the server's page, click the **subnet** link (under *Primary VNIC*), then the **Default Security List**.
2. Click **Add Ingress Rules** and add this rule:
   - Source CIDR: `0.0.0.0/0`
   - IP Protocol: **TCP**
   - Destination Port Range: `80`
3. Add a second rule the same way with Destination Port Range `443`.

`setup.sh` opens the same two ports in the server's own firewall in step 6, so you don't need to do that part by hand.

## 4. Get a free web address

Let's Encrypt only gives certificates to names, not bare IP addresses. Two choices:

- **Free subdomain from DuckDNS** (easiest): sign in at [duckdns.org](https://www.duckdns.org), add a subdomain such as `splitmint-yourname`, and put the server's public IP in the *current ip* box. Your address is `splitmint-yourname.duckdns.org`.
- **A domain you own:** add an **A record** pointing to the server's public IP.

If the server's public IP ever changes, update it here too.

## 5. Connect to the server

On a Mac or Linux terminal, or Windows PowerShell, from the folder where you saved the private key:

```sh
chmod 400 ssh-key-*.key          # Mac and Linux only: keeps the key private
ssh -i ssh-key-*.key ubuntu@YOUR_PUBLIC_IP
```

Type `yes` the first time it asks about the server's fingerprint. You are now typing commands on the server.

## 6. Install and start Splitmint

```sh
git clone https://github.com/aayushi-29/Splitwise.git splitmint
cd splitmint
sudo ./deploy/setup.sh
```

It asks four things:

1. **Your site's address**, for example `splitmint-yourname.duckdns.org`.
2. **Your email**, which Let's Encrypt uses only to warn you if a certificate can't be renewed.
3. **Whether to send real email now.** Answer `N` the first time; step 7 explains both choices.
4. If you answered yes: your SMTP settings.

Then it builds Splitmint on the server (5 to 15 minutes the first time) and starts it. When it prints **Splitmint is running**, open `https://your-address` in a browser.

`deploy/.env` now holds your secrets. Only your user can read it, and it is never committed to Git. Keep a copy somewhere safe, such as a password manager: without `APP_ENCRYPTION_KEY`, people's two-step sign-in can't be restored from a backup.

## 7. Email: off, or free through Brevo

Splitmint sends email to confirm new accounts, reset passwords and deliver reminders.

**Email off (the default).** Nothing is sent. Instead, each email is written to the app's log, and you pass the link on yourself:

```sh
sudo ./deploy/mail-log.sh
```

That's fine for a few friends: someone signs up, you run this, and you send them their confirmation link. Reminders still show in everyone's Activity.

**Real email for free.** [Brevo](https://www.brevo.com/free-smtp-server/)'s free plan sends up to 300 emails a day.

1. Create a free Brevo account and add your sender email under **Senders** (Brevo emails you to confirm it).
2. Open **SMTP & API → SMTP** and create an SMTP key. That page shows the server, port and login to use.
3. On the server, open `deploy/.env` (`nano deploy/.env`) and replace the line `MAIL_ENABLED=false` with:

   ```sh
   MAIL_ENABLED=true
   MAIL_HOST=smtp-relay.brevo.com
   MAIL_PORT=587
   MAIL_USER='the login Brevo shows'
   MAIL_PASSWORD='your SMTP key'
   MAIL_SMTP_AUTH=true
   MAIL_STARTTLS=true
   MAIL_FROM='Splitmint <the-sender-you-confirmed@example.com>'
   ```

   Copy the server and login from Brevo's page if they differ. Keep the single quotes.
4. Apply it: `sudo docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d`

Any SMTP service that offers port 587 works the same way.

## 8. Check it works

- `https://your-address` shows the Splitmint welcome page with a padlock in the address bar.
- `http://your-address` sends you to the `https://` address.
- Sign up, confirm your email (or use `mail-log.sh`), create a table and add an expense.
- `sudo docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env ps` lists every service as *running*, and the app as *healthy*.

## 9. Day to day

**Update to the newest version**

```sh
cd ~/splitmint && sudo ./deploy/update.sh
```

**See what's happening**

```sh
sudo docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env logs -f app     # Ctrl+C to stop watching
```

**Backups.** Every night (21:00 UTC, which is 2:30 AM in India) Splitmint writes `deploy/backups/db-DATE.dump` and `deploy/backups/receipts-DATE.tar.gz`, and deletes copies older than 14 days. To take one right now:

```sh
sudo docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env exec backup /bin/sh /backup.sh now
```

Copy backups to your own computer now and then, because they are on the same server as the data. From your computer:

```sh
scp -i ssh-key-*.key -r ubuntu@YOUR_PUBLIC_IP:splitmint/deploy/backups ./splitmint-backups
```

(If `scp` says permission denied, run `sudo chown -R ubuntu ~/splitmint/deploy/backups` on the server first.)

**Restore a backup.** This replaces everything in the database with the backup:

```sh
sudo ./deploy/restore.sh deploy/backups/db-2026-12-18.dump deploy/backups/receipts-2026-12-18.tar.gz
```

To move to a new server: do steps 2 to 6 there, copy your old `deploy/.env` and a backup across, then run `restore.sh`.

**Keep the server patched.** Ubuntu installs security updates by itself. Once a month, also run `sudo apt update && sudo apt upgrade -y` and then `sudo reboot`. Splitmint starts again on its own.

## When something goes wrong

| What you see | What to check |
|---|---|
| The browser can't reach the site at all | Step 3 rules for ports 80 and 443; DuckDNS shows the right IP; `ps` shows *caddy* running |
| *Your connection is not private* | The address in `deploy/.env` must match the one you type. Caddy's log says why it couldn't get a certificate: `... logs caddy` |
| The app never turns *healthy* | `... logs app`. A wrong password in `.env` after editing it by hand is the usual cause |
| *Out of capacity* when creating the server | Try later or another availability domain (step 2) |
| Emails don't arrive | `... logs app` shows *Could not send* with the reason. Check the sender is confirmed in Brevo |
| You ran out of disk | `df -h`; `sudo docker system prune` removes old build layers |

`...` means `sudo docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env`.

## What is reachable from the internet

| Service | Reachable from the internet? |
|---|---|
| Caddy (HTTPS) | Yes, ports 80 and 443 |
| SSH | Yes, port 22, with your key only (Oracle's images turn off password logins) |
| Splitmint app | No, only through Caddy |
| Postgres, cache, photo store, backups | No. They sit on a Docker network with no route outside the server |

Behind Caddy the app sets its cookies to HTTPS-only, trusts the forwarded client address for rate limits, and Caddy adds HSTS so browsers always use HTTPS.

## What was tested before this guide was written

- The production stack was started with `DOMAIN=localhost` and checked by `scripts/check-prod.sh`: HTTPS answers, `http://` redirects, security headers are present, only Caddy has public ports, Caddy can't reach the database, sign-up and sign-in work through HTTPS with secure cookies and the email log, and a backup is written and can be read back.
- Every image the stack uses is published for arm64. The CI workflow builds the image on a GitHub arm64 runner and runs the same checks there.
- Not tested: a real Oracle account, a real DuckDNS address, a real Let's Encrypt certificate and real Brevo email, because those need your own accounts.
