"""Auth service (Claude.md §12): login → token, token → Principal, permission check, logout.

Logs carry ids, codes and counts only — never the username, password or token.
"""

import logging

from app.core.config import Settings, get_settings
from app.core.exceptions import AppError, ErrorCode
from app.modules.auth.repository import AuthRepository, ClientCtx, SessionState
from app.modules.auth.schemas import LogoutData, Principal, SessionData, TokenData
from app.modules.auth.security import dummy_hash, looks_like_token, new_token, token_hash, verify_password

logger = logging.getLogger(__name__)

_BEARER_CHALLENGE = {"WWW-Authenticate": 'Bearer realm="sml"'}


def unauthorized(code: ErrorCode = ErrorCode.UNAUTHORIZED) -> AppError:
    return AppError(code, headers=_BEARER_CHALLENGE)


class AuthService:
    def __init__(self, repo: AuthRepository, settings: Settings | None = None) -> None:
        self.repo = repo
        self.s = settings or get_settings()

    def login(self, username: str, password: str, ctx: ClientCtx) -> TokenData:
        user = self.repo.find_user(username)
        if user is None:
            verify_password(password, dummy_hash())  # same cost as a real check
            self.repo.log_event("login_failed", ctx, detail="unknown_user")
            logger.warning("login failed", extra={"reason": "unknown_user"})
            raise unauthorized(ErrorCode.INVALID_CREDENTIALS)
        if user.locked:
            self.repo.log_event("login_locked", ctx, user.id, detail="locked")
            logger.warning("login failed", extra={"reason": "locked", "user_id": user.id})
            raise AppError(ErrorCode.ACCOUNT_LOCKED)
        if not verify_password(password, user.password_hash):
            locked = self.repo.record_failed_login(
                user.id, self.s.auth_max_failed_logins, self.s.auth_lockout_minutes, ctx
            )
            logger.warning("login failed", extra={"reason": "bad_password", "user_id": user.id, "locked": locked})
            raise AppError(ErrorCode.ACCOUNT_LOCKED) if locked else unauthorized(ErrorCode.INVALID_CREDENTIALS)
        if not user.is_active:
            self.repo.log_event("login_failed", ctx, user.id, detail="disabled")
            logger.warning("login failed", extra={"reason": "disabled", "user_id": user.id})
            raise unauthorized(ErrorCode.INVALID_CREDENTIALS)

        token = new_token()
        session_id, expires_at = self.repo.create_session(
            user.id, token_hash(token), self.s.auth_idle_timeout_seconds, ctx
        )
        logger.info("login ok", extra={"user_id": user.id, "session_id": session_id})
        return TokenData(
            access_token=token, idle_timeout_seconds=self.s.auth_idle_timeout_seconds, expires_at=expires_at
        )

    def authenticate(self, token: str | None, ctx: ClientCtx) -> Principal:
        """Valid token → Principal, and the session's idle timer restarts."""
        if not token or not looks_like_token(token):
            raise unauthorized()
        h = token_hash(token)
        row = self.repo.touch_session(h)
        if row is None:
            state = self.repo.close_dead_session(h, ctx)
            logger.warning("token rejected", extra={"reason": state})
            raise unauthorized(ErrorCode.TOKEN_EXPIRED if state is SessionState.EXPIRED else ErrorCode.UNAUTHORIZED)
        return Principal(
            user_id=row.user_id,
            username=row.username,
            role=row.role,
            permissions=frozenset(row.permissions),
            session_id=row.session_id,
            expires_at=row.expires_at,
            idle_timeout_seconds=row.idle_timeout_seconds,
        )

    def authorize(self, principal: Principal, permission: str, ctx: ClientCtx) -> None:
        if permission in principal.permissions:
            return
        self.repo.log_event("access_denied", ctx, principal.user_id, principal.session_id, detail=permission)
        logger.warning("access denied", extra={"user_id": principal.user_id, "permission": permission})
        raise AppError(ErrorCode.FORBIDDEN)

    def session_info(self, principal: Principal) -> SessionData:
        return SessionData(
            username=principal.username,
            role=principal.role,
            permissions=sorted(principal.permissions),
            session_id=principal.session_id,
            idle_timeout_seconds=principal.idle_timeout_seconds,
            expires_at=principal.expires_at,
        )

    def logout(self, principal: Principal, ctx: ClientCtx) -> LogoutData:
        revoked = self.repo.revoke_session(principal.session_id, principal.user_id, ctx)
        logger.info("logout", extra={"user_id": principal.user_id, "session_id": principal.session_id})
        return LogoutData(revoked=revoked)
