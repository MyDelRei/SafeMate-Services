#!/usr/bin/env bash
# One-time database + role creation. The postgres image runs this ONLY when the data volume is empty
# (docker-entrypoint-initdb.d). It never runs again: to change a role or password later, use psql.
#
# Least privilege: each app's login role owns only its own database, none is a superuser.
#   sma        LOGIN  owns database sma  (SMD; Spring Boot Flyway creates its tables on startup)
#   sml_owner  LOGIN  owns database sml  (used only by the one-shot sml-migrate service, Flyway)
#   sml_app    LOGIN  CONNECT on sml; table rights are granted by the SML migrations (no DDL)
#
# Passwords come from files mounted as compose secrets (/run/secrets/<name>), never from the command line:
#   smd_db_password        = DB_PASSWORD       in smd.config
#   sml_db_password        = SML_DB_PASSWORD   in sml.config
#   sml_owner_db_password  only used by sml-migrate (not in any config file)
#
# SML_CREATE_TEST_DB=true (dev compose only): also create sml_test for pytest, where sml_app may DELETE.
set -euo pipefail

secret() {
  local f="/run/secrets/$1"
  if [[ ! -s "$f" ]]; then
    echo "db/init: secret $1 is missing or empty ($f)" >&2
    exit 1
  fi
  printf '%s' "$(<"$f")"   # $(<) drops the trailing newline
}

SMD_DB_PASSWORD="$(secret smd_db_password)"
SML_DB_PASSWORD="$(secret sml_db_password)"
SML_OWNER_DB_PASSWORD="$(secret sml_owner_db_password)"
export SMD_DB_PASSWORD SML_DB_PASSWORD SML_OWNER_DB_PASSWORD   # psql reads them with \getenv

psql_admin() {
  psql -X -q -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" "$@"
}

echo "db/init: roles sma, sml_owner, sml_app; databases sma, sml"
psql_admin --dbname postgres <<'SQL'
\getenv smd_pw SMD_DB_PASSWORD
\getenv sml_app_pw SML_DB_PASSWORD
\getenv sml_owner_pw SML_OWNER_DB_PASSWORD

-- Stored as SCRAM-SHA-256 (Postgres 17 default).
CREATE ROLE sma       LOGIN PASSWORD :'smd_pw';
CREATE ROLE sml_owner LOGIN PASSWORD :'sml_owner_pw';
CREATE ROLE sml_app   LOGIN CONNECTION LIMIT 20 PASSWORD :'sml_app_pw';

CREATE DATABASE sma OWNER sma;
CREATE DATABASE sml OWNER sml_owner;

-- Nobody but the owner (and sml_app on sml) may even connect.
REVOKE ALL ON DATABASE sma FROM PUBLIC;
REVOKE ALL ON DATABASE sml FROM PUBLIC;
GRANT CONNECT ON DATABASE sml TO sml_app;
SQL

if [[ "${SML_CREATE_TEST_DB:-false}" == "true" ]]; then
  echo "db/init: test database sml_test (dev only)"
  psql_admin --dbname postgres <<'SQL'
CREATE DATABASE sml_test OWNER sml_owner;
REVOKE ALL ON DATABASE sml_test FROM PUBLIC;
GRANT CONNECT ON DATABASE sml_test TO sml_app;
SQL
  # Tests clean up their own rows: in sml_test only, sml_app may also DELETE from tables Flyway creates.
  psql_admin --dbname sml_test <<'SQL'
ALTER DEFAULT PRIVILEGES FOR ROLE sml_owner IN SCHEMA public GRANT DELETE ON TABLES TO sml_app;
SQL
fi

echo "db/init: done"
