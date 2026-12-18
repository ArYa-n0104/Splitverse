#!/bin/sh
# Runs inside the backup container. Once a day, at BACKUP_HOUR_UTC, it writes
#   backups/db-YYYY-MM-DD.dump        (pg_dump custom format; restore with deploy/restore.sh)
#   backups/receipts-YYYY-MM-DD.tar.gz (the receipt photo store)
# and deletes copies older than KEEP_DAYS. Run "docker compose ... exec backup /bin/sh /backup.sh now" for one right away.
set -eu
umask 077
mkdir -p /backups

run() {
  day=$(date -u +%F)
  echo "backup: starting $day"
  pg_dump -Fc -f "/backups/db-$day.dump.part" && mv "/backups/db-$day.dump.part" "/backups/db-$day.dump"
  tar -czf "/backups/receipts-$day.tar.gz.part" -C /receipts . && mv "/backups/receipts-$day.tar.gz.part" "/backups/receipts-$day.tar.gz"
  find /backups -maxdepth 1 -type f \( -name 'db-*.dump' -o -name 'receipts-*.tar.gz' \) -mtime +"${KEEP_DAYS:-14}" -delete
  find /backups -maxdepth 1 -type f -name '*.part' -delete
  echo "backup: done, $(ls /backups | wc -l) files kept"
}

if [ "${1:-}" = "now" ]; then run; exit 0; fi

# One backup a few minutes after start, so a fresh server has a copy straight away.
sleep 120
run || echo "backup: FAILED, will try again tomorrow"
while :; do
  now=$(date -u +%s)
  next=$(date -u -d "$(date -u +%F) ${BACKUP_HOUR_UTC:-21}:00:00" +%s 2>/dev/null || echo 0)
  [ "$next" -le "$now" ] && next=$((next + 86400))
  [ "$next" -le "$now" ] && next=$((now + 86400))
  sleep $((next - now))
  run || echo "backup: FAILED, will try again tomorrow"
done
