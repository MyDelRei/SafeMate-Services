from fastapi import Request

from app.core.exceptions import AppError, ErrorCode
from app.core.logging_config import get_ref_id, new_ref_id
from app.modules.ocr.engine import OcrEngine


def get_ocr_engine(request: Request) -> OcrEngine:
    """The single engine loaded in main.py's lifespan."""
    engine = getattr(request.app.state, "ocr_engine", None)
    if engine is None:
        raise AppError(ErrorCode.INTERNAL_ERROR, "OCR model not loaded")
    return engine


def get_request_ref_id(request: Request) -> str:
    return getattr(request.state, "ref_id", None) or get_ref_id() or new_ref_id()
