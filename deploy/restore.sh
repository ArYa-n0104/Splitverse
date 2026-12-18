#!/usr/bin/env bash
# Puts a nightly backup back. This REPLACES what is in the database now.
#   ./deploy/restore.sh deploy/backups/db-2026-12-18.dump [deploy/backups/receipts-2026-12-18.tar.gz]
set -euo pipefail
cd "$(dirname "$0")/.."
DUMP=${1:?give the db-....dump file to restore}
RECEIPTS=${2:-}
[ -f "$DUMP" ] || { echo "No such file: $DUMP"; exit 1; }
C="docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env"

read -r -p "This replaces everything in Splitmint's database with $DUMP. Type RESTORE to go on: " answer
[ "$answer" = "RESTORE" ] || { echo "Stopped. Nothing changed."; exit 1; }

$C stop app caddy
$C exec -T db pg_restore -U splitmint -d splitmint --clean --if-exists --no-owner < "$DUMP"
if [ -n "$RECEIPTS" ]; then
  [ -f "$RECEIPTS" ] || { echo "No such file: $RECEIPTS"; exit 1; }
  $C stop s3
  vol=$($C config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["volumes"]["receipts"]["name"])' 2>/dev/null || echo splitmint_receipts)
  docker run --rm -v "$vol":/receipts -v "$(cd "$(dirname "$RECEIPTS")" && pwd)":/in:ro alpine \
    sh -c "find /receipts -mindepth 1 -delete && tar -xzf /in/$(basename "$RECEIPTS") -C /receipts"
  $C start s3
fi
$C start app caddy
echo "Restored. Give it a minute to start, then open the site."
