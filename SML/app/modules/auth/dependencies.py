"""FastAPI dependencies for auth.

Protect a router in main.py:
    app.include_router(router, dependencies=[Depends(require_permission("ocr:run"))])
"""

import ipaddress
from collections.abc import Callable
from typing import Annotated

from fastapi import Depends, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.core.exceptions import AppError, ErrorCode
from app.core.logging_config import get_ref_id, new_ref_id
from app.modules.auth.repository import AuthRepository, ClientCtx
from app.modules.auth.schemas import Principal
from app.modules.auth.security import looks_like_token
from app.modules.auth.service import AuthService, unauthorized

# auto_error=False: a missing header becomes our UNAUTHORIZED error, not FastAPI's default.
bearer = HTTPBearer(auto_error=False, description="Token from POST /api/v1/auth/token")


def get_auth_service(request: Request) -> AuthService:
    pool = getattr(request.app.state, "db_pool", None)
    if pool is None:
        raise AppError(ErrorCode.INTERNAL_ERROR, "Database not connected")
    return AuthService(AuthRepository(pool))


def get_client_ctx(request: Request) -> ClientCtx:
    ip = request.client.host if request.client else None
    try:
        ip = str(ipaddress.ip_address(ip)) if ip else None
    except ValueError:
        ip = None  # e.g. "testclient"
    ua = request.headers.get("user-agent")
    return ClientCtx(
        ref_id=getattr(request.state, "ref_id", None) or get_ref_id() or new_ref_id(),
        ip=ip,
        user_agent=ua[:256] if ua else None,
    )


def get_principal(
    request: Request,
    creds: Annotated[HTTPAuthorizationCredentials | None, Depends(bearer)],
) -> Principal:
    """Every protected request: `Authorization: Bearer <token>` → Principal (restarts the idle timer)."""
    token = creds.credentials if creds is not None else None
    if not token or not looks_like_token(token):
        raise unauthorized()  # no database round trip for an obviously bad header
    principal = get_auth_service(request).authenticate(token, get_client_ctx(request))
    request.state.principal = principal
    return principal


def require_permission(permission: str) -> Callable[..., Principal]:
    def dependency(request: Request, principal: Annotated[Principal, Depends(get_principal)]) -> Principal:
        if permission not in principal.permissions:
            get_auth_service(request).authorize(principal, permission, get_client_ctx(request))
        return principal

    dependency.required_permission = permission  # type: ignore[attr-defined]  # read by tests
    return dependency
