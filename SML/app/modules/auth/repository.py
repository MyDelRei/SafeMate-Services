"""All auth SQL. Only this file (and core/db.py) talks to PostgreSQL.

Methods return plain data and never raise AppError, so a write (failed-login counter,
audit event, session revoke) is committed before the service raises the HTTP error.
Times come from the database clock (`now()`), so app and DB clocks can't disagree.
"""

from dataclasses import dataclass
from datetime import datetime
from enum import StrEnum
from typing import Any

from psycopg import Connection
from psycopg_pool import ConnectionPool


@dataclass(frozen=True, slots=True)
class ClientCtx:
    ref_id: str
    ip: str | None
    user_agent: str | None


@dataclass(frozen=True, slots=True)
class UserRow:
    id: str
    username: str
    password_hash: str
    is_active: bool
    locked: bool


@dataclass(frozen=True, slots=True)
class SessionRow:
    session_id: str
    user_id: str
    username: str
    role: str
    permissions: tuple[str, ...]
    expires_at: datetime
    idle_timeout_seconds: int


class SessionState(StrEnum):
    UNKNOWN = "unknown"
    EXPIRED = "expired"
    REVOKED = "revoked"


def _event(
    conn: Connection[Any],
    event_type: str,
    ctx: ClientCtx,
    user_id: str | None = None,
    session_id: str | None = None,
    detail: str | None = None,
) -> None:
    conn.execute(
        "INSERT INTO auth_events (event_type, user_id, session_id, ref_id, client_ip, detail)"
        " VALUES (%s, %s, %s, %s, %s, %s)",
        (event_type, user_id, session_id, ctx.ref_id, ctx.ip, detail),
    )


class AuthRepository:
    def __init__(self, pool: ConnectionPool) -> None:
        self._pool = pool

    # ---------- login ----------

    def find_user(self, username: str) -> UserRow | None:
        with self._pool.connection() as conn:
            row = conn.execute(
                "SELECT id::text, username, password_hash, is_active, coalesce(locked_until > now(), false)"
                " FROM users WHERE lower(username) = lower(%s)",
                (username,),
            ).fetchone()
        return UserRow(*row) if row else None

    def log_event(
        self,
        event_type: str,
        ctx: ClientCtx,
        user_id: str | None = None,
        session_id: str | None = None,
        detail: str | None = None,
    ) -> None:
        with self._pool.connection() as conn:
            _event(conn, event_type, ctx, user_id, session_id, detail)

    def record_failed_login(self, user_id: str, max_failed: int, lockout_minutes: int, ctx: ClientCtx) -> bool:
        """Count a wrong password; lock the account after `max_failed` in a row.
        Returns True if this attempt locked the account."""
        with self._pool.connection() as conn:
            row = conn.execute(
                "UPDATE users SET"
                "  locked_until = CASE WHEN failed_login_count + 1 >= %(max)s"
                "                 THEN now() + make_interval(mins => %(mins)s) ELSE locked_until END,"
                "  failed_login_count = CASE WHEN failed_login_count + 1 >= %(max)s"
                "                       THEN 0 ELSE failed_login_count + 1 END,"
                "  updated_at = now()"
                " WHERE id = %(id)s RETURNING coalesce(locked_until > now(), false)",
                {"max": max_failed, "mins": lockout_minutes, "id": user_id},
            ).fetchone()
            locked = bool(row and row[0])
            _event(conn, "login_locked" if locked else "login_failed", ctx, user_id, detail="bad_password")
        return locked

    def create_session(
        self, user_id: str, token_hash: bytes, idle_timeout_seconds: int, ctx: ClientCtx
    ) -> tuple[str, datetime]:
        """Successful login: reset the failure counter and store a new session.
        Returns (session_id, expires_at)."""
        with self._pool.connection() as conn:
            conn.execute(
                "UPDATE users SET failed_login_count = 0, locked_until = NULL, last_login_at = now(),"
                " updated_at = now() WHERE id = %s",
                (user_id,),
            )
            row = conn.execute(
                "INSERT INTO sessions (user_id, token_hash, idle_timeout_seconds, client_ip, user_agent)"
                " VALUES (%s, %s, %s, %s, %s)"
                " RETURNING id::text, last_activity_at + make_interval(secs => idle_timeout_seconds)",
                (user_id, token_hash, idle_timeout_seconds, ctx.ip, ctx.user_agent),
            ).fetchone()
            assert row is not None
            _event(conn, "login_success", ctx, user_id, row[0])
        return row[0], row[1]

    # ---------- every authenticated request ----------

    def touch_session(self, token_hash: bytes) -> SessionRow | None:
        """If the session is alive (not revoked, not idle too long, user active), move its
        last activity to now and return it with the user's permissions. Otherwise None."""
        with self._pool.connection() as conn:
            row = conn.execute(
                "UPDATE sessions s SET last_activity_at = now(), request_count = s.request_count + 1"
                " FROM users u JOIN roles r ON r.id = u.role_id"
                " WHERE s.token_hash = %s AND s.user_id = u.id AND u.is_active"
                "   AND s.revoked_at IS NULL"
                "   AND s.last_activity_at + make_interval(secs => s.idle_timeout_seconds) > now()"
                " RETURNING s.id::text, u.id::text, u.username, r.name,"
                "   ARRAY(SELECT p.code FROM role_permissions rp JOIN permissions p ON p.id = rp.permission_id"
                "         WHERE rp.role_id = r.id ORDER BY p.code),"
                "   now() + make_interval(secs => s.idle_timeout_seconds), s.idle_timeout_seconds",
                (token_hash,),
            ).fetchone()
        if row is None:
            return None
        sid, uid, username, role, perms, expires_at, idle = row
        return SessionRow(sid, uid, username, role, tuple(perms), expires_at, idle)

    def close_dead_session(self, token_hash: bytes, ctx: ClientCtx) -> SessionState:
        """Called after touch_session() returned None: say why, and mark an idle session as
        revoked ('idle_timeout') the first time it is seen, with a session_expired event."""
        with self._pool.connection() as conn:
            row = conn.execute(
                "SELECT s.id::text, s.user_id::text, s.revoke_reason, u.is_active"
                " FROM sessions s JOIN users u ON u.id = s.user_id"
                " WHERE s.token_hash = %s FOR UPDATE OF s",
                (token_hash,),
            ).fetchone()
            if row is None:
                return SessionState.UNKNOWN
            sid, uid, reason, active = row
            if reason is not None:
                return SessionState.EXPIRED if reason == "idle_timeout" else SessionState.REVOKED
            new_reason = "idle_timeout" if active else "user_disabled"
            conn.execute(
                "UPDATE sessions SET revoked_at = now(), revoke_reason = %s WHERE id = %s",
                (new_reason, sid),
            )
            if active:
                _event(conn, "session_expired", ctx, uid, sid)
                return SessionState.EXPIRED
            return SessionState.REVOKED

    def revoke_session(self, session_id: str, user_id: str, ctx: ClientCtx) -> bool:
        with self._pool.connection() as conn:
            row = conn.execute(
                "UPDATE sessions SET revoked_at = now(), revoke_reason = 'logout'"
                " WHERE id = %s AND revoked_at IS NULL RETURNING id",
                (session_id,),
            ).fetchone()
            if row:
                _event(conn, "logout", ctx, user_id, session_id)
        return row is not None
