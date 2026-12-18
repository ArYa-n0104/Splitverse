#!/usr/bin/env bash
# First-time setup on a fresh Ubuntu 22.04/24.04 or Oracle Linux 8/9 server (arm64 or amd64).
# Run it from the Splitmint folder:   sudo ./deploy/setup.sh
# It installs Docker, opens ports 80 and 443 in the server's own firewall, writes deploy/.env with
# fresh secrets (asking you for your domain and email settings), and starts Splitmint.
# Safe to run again: it skips what is already done and never overwrites deploy/.env.
set -euo pipefail
cd "$(dirname "$0")/.."
ENV=deploy/.env

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
[ "$(id -u)" -eq 0 ] || { echo "Please run with sudo: sudo ./deploy/setup.sh"; exit 1; }
. /etc/os-release
echo "Server: $PRETTY_NAME, $(uname -m)"

# 1. Docker -----------------------------------------------------------------------------------
if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  say "1/4 Installing Docker from Docker's own package repository"
  case "$ID" in
    ubuntu|debian)
      apt-get update
      apt-get install -y ca-certificates curl gnupg git openssl
      install -m 0755 -d /etc/apt/keyrings
      curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
      chmod a+r /etc/apt/keyrings/docker.asc
      echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/$ID ${VERSION_CODENAME} stable" \
        > /etc/apt/sources.list.d/docker.list
      apt-get update
      apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
      ;;
    ol|rhel|centos|rocky|almalinux)
      dnf install -y dnf-plugins-core git openssl
      dnf config-manager --add-repo https://download.docker.com/linux/centos/docker-ce.repo
      dnf install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
      ;;
    *) echo "This script knows Ubuntu, Debian and Oracle Linux. Install Docker yourself (docs.docker.com/engine/install), then run it again."; exit 1 ;;
  esac
  systemctl enable --now docker
  if [ -n "${SUDO_USER:-}" ] && [ "$SUDO_USER" != root ]; then usermod -aG docker "$SUDO_USER"; fi
else
  say "1/4 Docker is already installed"
fi

# 2. The server's own firewall (Oracle's Security List is separate: see DEPLOY.md step 3) ------
say "2/4 Opening ports 80 and 443 in the server's firewall"
if command -v firewall-cmd >/dev/null && systemctl is-active --quiet firewalld; then
  firewall-cmd --permanent --add-service=http --add-service=https
  firewall-cmd --reload
elif [ -f /etc/iptables/rules.v4 ]; then
  # Oracle's Ubuntu images ship iptables rules that reject everything but SSH.
  for port in 80 443; do
    if ! iptables -C INPUT -p tcp -m state --state NEW --dport "$port" -j ACCEPT 2>/dev/null; then
      reject=$(iptables -L INPUT --line-numbers -n | awk '$2=="REJECT" {print $1; exit}')
      if [ -n "$reject" ]; then iptables -I INPUT "$reject" -p tcp -m state --state NEW --dport "$port" -j ACCEPT
      else iptables -A INPUT -p tcp -m state --state NEW --dport "$port" -j ACCEPT; fi
    fi
    grep -q -- "--dport $port -j ACCEPT" /etc/iptables/rules.v4 \
      || sed -i "/--dport 22 -j ACCEPT/a -A INPUT -p tcp -m state --state NEW -m tcp --dport $port -j ACCEPT" /etc/iptables/rules.v4
  done
elif command -v ufw >/dev/null && ufw status | grep -q "Status: active"; then
  ufw allow 80/tcp && ufw allow 443/tcp
else
  echo "No local firewall found, nothing to open here."
fi

# 3. deploy/.env --------------------------------------------------------------------------------
if [ -f "$ENV" ]; then
  say "3/4 $ENV already exists, keeping it"
else
  say "3/4 A few questions for deploy/.env"
  read -r -p "Your site's address, without https:// (for example splitmint-aayushi.duckdns.org): " DOMAIN
  DOMAIN=${DOMAIN#https://}; DOMAIN=${DOMAIN#http://}; DOMAIN=${DOMAIN%%/*}
  [[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+$ ]] || { echo "That doesn't look like an address. Run the script again."; exit 1; }
  read -r -p "Your email, for the free HTTPS certificate (Let's Encrypt writes only if renewal fails): " ACME_EMAIL
  [[ "$ACME_EMAIL" == *@* ]] || { echo "That doesn't look like an email address. Run the script again."; exit 1; }
  read -r -p "Send real email (password resets, reminders) through a free SMTP service now? [y/N]: " MAIL
  MAIL_LINES="MAIL_ENABLED=false"
  if [[ "$MAIL" =~ ^[Yy] ]]; then
    read -r -p "  SMTP server (for Brevo: smtp-relay.brevo.com): " MAIL_HOST
    read -r -p "  Port [587]: " MAIL_PORT; MAIL_PORT=${MAIL_PORT:-587}
    read -r -p "  SMTP login: " MAIL_USER
    read -r -s -p "  SMTP password or key (not shown): " MAIL_PASSWORD; echo
    read -r -p "  From address, one your SMTP service has verified: " MAIL_ADDR
    # Single quotes make Docker Compose read $ and # literally. A value with a single quote in it can't be written that way.
    q() { case "$1" in *"'"*) echo "Values with a ' in them aren't supported here; edit deploy/.env by hand afterwards." >&2; exit 1;; esac; printf "'%s'" "$1"; }
    MAIL_LINES=$(printf 'MAIL_ENABLED=true\nMAIL_HOST=%s\nMAIL_PORT=%s\nMAIL_USER=%s\nMAIL_PASSWORD=%s\nMAIL_SMTP_AUTH=true\nMAIL_STARTTLS=true\nMAIL_FROM=%s' \
      "$MAIL_HOST" "$MAIL_PORT" "$(q "$MAIL_USER")" "$(q "$MAIL_PASSWORD")" "$(q "Splitmint <$MAIL_ADDR>")")
  fi
  umask 077
  {
    echo "DOMAIN=$DOMAIN"
    echo "ACME_EMAIL=$ACME_EMAIL"
    echo "DB_PASSWORD=$(openssl rand -hex 24)"
    echo "APP_ENCRYPTION_KEY=$(openssl rand -base64 32)"
    echo "S3_SECRET_KEY=$(openssl rand -hex 24)"
    echo "$MAIL_LINES"
    echo "BACKUP_KEEP_DAYS=14"
    echo "BACKUP_HOUR_UTC=21"
  } > "$ENV"
  chmod 600 "$ENV"
  [ -n "${SUDO_USER:-}" ] && chown "$SUDO_USER" "$ENV"
  echo "Wrote $ENV (only you can read it). Keep a copy somewhere safe: without APP_ENCRYPTION_KEY, two-step sign-in can't be restored."
fi
mkdir -p deploy/backups && chmod 700 deploy/backups

# 4. Start ----------------------------------------------------------------------------------------
say "4/4 Building and starting Splitmint (the first build takes 5 to 15 minutes on a small server)"
docker compose -f deploy/docker-compose.prod.yml --env-file "$ENV" up -d --build
DOMAIN=$(grep '^DOMAIN=' "$ENV" | cut -d= -f2-)
echo "Waiting for the app to be ready..."
for _ in $(seq 1 90); do
  if docker compose -f deploy/docker-compose.prod.yml --env-file "$ENV" ps app | grep -q healthy; then
    say "Splitmint is running. Open https://$DOMAIN"
    echo "If the page doesn't load, see 'When something goes wrong' in DEPLOY.md."
    exit 0
  fi
  sleep 5
done
echo "The app is taking longer than expected. Look at: docker compose -f deploy/docker-compose.prod.yml --env-file $ENV logs app"
