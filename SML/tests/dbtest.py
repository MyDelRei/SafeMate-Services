"""Helpers for tests that need the real test database (SML_DB_TEST_NAME, default sml_test).

Connection settings come from ~/.safemate/sml.config (SML_DB_*). Without a password, or when
the database is down, those tests are skipped. They never touch the real `sml` database.
"""

import secrets
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import datetime

import psycopg
import pytest
from psycopg_pool import ConnectionPool

from app.core.config import Settings, config_file
from app.core.db import conninfo
from app.modules.auth.security import hash_password

TEST_PASSWORD = "correct-horse-" + secrets.token_hex(4)


def test_settings() -> Settings:
    s = Settings(_env_file=config_file())  # type: ignore[call-arg]  # fresh: not the cached app settings
    if not s.sml_db_test_name.endswith("_test"):
        raise RuntimeError("SML_DB_TEST_NAME must end with _test")
    return s


test_settings.__test__ = False  # type: ignore[attr-defined]  # a helper, not a test


def require_test_db() -> str:
    """libpq connection string of the test database, or skip."""
    s = test_settings()
    if s.sml_db_password is None:
        pytest.skip("SML_DB_PASSWORD not set")
    url = conninfo(s, s.sml_db_test_name)
    try:
        with psycopg.connect(url, connect_timeout=3) as conn:
            conn.execute("SELECT 1 FROM flyway_schema_history")
    except psycopg.Error:
        pytest.skip("test database not reachable / not migrated (docker compose up sml-migrate)")
    return url


@contextmanager
def open_test_pool() -> Iterator[ConnectionPool]:
    pool = ConnectionPool(require_test_db(), min_size=1, max_size=3, open=True)
    try:
        yield pool
    finally:
        pool.close()


@contextmanager
def temp_user(pool: ConnectionPool, password: str = TEST_PASSWORD, role: str = "service") -> Iterator[str]:
    """A throwaway user; it, its sessions and the events since it was created are deleted after."""
    username = f"test-{secrets.token_hex(6)}@svc.test"
    with pool.connection() as conn:
        uid, started = conn.execute(
            "INSERT INTO users (username, password_hash, role_id)"
            " SELECT %s, %s, id FROM roles WHERE name = %s RETURNING id::text, now()",
            (username, hash_password(password), role),
        ).fetchone()
    try:
        yield username
    finally:
        cleanup(pool, uid, started)


def cleanup(pool: ConnectionPool, user_id: str, since: datetime) -> None:
    with pool.connection() as conn:
        conn.execute("DELETE FROM auth_events WHERE user_id = %s OR occurred_at >= %s", (user_id, since))
        conn.execute("DELETE FROM users WHERE id = %s", (user_id,))  # sessions cascade
