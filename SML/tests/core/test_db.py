"""Startup checks of the connection pool (fail fast, no secrets in the error)."""

import pytest

from app.core.config import Settings
from app.core.db import conninfo, create_pool, db_ok
from tests.dbtest import require_test_db, test_settings


def settings(**kwargs: object) -> Settings:
    return Settings(_env_file=None, sml_db_connect_timeout_s=2, **kwargs)  # type: ignore[call-arg]


def test_missing_password() -> None:
    with pytest.raises(RuntimeError, match="SML_DB_PASSWORD is not set"):
        create_pool(settings())


def test_conninfo_from_parts() -> None:
    info = conninfo(settings(sml_db_host="db", sml_db_port=6543, sml_db_password="pw"), "other")
    assert {"host=db", "port=6543", "dbname=other", "user=sml_app", "password=pw"} <= set(info.split())


def test_unreachable_database_hides_credentials() -> None:
    s = settings(sml_db_host="127.0.0.1", sml_db_port=1, sml_db_user="someone", sml_db_password="s3cret-pw")
    with pytest.raises(RuntimeError, match="database not reachable") as err:
        create_pool(s)
    assert "s3cret-pw" not in str(err.value) and "someone" not in str(err.value)


def test_not_migrated_database() -> None:
    require_test_db()
    with pytest.raises(RuntimeError, match="migration V2 not applied"):
        create_pool(test_settings(), "postgres")  # reachable, no flyway_schema_history


def test_test_database_ok() -> None:
    require_test_db()
    s = test_settings()
    pool = create_pool(s, s.sml_db_test_name)
    try:
        assert db_ok(pool)
    finally:
        pool.close()
    assert db_ok(None) is False
