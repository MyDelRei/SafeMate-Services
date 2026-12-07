from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query

from app.core.error_handlers import ErrorResponse
from app.modules.ocr import service
from app.modules.ocr.dependencies import get_ocr_engine, get_request_ref_id
from app.modules.ocr.engine import OcrEngine
from app.modules.ocr.schemas import OcrRequest, OcrSuccessResponse

router = APIRouter(prefix="/api/v1", tags=["ocr"])

_ERRORS: dict[int | str, dict[str, Any]] = {code: {"model": ErrorResponse} for code in (400, 413, 415, 422, 500)}


# Sync `def`: FastAPI runs it in a worker thread, so OCR doesn't block the event loop.
@router.post("/ocr", response_model=OcrSuccessResponse, responses=_ERRORS)
def ocr(
    body: OcrRequest,
    engine: Annotated[OcrEngine, Depends(get_ocr_engine)],
    ref_id: Annotated[str, Depends(get_request_ref_id)],
    detail: Annotated[bool, Query(description="add rawText, lines (with boxes), removedLines, droppedLines")] = False,
) -> OcrSuccessResponse:
    return OcrSuccessResponse(ref_id=ref_id, data=service.run_ocr(body, engine, detail=detail))
