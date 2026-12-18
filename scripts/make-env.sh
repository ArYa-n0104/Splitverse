#!/usr/bin/env sh
# Writes .env with fresh random secrets. Refuses to overwrite an existing one.
set -eu
cd "$(dirname "$0")/.."
if [ -f .env ]; then echo ".env already exists; delete it first if you really want new secrets."; exit 1; fi
umask 077
{
  echo "DB_PASSWORD=$(openssl rand -hex 24)"
  echo "APP_ENCRYPTION_KEY=$(openssl rand -base64 32)"
  echo "S3_SECRET_KEY=$(openssl rand -hex 24)"
  echo "APP_BASE_URL=http://localhost:8080"
  echo "SECURE_COOKIES=false"
  echo "FORWARD_HEADERS=none"
} > .env
echo "Wrote .env (readable only by you)."
