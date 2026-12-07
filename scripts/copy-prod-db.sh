#!/usr/bin/env bash
# Copies the production DB (from .env.prod) into the local docker Postgres.
# User data (users, roles, favorites, tokens) is NOT copied - only the catalog.
# Usage: ./scripts/copy-prod-db.sh        (requires: docker compose up -d, pg_dump/pg_restore >= 17)
set -euo pipefail
cd "$(dirname "$0")/.."
get(){ grep "^$1=" .env.prod | head -1 | cut -d= -f2- | sed -e 's/^"//' -e 's/"$//'; }
url=$(get DATABASE_URL); url=${url#jdbc:postgresql://}; rest=${url#*/}
dump=$(mktemp --suffix=.dump); trap 'rm -f "$dump"' EXIT

echo ">> Dumping production catalog..."
PGHOST=${url%%/*} PGDATABASE=${rest%%\?*} PGUSER=$(get DATABASE_USERNAME) PGPASSWORD=$(get DATABASE_PASSWORD) PGSSLMODE=require \
pg_dump -Fc --no-owner --no-acl \
  --exclude-table-data=users --exclude-table-data=user_roles \
  --exclude-table-data=user_favorite_movies --exclude-table-data=user_favorite_series \
  --exclude-table-data=email_verification_tokens --exclude-table-data=password_reset_tokens \
  -f "$dump"

echo ">> Recreating local database..."
export PGHOST=localhost PGUSER=moviefy PGPASSWORD=moviefy
psql -d postgres -qc "DROP DATABASE IF EXISTS moviefy WITH (FORCE);" -c "CREATE DATABASE moviefy;"
pg_restore --no-owner --no-acl -j 4 -d moviefy "$dump"
psql -d moviefy -Atc "select 'movies: '||count(*) from movies union all select 'series: '||count(*) from tv_series;"
