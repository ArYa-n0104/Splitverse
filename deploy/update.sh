#!/usr/bin/env bash
# Gets the newest Splitmint from GitHub and restarts it. Data and backups stay where they are.
set -euo pipefail
cd "$(dirname "$0")/.."
git pull --ff-only
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --build
docker image prune -f >/dev/null
echo "Updated. Check: docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env ps"
