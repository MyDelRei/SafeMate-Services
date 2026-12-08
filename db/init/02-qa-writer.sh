#!/usr/bin/env bash
# Role qa_writer: the QA team edits test data in sma and sml. Idempotent: safe to run again at any time.
#
#   qa_writer  LOGIN, no superuser / CREATEDB / CREATEROLE / REPLICATION / BYPASSRLS
#     databases sma, sml: CONNECT; USAGE on every non-system schema
#     tables:     SELECT, INSERT, UPDATE, DELETE   (no TRUNCATE, REFERENCES, TRIGGER, MAINTAIN)
#     sequences:  USAGE, SELECT                    (inserts with serial/identity IDs work)
#     flyway_schema_history: SELECT only
#     future tables/sequences of the Flyway owners (sma in sma, sml_owner in sml): same, via default privileges
#   No CREATE on any schema or database, and it owns nothing, so it cannot CREATE, ALTER or DROP.
#
# Runs automatically on first start (docker-entrypoint-initdb.d) when the qa_writer_password secret is
# mounted (QA compose); without it (dev compose) it skips. On a fresh install Flyway creates
# flyway_schema_history AFTER this script, and default privileges would give qa_writer write access to it:
# run the script again after the first `up` and after every restore (deploy/qa/README.txt, "Team DB access"):
#
#   dcqa exec -T postgres bash /docker-entrypoint-initdb.d/02-qa-writer.sh
#
# Re-running also resets the password to the secret file's value.
set -euo pipefail

PW_FILE=/run/secrets/qa_writer_password
if [[ -z "${QA_WRITER_PASSWORD:-}" ]]; then
  if [[ ! -e "$PW_FILE" ]]; then
    echo "db/init: no qa_writer_password secret, skipping role qa_writer"
    exit 0
  fi
  if [[ ! -s "$PW_FILE" ]]; then
    echo "db/init: secret qa_writer_password is empty ($PW_FILE)" >&2
    exit 1
  fi
  QA_WRITER_PASSWORD="$(<"$PW_FILE")"
fi
export QA_WRITER_PASSWORD   # psql reads it with \getenv, never on the command line

# During initdb: local socket as $POSTGRES_USER. Later (docker exec): the admin password over TCP.
if [[ -z "${PGHOST:-}" && -s /run/secrets/postgres_password ]] && pg_isready -q -h 127.0.0.1; then
  PGHOST=127.0.0.1
  PGPASSWORD="$(</run/secrets/postgres_password)"
  export PGHOST PGPASSWORD
fi

psql_admin() {
  psql -X -q -v ON_ERROR_STOP=1 --username "${POSTGRES_USER:-postgres}" "$@"
}

echo "db/init: role qa_writer"
psql_admin --dbname postgres <<'SQL'
\getenv qa_pw QA_WRITER_PASSWORD
SELECT NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'qa_writer') AS qa_writer_missing \gset
\if :qa_writer_missing
CREATE ROLE qa_writer LOGIN;
\endif
ALTER ROLE qa_writer WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
  CONNECTION LIMIT 10 PASSWORD :'qa_pw';
SQL

grant_db() {   # $1 = database, $2 = role that owns its tables (the Flyway user)
  echo "db/init: qa_writer on database $1 (default privileges for $2)"
  psql_admin --dbname "$1" -v db="$1" -v owner="$2" <<'SQL'
GRANT CONNECT ON DATABASE :"db" TO qa_writer;

DO $$
DECLARE s text;
BEGIN
  FOR s IN SELECT nspname FROM pg_namespace
           WHERE nspname NOT LIKE 'pg\_%' AND nspname <> 'information_schema'
  LOOP
    EXECUTE format('GRANT USAGE ON SCHEMA %I TO qa_writer', s);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO qa_writer', s);
    EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA %I TO qa_writer', s);
  END LOOP;
END $$;

-- Future tables / sequences created by the Flyway owner, in any schema of this database.
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO qa_writer;
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" GRANT USAGE, SELECT ON SEQUENCES TO qa_writer;

-- Flyway history: read only. Last, so it also undoes what the grants above gave.
DO $$
DECLARE t regclass;
BEGIN
  FOR t IN SELECT c.oid::regclass FROM pg_class c
           WHERE c.relname = 'flyway_schema_history' AND c.relkind IN ('r', 'p')
  LOOP
    EXECUTE format('REVOKE ALL ON TABLE %s FROM qa_writer', t);
    EXECUTE format('GRANT SELECT ON TABLE %s TO qa_writer', t);
  END LOOP;
END $$;
SQL
}

grant_db sma sma
grant_db sml sml_owner

echo "db/init: qa_writer done"
