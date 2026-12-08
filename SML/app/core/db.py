"""PostgreSQL connection pool (auth + sessions). Opened once in main.py's lifespan.

Usage: `with pool.connection() as conn:` — commits when the block ends normally,
rolls back on an exception. Never log connection strings (they contain the password).
"""

import psycopg
from psycopg.conninfo import make_conninfo
from psycopg_pool import ConnectionPool, PoolTimeout

from app.core.config import Settings, config_file

# Flyway version (SML/db/migration/V<n>__*.sql) that this code needs. Raise it with every new migration
# the code depends on.
REQUIRED_MIGRATION = "2"


def conninfo(settings: Settings, dbname: str | None = None) -> str:
    """libpq connection string from the SML_DB_* settings (default database: SML_DB_NAME)."""
    if settings.sml_db_password is None:
        raise RuntimeError(f"SML_DB_PASSWORD is not set (config file {config_file()}, see Claude.md §7)")
    return make_conninfo(
        host=settings.sml_db_host,
        port=settings.sml_db_port,
        dbname=dbname or settings.sml_db_name,
        user=settings.sml_db_user,
        password=settings.sml_db_password.get_secret_value(),
        application_name=settings.app_name,
    )


def create_pool(settings: Settings, dbname: str | None = None) -> ConnectionPool:
    """Open the pool and check the schema. Raises RuntimeError (startup fails) if the
    password is missing, the database is unreachable, or migrations were not applied."""
    pool = ConnectionPool(
        conninfo(settings, dbname),
        min_size=settings.sml_db_pool_min_size,
        max_size=settings.sml_db_pool_max_size,
        timeout=settings.sml_db_connect_timeout_s,
        open=False,
    )
    try:
        pool.open(wait=True, timeout=settings.sml_db_connect_timeout_s)
        with pool.connection() as conn:
            row = conn.execute("SELECT to_regclass('public.flyway_schema_history') IS NOT NULL").fetchone()
            migrated = bool(row and row[0]) and (
                conn.execute(
                    "SELECT 1 FROM flyway_schema_history WHERE version = %s AND success", (REQUIRED_MIGRATION,)
                ).fetchone()
                is not None
            )
    except (psycopg.Error, PoolTimeout) as exc:
        pool.close()
        # Type only: psycopg messages can include host / user names.
        raise RuntimeError(f"database not reachable ({type(exc).__name__})") from None
    if not migrated:
        pool.close()
        raise RuntimeError(f"database migration V{REQUIRED_MIGRATION} not applied: run the sml-migrate service")
    return pool


def db_ok(pool: ConnectionPool | None) -> bool:
    """Cheap liveness check for /health."""
    if pool is None:
        return False
    try:
        with pool.connection(timeout=2) as conn:
            conn.execute("SELECT 1")
        return True
    except (psycopg.Error, PoolTimeout):
        return False
