#!/usr/bin/env bash
# Checks a running production stack (deploy/docker-compose.prod.yml) from the server itself:
# HTTPS answers, http:// redirects, the database/cache/file store have no public ports,
# security headers are present, a backup can be written and read back. Used by CI on an arm64 runner.
set -euo pipefail
cd "$(dirname "$0")/.."
C="docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env"
DOMAIN=$(grep '^DOMAIN=' deploy/.env | cut -d= -f2-)
fail() { echo "FAIL: $*"; $C ps; $C logs --tail 80 app caddy; exit 1; }

echo "Waiting for the app..."
for i in $(seq 1 120); do $C ps app | grep -q healthy && break; sleep 3; [ "$i" = 120 ] && fail "app never became healthy"; done

curl -fsSk --resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/actuator/health" | grep -q UP || fail "health over HTTPS"
echo "ok  HTTPS health check"
code=$(curl -s -o /dev/null -w '%{http_code} %{redirect_url}' --resolve "$DOMAIN:80:127.0.0.1" "http://$DOMAIN/")
case "$code" in 30[18]\ https://*) echo "ok  http redirects to https ($code)";; *) fail "http redirect: $code";; esac
headers=$(curl -sSk -D - -o /dev/null --resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/")
for h in strict-transport-security content-security-policy x-content-type-options; do
  echo "$headers" | grep -qi "^$h:" || fail "missing header $h"
done
echo "ok  security headers"

published=$($C ps --format '{{.Service}} {{.Publishers}}' | grep -E '^(db|cache|s3|app|backup) ' | grep -E '0\.0\.0\.0|::' || true)
[ -z "$published" ] || fail "a private service has a public port: $published"
echo "ok  only Caddy has public ports"
$C exec -T app sh -c 'getent hosts db >/dev/null' || fail "app can't reach db"
if $C exec -T caddy sh -c 'nc -z -w 2 db 5432' 2>/dev/null; then fail "caddy can reach the database"; fi
echo "ok  the database is on the private network only"

# Sign up and sign in through the proxy, so cookies, CSRF and forwarded headers are tested end to end.
jar=$(mktemp)
api() { curl -fsSk -c "$jar" -b "$jar" --resolve "$DOMAIN:443:127.0.0.1" "$@"; }
api "https://$DOMAIN/api/auth/csrf" -o /dev/null
token=$(awk '$6=="XSRF-TOKEN"{print $7}' "$jar")
email="ci-$(date +%s)@example.com"
body="{\"email\":\"$email\",\"displayName\":\"CI\",\"password\":\"a long enough passphrase 42\"}"
api -H "X-XSRF-TOKEN: $token" -H 'Content-Type: application/json' -d "$body" "https://$DOMAIN/api/auth/register" -o /dev/null || fail "register through Caddy"
# Email is off in this test, so the confirmation link is in the app's log (what deploy/mail-log.sh shows).
sleep 1
link=$(./deploy/mail-log.sh 2>/dev/null | grep -A6 "to=$email" | grep -o 'verify-email?token=[A-Za-z0-9_-]*' | tail -1)
[ -n "$link" ] || fail "confirmation link not found in the mail log"
token=$(awk '$6=="XSRF-TOKEN"{print $7}' "$jar")
api -H "X-XSRF-TOKEN: $token" -H 'Content-Type: application/json' -d "{\"token\":\"${link#*token=}\"}" "https://$DOMAIN/api/auth/verify-email" -o /dev/null || fail "confirm email"
echo "ok  email off: the confirmation link waits in the mail log"
token=$(awk '$6=="XSRF-TOKEN"{print $7}' "$jar")
api -H "X-XSRF-TOKEN: $token" -H 'Content-Type: application/json' -d "$body" "https://$DOMAIN/api/auth/login" -o /dev/null || fail "sign in through Caddy"
api "https://$DOMAIN/api/me" | grep -q "$email" || fail "signed-in request"
insecure=$(awk '!/^# / && NF>=7 && $4!="TRUE" {print $6}' "$jar")
[ -z "$insecure" ] || fail "cookies not marked Secure: $insecure"
ctype=$(curl -sSk -b "$jar" --resolve "$DOMAIN:443:127.0.0.1" -N --max-time 4 -o /dev/null -w '%{content_type}' "https://$DOMAIN/api/events" || true)
case "$ctype" in text/event-stream*) ;; *) fail "live updates through Caddy: got '$ctype'";; esac
rm -f "$jar"
echo "ok  live updates stream through Caddy"
echo "ok  sign up, sign in and a signed-in request over HTTPS, all cookies Secure"

$C exec -T backup /bin/sh /backup.sh now >/dev/null || fail "backup"
dump=$(ls -t deploy/backups/db-*.dump | head -1)
# Backups are readable by root only (umask 077), so read it from inside the backup container.
$C exec -T backup pg_restore --list "/backups/$(basename "$dump")" | grep -q "TABLE DATA public users" || fail "backup can't be read"
ls deploy/backups/receipts-*.tar.gz >/dev/null || fail "receipts backup"
echo "ok  backup written to deploy/backups and readable ($dump)"

echo "arch: $($C exec -T app uname -m), $($C exec -T app sh -c 'tesseract --version 2>&1 | head -1')"
echo "ALL CHECKS PASSED"
