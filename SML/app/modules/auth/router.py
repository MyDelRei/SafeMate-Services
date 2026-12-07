from typing import Annotated, Any

from fastapi import APIRouter, Depends

from app.core.error_handlers import ErrorResponse
from app.modules.auth.dependencies import get_auth_service, get_client_ctx, get_principal
from app.modules.auth.repository import ClientCtx
from app.modules.auth.schemas import LogoutResponse, Principal, SessionResponse, TokenRequest, TokenResponse
from app.modules.auth.service import AuthService

router = APIRouter(prefix="/api/v1/auth", tags=["auth"])


def _errors(*codes: int) -> dict[int | str, dict[str, Any]]:
    return {code: {"model": ErrorResponse} for code in codes}


Service = Annotated[AuthService, Depends(get_auth_service)]
Ctx = Annotated[ClientCtx, Depends(get_client_ctx)]
CurrentUser = Annotated[Principal, Depends(get_principal)]


@router.post("/token", response_model=TokenResponse, responses=_errors(400, 401, 423, 500))
def token(body: TokenRequest, service: Service, ctx: Ctx) -> TokenResponse:
    """Username + password → bearer token. Public (the only endpoint besides /health)."""
    return TokenResponse(ref_id=ctx.ref_id, data=service.login(body.username, body.password, ctx))


@router.get("/session", response_model=SessionResponse, responses=_errors(401, 500))
def session(principal: CurrentUser, service: Service, ctx: Ctx) -> SessionResponse:
    """Who am I + when the session expires. Counts as activity."""
    return SessionResponse(ref_id=ctx.ref_id, data=service.session_info(principal))


@router.post("/logout", response_model=LogoutResponse, responses=_errors(401, 500))
def logout(principal: CurrentUser, service: Service, ctx: Ctx) -> LogoutResponse:
    """Revoke the current token now."""
    return LogoutResponse(ref_id=ctx.ref_id, data=service.logout(principal, ctx))
