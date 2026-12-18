#!/usr/bin/env bash
# While email is switched off (MAIL_ENABLED=false), Splitmint writes each email it would have sent into
# its log instead. This shows them, newest last, so you can pass a sign-up or password link on yourself.
#   ./deploy/mail-log.sh            emails from the last 3 days
#   ./deploy/mail-log.sh 12h        a different window
set -euo pipefail
cd "$(dirname "$0")/.."
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env logs --no-color --no-log-prefix --since "${1:-72h}" app \
  | awk '/\[mail not sent\]/{show=1; print "----"; print; next} show && /^[0-9]{4}-[0-9]{2}-[0-9]{2}T/{show=0} show{print}'
