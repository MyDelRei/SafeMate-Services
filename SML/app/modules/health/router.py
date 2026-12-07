"""GET /health: Docker HEALTHCHECK and SMD readiness (CLAUDE.md §10). Public, no token.

No image, no OCR run: reports whether the model loaded at startup and the database answers.
"""

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from app.core.db import db_ok

router = APIRouter(tags=["health"])


@router.get("/health")
def health(request: Request) -> JSONResponse:
    engine = getattr(request.app.state, "ocr_engine", None)
    if engine is None:
        return JSONResponse(status_code=503, content={"status": "loading", "model": None, "db": None})
    db = "ok" if db_ok(getattr(request.app.state, "db_pool", None)) else "down"
    return JSONResponse(
        status_code=200 if db == "ok" else 503,
        content={"status": "ok" if db == "ok" else "degraded", "model": engine.info, "db": db},
    )
