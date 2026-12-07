import logging
import time
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI

from app.core.config import get_settings
from app.core.db import create_pool
from app.core.error_handlers import register_error_handlers
from app.core.logging_config import RefIdMiddleware, setup_logging
from app.modules.auth.dependencies import require_permission
from app.modules.auth.router import router as auth_router
from app.modules.health.router import router as health_router
from app.modules.ocr.engine import OcrEngine
from app.modules.ocr.router import router as ocr_router

logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncIterator[None]:
    settings = get_settings()
    setup_logging(settings.log_level)
    t0 = time.perf_counter()
    # Database first: cheap, and auth can't work without it (fails fast, like missing weights).
    app.state.db_pool = create_pool(settings)
    logger.info("database connected", extra={"load_ms": round((time.perf_counter() - t0) * 1000)})
    try:
        t0 = time.perf_counter()
        app.state.ocr_engine = OcrEngine(settings)  # once per process (CLAUDE.md §4 rule 6)
        info = app.state.ocr_engine.info
        logger.info(
            "ocr engine loaded",
            extra={
                # not "name": that key is reserved by logging.LogRecord
                "model_name": info["name"],
                "model_version": info["version"],
                "model_weights": info["weights"],
                "device": info["device"],
                "load_ms": round((time.perf_counter() - t0) * 1000),
            },
        )
        yield
    finally:
        app.state.ocr_engine = None
        app.state.db_pool.close()  # also when the model fails to load
        app.state.db_pool = None


def create_app() -> FastAPI:
    app = FastAPI(title=get_settings().app_name, lifespan=lifespan)
    app.add_middleware(RefIdMiddleware)
    register_error_handlers(app)
    # Public: /health, /api/v1/auth/token, /docs. Everything else needs a bearer token
    # and a permission (Claude.md §12); tests/auth/test_routes_protected.py enforces this.
    app.include_router(auth_router)
    app.include_router(ocr_router, dependencies=[Depends(require_permission("ocr:run"))])
    app.include_router(health_router)
    return app


app = create_app()
