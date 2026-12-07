"""Turn every error into the standard error JSON (CLAUDE.md §5):

    { "status": -1, "ref_id": "uuid", "message": "...", "response_code": "..." }

Never returns a stack trace and never echoes request input.
"""

import logging

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from starlette.exceptions import HTTPException as StarletteHTTPException

from app.core.exceptions import AppError, ErrorCode
from app.core.logging_config import get_ref_id, new_ref_id

logger = logging.getLogger(__name__)

_MAX_VALIDATION_ERRORS = 5


class ErrorResponse(BaseModel):
    status: int = -1
    ref_id: str
    message: str
    response_code: ErrorCode


def _ref_id(request: Request) -> str:
    return getattr(request.state, "ref_id", None) or get_ref_id() or new_ref_id()


def _respond(
    request: Request, code: ErrorCode, message: str, http_status: int, headers: dict[str, str] | None = None
) -> JSONResponse:
    body = ErrorResponse(ref_id=_ref_id(request), message=message, response_code=code)
    return JSONResponse(status_code=http_status, content=body.model_dump(mode="json"), headers=headers)


async def app_error_handler(request: Request, exc: AppError) -> JSONResponse:
    logger.warning(
        "request failed",
        extra={"response_code": exc.code, "http_status": exc.http_status},
    )
    return _respond(request, exc.code, exc.message, exc.http_status, exc.headers)


async def validation_error_handler(request: Request, exc: RequestValidationError) -> JSONResponse:
    # Only field locations and pydantic's message: never the `input` value,
    # which could be the base64 image.
    parts = []
    for err in exc.errors()[:_MAX_VALIDATION_ERRORS]:
        loc = ".".join(str(p) for p in err.get("loc", ()) if p != "body") or "body"
        parts.append(f"{loc}: {err.get('msg', 'invalid')}")
    message = "Invalid request: " + "; ".join(parts)
    logger.warning(
        "request failed",
        extra={"response_code": ErrorCode.INVALID_REQUEST, "http_status": 400},
    )
    return _respond(request, ErrorCode.INVALID_REQUEST, message, 400)


async def http_error_handler(request: Request, exc: StarletteHTTPException) -> JSONResponse:
    # 404 / 405 etc. Keep the real HTTP status; there is no dedicated response_code.
    message = exc.detail if isinstance(exc.detail, str) else "Invalid request"
    logger.warning(
        "request failed",
        extra={"response_code": ErrorCode.INVALID_REQUEST, "http_status": exc.status_code},
    )
    return _respond(request, ErrorCode.INVALID_REQUEST, message, exc.status_code)


async def unhandled_error_handler(request: Request, exc: Exception) -> JSONResponse:
    logger.error(
        "unhandled error",
        exc_info=exc,
        extra={"response_code": ErrorCode.INTERNAL_ERROR, "http_status": 500},
    )
    return _respond(request, ErrorCode.INTERNAL_ERROR, "Internal error", 500)


def register_error_handlers(app: FastAPI) -> None:
    app.add_exception_handler(AppError, app_error_handler)  # type: ignore[arg-type]
    app.add_exception_handler(RequestValidationError, validation_error_handler)  # type: ignore[arg-type]
    app.add_exception_handler(StarletteHTTPException, http_error_handler)  # type: ignore[arg-type]
    app.add_exception_handler(Exception, unhandled_error_handler)
