#!/usr/bin/env bash
# Create the SML roles + databases (sml, sml_test) and apply pending migrations.
# Safe to run again: existing roles/databases are kept, applied migrations are skipped,
# and the sml_app password is set to SML_DB_PASSWORD each time.
#
#   scripts/db_setup.sh
#
# Reads ~/.safemate/sml.config (or SML_CONFIG):
#   SML_DB_PASSWORD  password for the sml_app login role (required)
#   PG_CONTAINER     Postgres container, default sma-dev (from smd/docker-compose.yml)
#   PG_ADMIN         superuser inside it, default sma
set -euo pipefail
cd "$(dirname "$0")/.."

CONFIG="${SML_CONFIG:-$HOME/.safemate/sml.config}"
if [[ -f "$CONFIG" ]]; then
  set -a; . "$CONFIG"; set +a
fi
PG_CONTAINER="${PG_CONTAINER:-sma-dev}"
PG_ADMIN="${PG_ADMIN:-sma}"
: "${SML_DB_PASSWORD:?set SML_DB_PASSWORD in $CONFIG}"
export SML_DB_PASSWORD  # psql reads it with \getenv; it never appears on a command line

psql_admin() {
  docker exec -i -e SML_DB_PASSWORD "$PG_CONTAINER" psql -X -q -v ON_ERROR_STOP=1 -U "$PG_ADMIN" "$@"
}

echo "bootstrap: roles sml_owner/sml_app, databases sml/sml_test"
psql_admin -d postgres < db/00_bootstrap.sql

for db in sml sml_test; do
  for f in db/migrations/*.sql; do
    version="$(basename "$f" | cut -d_ -f1)"
    applied="$(psql_admin -d "$db" -Atc \
      "SELECT 1 FROM pg_tables WHERE tablename = 'schema_migrations'" )"
    if [[ -n "$applied" ]]; then
      applied="$(psql_admin -d "$db" -Atc "SELECT 1 FROM schema_migrations WHERE version = '$version'")"
    fi
    if [[ -n "$applied" ]]; then
      echo "$db: $version already applied"
    else
      echo "$db: applying $(basename "$f")"
      psql_admin -d "$db" --single-transaction < "$f"
    fi
  done
done

# Tests clean up after themselves; only the test database lets sml_app delete.
psql_admin -d sml_test -c "GRANT DELETE ON users, sessions, auth_events TO sml_app"

echo "done"
