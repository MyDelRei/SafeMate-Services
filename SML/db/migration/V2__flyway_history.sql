-- V2: switch from the home-made migration table to Flyway.
-- Databases created before Flyway were baselined at V1 and still have the old table; new ones never had it.
DROP TABLE IF EXISTS schema_migrations;

-- The API checks at startup that this migration was applied (app/core/db.py, REQUIRED_MIGRATION).
GRANT SELECT ON flyway_schema_history TO sml_app;
