#!/usr/bin/env bash
# Runs the app the way Render's free web service would: the "lite" profile, 512 MB of memory and no swap,
# a tenth of a CPU, and a separate Postgres reached through DATABASE_URL. Then it checks that sign-up,
# expenses, receipts and receipt scanning work, that memory stays under the limit, and that the database is
# left alone between visits (so a free Neon database can go to sleep, even while keep-alive pings arrive).
#
#   ./scripts/check-lite.sh [image]        image defaults to splitmint-app:local; CPUS=0.1 can be changed
set -euo pipefail
cd "$(dirname "$0")/.."
IMAGE=${1:-splitmint-app:local}
CPUS=${CPUS:-0.1}
PORT=18080
NET=splitmint-lite-check
PG=splitmint-lite-db
APP=splitmint-lite-app
LITE_JAVA_OPTS=${LITE_JAVA_OPTS:-$(grep -A1 'key: JAVA_OPTS' render.yaml | sed -n 's/^ *value: "\(.*\)"$/\1/p')}
[ -n "$LITE_JAVA_OPTS" ] || { echo "FAIL: JAVA_OPTS not found in render.yaml"; exit 1; }

cleanup() { docker rm -f "$APP" "$PG" >/dev/null 2>&1 || true; docker network rm "$NET" >/dev/null 2>&1 || true; }
fail() { echo "FAIL: $*"; docker logs --tail 60 "$APP" 2>&1 | grep -v "^\s*$" | tail -30 || true; exit 1; }
[ -n "${KEEP:-}" ] || trap cleanup EXIT
cleanup
psql() { docker exec "$PG" psql -U splitmint -d splitmint -tAc "$1"; }

docker network create "$NET" >/dev/null
docker run -d --name "$PG" --network "$NET" -e POSTGRES_DB=splitmint -e POSTGRES_USER=splitmint \
  -e POSTGRES_PASSWORD=splitmint postgres:16-alpine -c log_statement=all -c "log_line_prefix=%a|" >/dev/null
for i in $(seq 1 60); do docker exec "$PG" pg_isready -U splitmint >/dev/null 2>&1 && break; sleep 1; done

echo "Starting $IMAGE with 512 MB, no swap, $CPUS CPU, JAVA_OPTS=$LITE_JAVA_OPTS"
start=$(date +%s)
docker run -d --name "$APP" --network "$NET" -p "127.0.0.1:$PORT:10000" \
  --memory=512m --memory-swap=512m --cpus="$CPUS" \
  -e PORT=10000 -e SPRING_PROFILES_ACTIVE=lite -e "JAVA_OPTS=$LITE_JAVA_OPTS" \
  -e DATABASE_URL="postgresql://splitmint:splitmint@$PG:5432/splitmint?sslmode=disable" \
  -e APP_ENCRYPTION_KEY="$(openssl rand -base64 32)" \
  -e APP_BASE_URL="http://localhost:$PORT" -e SECURE_COOKIES=false "$IMAGE" >/dev/null
B="http://127.0.0.1:$PORT"
for i in $(seq 1 300); do curl -fsS "$B/actuator/health/liveness" >/dev/null 2>&1 && break; sleep 1; [ "$i" = 300 ] && fail "app did not start in 300 s"; done
echo "ok  started in $(( $(date +%s) - start )) s"

curl -fsS "$B/actuator/health" | grep -q UP || fail "health with database"
ping=$(curl -sS -D - -o /dev/null "$B/actuator/health/liveness")
echo "$ping" | grep -q "^HTTP/1.1 200" || fail "keep-alive address"
echo "$ping" | grep -qi '^set-cookie: SESSION' && fail "keep-alive address starts a sign-in session"
echo "ok  keep-alive address answers without signing in or starting a session"

jar=$(mktemp)
api() { curl -fsS -c "$jar" -b "$jar" "$@"; }
xsrf() { awk '$6=="XSRF-TOKEN"{print $7}' "$jar"; }
post() { local path=$1 data=$2; shift 2; api -H "X-XSRF-TOKEN: $(xsrf)" -H 'Content-Type: application/json' -d "$data" "$@" "$B$path"; }
api "$B/api/auth/csrf" -o /dev/null
email="lite-$(date +%s)@example.com"
body="{\"email\":\"$email\",\"displayName\":\"Lite\",\"password\":\"a long enough passphrase 42\"}"
post /api/auth/register "$body" -o /dev/null || fail "register"
sleep 1
link=$(docker logs "$APP" 2>&1 | grep -A6 "to=$email" | grep -o 'verify-email?token=[A-Za-z0-9_-]*' | tail -1)
[ -n "$link" ] || fail "confirmation link not in the log"
post /api/auth/verify-email "{\"token\":\"${link#*token=}\"}" -o /dev/null || fail "confirm email"
post /api/auth/login "$body" -o /dev/null || fail "sign in"
me=$(api "$B/api/me") || fail "signed-in request"
uid=$(echo "$me" | grep -o '"id":"[0-9a-f-]*"' | head -1 | cut -d'"' -f4)
echo "ok  email off: sign-up link written to the log, sign-in works"

group=$(post /api/groups '{"name":"Lite flat","defaultCurrency":"INR"}' | grep -o '"id":"[0-9a-f-]*"' | head -1 | cut -d'"' -f4)
[ -n "$group" ] || fail "create table"
exp=$(post /api/expenses "{\"groupId\":\"$group\",\"description\":\"Groceries\",\"category\":\"groceries\",\"currency\":\"INR\",\"totalMinor\":21316,\"date\":\"2026-12-01\",\"splitType\":\"EQUAL\",\"payers\":[{\"userId\":\"$uid\",\"amountMinor\":21316}],\"shares\":[{\"userId\":\"$uid\"}]}" \
  | grep -o '"id":"[0-9a-f-]*"' | head -1 | cut -d'"' -f4)
[ -n "$exp" ] || fail "add expense"
api -H "X-XSRF-TOKEN: $(xsrf)" -F "file=@scripts/fixtures/bill.png;type=image/png" "$B/api/expenses/$exp/receipt" -o /dev/null || fail "attach receipt"
[ "$(psql 'SELECT count(*) FROM receipt_blobs')" = 1 ] || fail "receipt not stored in the database"
api "$B/api/expenses/$exp/receipt" -o /tmp/lite-receipt.png || fail "read receipt back"
width=$(python3 -c "import struct;d=open('/tmp/lite-receipt.png','rb').read(24);print(struct.unpack('>I',d[16:20])[0])")
[ "$width" = 1600 ] || fail "receipt not scaled down (width $width)"
echo "ok  receipt kept in the database, scaled from 2200 to 1600 pixels wide"

t0=$(date +%s)
scan=$(api -H "X-XSRF-TOKEN: $(xsrf)" -F "file=@scripts/fixtures/bill.png;type=image/png" "$B/api/receipts/scan") || fail "scan receipt"
echo "$scan" | grep -q '"totalMinor":21316' || fail "scan read the wrong total: $scan"
echo "ok  receipt scanned in $(( $(date +%s) - t0 )) s on $CPUS CPU: total 213.16 found"

for i in 1 2 3; do api "$B/api/groups" -o /dev/null; api "$B/api/expenses?groupId=$group" -o /dev/null || fail "list expenses"; done
peak=$(docker exec "$APP" cat /sys/fs/cgroup/memory.peak 2>/dev/null || docker exec "$APP" cat /sys/fs/cgroup/memory/memory.max_usage_in_bytes)
[ "$(docker inspect -f '{{.State.OOMKilled}} {{.State.Running}}' "$APP")" = "false true" ] || fail "app was killed or stopped"
echo "ok  memory peak $(( peak / 1024 / 1024 )) MB of 512 MB, never killed"

echo "Waiting 60 s for idle database connections to close..."
sleep 60
conns=$(psql "SELECT count(*) FROM pg_stat_activity WHERE datname='splitmint' AND pid <> pg_backend_pid()")
[ "$conns" = 0 ] || { psql "SELECT application_name, state, backend_start, state_change, left(query, 80) FROM pg_stat_activity WHERE datname='splitmint' AND pid <> pg_backend_pid()"; fail "$conns database connections still open while idle"; }
# Postgres logs every statement with the client's name, so the app's own statements can be counted.
app_statements() { docker logs "$PG" 2>&1 | grep -cE '^PostgreSQL JDBC Driver\|.*(statement|execute)' || true; }
before=$(app_statements)
[ "$before" -gt 0 ] || fail "could not count the app's database statements"
for i in $(seq 1 5); do curl -fsS "$B/actuator/health/liveness" >/dev/null || fail "ping $i"; sleep 2; done
sleep 2
after=$(app_statements)
[ "$after" = "$before" ] || fail "keep-alive pings used the database ($(( after - before )) statements)"
conns=$(psql "SELECT count(*) FROM pg_stat_activity WHERE datname='splitmint' AND pid <> pg_backend_pid()")
[ "$conns" = 0 ] || fail "keep-alive pings opened database connections"
echo "ok  while idle the app holds no database connections, and pings don't touch the database"
rm -f "$jar" /tmp/lite-receipt.png
echo "ALL LITE CHECKS PASSED"
