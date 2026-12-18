#!/usr/bin/env sh
# Runs the browser tests in Playwright's own container against a running Splitmint and Mailpit.
# Usage: scripts/e2e.sh [http://localhost:8080] [http://localhost:8025]
set -eu
cd "$(dirname "$0")/../e2e"
docker run --rm --network host -v "$PWD":/e2e -w /e2e \
  -e BASE_URL="${1:-http://localhost:8080}" -e MAILPIT_URL="${2:-http://localhost:8025}" \
  mcr.microsoft.com/playwright:v1.66.1-noble sh -c "npm ci --no-audit --no-fund >/dev/null 2>&1 || npm install --no-audit --no-fund >/dev/null; npx playwright test"
