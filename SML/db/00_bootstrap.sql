-- SML database bootstrap. Run ONCE as a Postgres superuser, connected to the `postgres` database.
-- Use scripts/db_setup.sh, which runs this file and then every migration.
--
-- Roles
--   sml_owner  NOLOGIN  owns the databases and every table (migrations run as this role)
--   sml_app    LOGIN    used by the API: read/insert/update only, cannot create or drop tables
--
-- The app password comes from the SML_DB_PASSWORD environment variable (\getenv),
-- so it never appears in a command line or in this file.

\getenv app_password SML_DB_PASSWORD
\if :{?app_password}
\else
  \echo 'SML_DB_PASSWORD is not set'
  \quit 1
\endif

SELECT 'CREATE ROLE sml_owner NOLOGIN'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sml_owner') \gexec

SELECT 'CREATE ROLE sml_app LOGIN CONNECTION LIMIT 20'
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sml_app') \gexec

-- Set (or rotate) the app password every run. Stored by Postgres as SCRAM-SHA-256.
SELECT format('ALTER ROLE sml_app WITH LOGIN PASSWORD %L', :'app_password') \gexec

-- sml: the real database · sml_test: used by pytest (tests/auth), same schema
SELECT 'CREATE DATABASE sml OWNER sml_owner'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'sml') \gexec

SELECT 'CREATE DATABASE sml_test OWNER sml_owner'
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'sml_test') \gexec

REVOKE ALL ON DATABASE sml FROM PUBLIC;
REVOKE ALL ON DATABASE sml_test FROM PUBLIC;
GRANT CONNECT ON DATABASE sml TO sml_app;
GRANT CONNECT ON DATABASE sml_test TO sml_app;
