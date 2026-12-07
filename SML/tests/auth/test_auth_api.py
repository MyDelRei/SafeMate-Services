"""Auth flow over HTTP against the real test database (sml_test). Fake OCR engine, no model."""

import logging
from collections.abc import Iterator
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta

import httpx
import pytest
from fastapi.testclient import TestClient
from psycopg_pool import ConnectionPool

from app.main import create_app
from app.modules.auth.dependencies import get_principal
from app.modules.auth.schemas import Principal
from app.modules.auth.security import token_hash
from app.modules.ocr.dependencies import get_ocr_engine
from tests.dbtest import TEST_PASSWORD, open_test_pool, temp_user
from tests.ocr.fakes import FakeEngine, png_b64

TOKEN_URL = "/api/v1/auth/token"
OCR_URL = "/api/v1/ocr"
OCR_BODY = {"type": "img", "req": png_b64(), "source": "web"}


@dataclass
class Env:
    client: TestClient
    pool: ConnectionPool
    username: str

    def login(self, username: str | None = None, password: str = TEST_PASSWORD) -> httpx.Response:
        return self.client.post(TOKEN_URL, json={"username": username or self.username, "password": password})

    def token(self) -> str:
        resp = self.login()
        assert resp.status_code == 200, resp.json()
        return resp.json()["data"]["accessToken"]

    def ocr(self, token: str | None, scheme: str = "Bearer") -> httpx.Response:
        headers = {"Authorization": f"{scheme} {token}"} if token is not None else {}
        return self.client.post(OCR_URL, json=OCR_BODY, headers=headers)

    def idle(self, token: str, seconds: int) -> None:
        """Pretend the last request on this token was `seconds` ago."""
        with self.pool.connection() as conn:
            conn.execute(
                "UPDATE sessions SET last_activity_at = now() - make_interval(secs => %s) WHERE token_hash = %s",
                (seconds, token_hash(token)),
            )

    def session_row(self, token: str) -> tuple:
        with self.pool.connection() as conn:
            return conn.execute(
                "SELECT revoked_at IS NOT NULL, revoke_reason, request_count,"
                " extract(epoch FROM now() - last_activity_at) FROM sessions WHERE token_hash = %s",
                (token_hash(token),),
            ).fetchone()

    def events(self) -> list[tuple[str, str | None]]:
        with self.pool.connection() as conn:
            return conn.execute(
                "SELECT e.event_type, e.detail FROM auth_events e JOIN users u ON u.id = e.user_id"
                " WHERE lower(u.username) = lower(%s) ORDER BY e.id",
                (self.username,),
            ).fetchall()


@pytest.fixture(scope="module")
def pool() -> Iterator[ConnectionPool]:
    with open_test_pool() as p:
        yield p


@pytest.fixture
def env(pool: ConnectionPool) -> Iterator[Env]:
    app = create_app()
    app.state.db_pool = pool  # no lifespan: no model, test database
    app.dependency_overrides[get_ocr_engine] = lambda: FakeEngine()
    with temp_user(pool) as username:
        yield Env(TestClient(app, raise_server_exceptions=False), pool, username)


def assert_error(resp: httpx.Response, status: int, code: str) -> None:
    assert resp.status_code == status, resp.json()
    body = resp.json()
    assert body["status"] == -1 and body["response_code"] == code
    assert set(body) == {"status", "ref_id", "message", "response_code"}


# ---------- login ----------


def test_login_success_shape(env: Env) -> None:
    resp = env.login()
    assert resp.status_code == 200
    out = resp.json()
    assert out["status"] == 0 and set(out) == {"status", "ref_id", "data"}
    data = out["data"]
    assert set(data) == {"accessToken", "tokenType", "idleTimeoutSeconds", "expiresAt"}
    assert data["tokenType"] == "Bearer"
    assert data["accessToken"].startswith("sml_")
    assert data["idleTimeoutSeconds"] == 300
    expires = datetime.fromisoformat(data["expiresAt"])
    assert timedelta(seconds=290) < expires - datetime.now(UTC) <= timedelta(seconds=301)
    assert env.events() == [("login_success", None)]


def test_username_case_insensitive(env: Env) -> None:
    assert env.login(env.username.upper()).status_code == 200


def test_wrong_password(env: Env) -> None:
    resp = env.login(password="wrong-password")
    assert_error(resp, 401, "INVALID_CREDENTIALS")
    assert resp.headers["www-authenticate"].startswith("Bearer")
    assert env.events() == [("login_failed", "bad_password")]


def test_unknown_user_same_error(env: Env) -> None:
    assert_error(env.login("nobody@svc.test"), 401, "INVALID_CREDENTIALS")


@pytest.mark.parametrize("payload", [{}, {"username": "ab", "password": "x"}, {"username": "abc@x.y", "password": ""}])
def test_login_validation(env: Env, payload: dict) -> None:
    resp = env.client.post(TOKEN_URL, json=payload)
    assert_error(resp, 400, "INVALID_REQUEST")


def test_lockout_after_5_failures(env: Env) -> None:
    for _ in range(4):
        assert_error(env.login(password="nope-nope"), 401, "INVALID_CREDENTIALS")
    assert_error(env.login(password="nope-nope"), 423, "ACCOUNT_LOCKED")  # 5th locks
    assert_error(env.login(), 423, "ACCOUNT_LOCKED")  # even the right password
    kinds = [e[0] for e in env.events()]
    assert kinds == ["login_failed"] * 4 + ["login_locked", "login_locked"]


def test_success_resets_failure_count(env: Env) -> None:
    for _ in range(4):
        env.login(password="nope-nope")
    env.token()
    for _ in range(4):
        assert_error(env.login(password="nope-nope"), 401, "INVALID_CREDENTIALS")  # counter restarted


# ---------- protected endpoint ----------


def test_ocr_requires_token(env: Env) -> None:
    resp = env.ocr(None)
    assert_error(resp, 401, "UNAUTHORIZED")
    assert resp.headers["www-authenticate"].startswith("Bearer")


@pytest.mark.parametrize(("token", "scheme"), [("sml_" + "x" * 43, "Bearer"), ("garbage", "Bearer"), ("abc", "Basic")])
def test_ocr_rejects_bad_token(env: Env, token: str, scheme: str) -> None:
    assert_error(env.ocr(token, scheme), 401, "UNAUTHORIZED")


def test_ocr_with_token(env: Env) -> None:
    token = env.token()
    resp = env.ocr(token)
    assert resp.status_code == 200
    assert resp.json()["data"]["messages"]
    revoked, _, count, _ = env.session_row(token)
    assert not revoked and count == 1


def test_bad_request_still_needs_token_first(env: Env) -> None:
    resp = env.client.post(OCR_URL, json={})
    assert resp.status_code in (400, 401)  # FastAPI validates the body before dependencies
    resp = env.client.post(OCR_URL, json=OCR_BODY)
    assert_error(resp, 401, "UNAUTHORIZED")


# ---------- 5-minute idle timeout ----------


def test_activity_restarts_idle_timer(env: Env) -> None:
    token = env.token()
    env.idle(token, 290)  # 4 min 50 s idle: still valid
    assert env.ocr(token).status_code == 200
    *_, idle_s = env.session_row(token)
    assert idle_s < 5  # timer restarted
    env.idle(token, 290)
    assert env.ocr(token).status_code == 200


def test_expires_after_5_minutes_idle(env: Env) -> None:
    token = env.token()
    env.idle(token, 301)
    assert_error(env.ocr(token), 401, "TOKEN_EXPIRED")
    assert env.session_row(token)[:2] == (True, "idle_timeout")
    assert_error(env.ocr(token), 401, "TOKEN_EXPIRED")  # stays expired
    assert ("session_expired", None) in env.events()
    new = env.token()  # a new login works
    assert env.ocr(new).status_code == 200


def test_session_endpoint(env: Env) -> None:
    token = env.token()
    resp = env.client.get("/api/v1/auth/session", headers={"Authorization": f"Bearer {token}"})
    assert resp.status_code == 200
    data = resp.json()["data"]
    assert data["username"] == env.username
    assert data["role"] == "service"
    assert data["permissions"] == ["ocr:run"]
    assert data["idleTimeoutSeconds"] == 300


def test_logout(env: Env) -> None:
    token = env.token()
    resp = env.client.post("/api/v1/auth/logout", headers={"Authorization": f"Bearer {token}"})
    assert resp.status_code == 200 and resp.json()["data"] == {"revoked": True}
    assert_error(env.ocr(token), 401, "UNAUTHORIZED")
    assert env.session_row(token)[:2] == (True, "logout")


def test_two_sessions_are_independent(env: Env) -> None:
    a, b = env.token(), env.token()
    env.client.post("/api/v1/auth/logout", headers={"Authorization": f"Bearer {a}"})
    assert env.ocr(b).status_code == 200


def test_disabled_user(env: Env) -> None:
    token = env.token()
    with env.pool.connection() as conn:
        conn.execute("UPDATE users SET is_active = false WHERE lower(username) = lower(%s)", (env.username,))
    assert_error(env.ocr(token), 401, "UNAUTHORIZED")
    assert env.session_row(token)[:2] == (True, "user_disabled")
    assert_error(env.login(), 401, "INVALID_CREDENTIALS")


# ---------- authorization ----------


def test_missing_permission_is_forbidden(env: Env) -> None:
    token = env.token()
    with env.pool.connection() as conn:
        uid, sid = conn.execute(
            "SELECT user_id::text, id::text FROM sessions WHERE token_hash = %s", (token_hash(token),)
        ).fetchone()
    no_perms = Principal(uid, env.username, "service", frozenset(), sid, datetime.now(UTC), 300)
    env.client.app.dependency_overrides[get_principal] = lambda: no_perms
    assert_error(env.ocr(token), 403, "FORBIDDEN")
    assert ("access_denied", "ocr:run") in env.events()


# ---------- secrets never stored or logged ----------


def test_no_secrets_in_db_or_logs(env: Env, caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    token = env.token()
    env.login(password="wrong-password")
    env.ocr(token)
    with env.pool.connection() as conn:
        dump = str(conn.execute("SELECT s.*, u.* FROM sessions s JOIN users u ON u.id = s.user_id").fetchall())
        dump += str(conn.execute("SELECT * FROM auth_events").fetchall())
    logs = caplog.text + str([r.__dict__ for r in caplog.records])
    for secret in (token, TEST_PASSWORD, "wrong-password"):
        assert secret not in dump
        assert secret not in logs
