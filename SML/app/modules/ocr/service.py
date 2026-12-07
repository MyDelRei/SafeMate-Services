"""OCR service: base64 → validated image → engine → text_processing → OcrData."""

import logging
import time
from typing import Any

from app.core.config import Settings, get_settings
from app.core.exceptions import AppError, ErrorCode
from app.modules.ocr.engine import OcrEngine
from app.modules.ocr.schemas import (
    Box,
    FileOut,
    LineOut,
    MessageOut,
    MetaImage,
    MetaOut,
    NoteOut,
    OcrData,
    OcrRequest,
    QualityOut,
    SignalsOut,
    UrlOut,
)
from app.modules.text_processing import service as text_processing
from app.modules.text_processing.types import InputLine, Part, ProcessedText, Rect
from app.utils.image import prepare_image

logger = logging.getLogger(__name__)


def _ms(start: float, end: float) -> int:
    return round((end - start) * 1000)


def _to_original(box: list[list[float]], scale: float) -> Box:
    """OCR ran on the (possibly upscaled) image; return coordinates in the uploaded image."""
    return [[round(x / scale), round(y / scale)] for x, y in box]


def _rect(box: Box) -> Rect:
    xs, ys = [p[0] for p in box], [p[1] for p in box]
    return (min(xs), min(ys), max(xs), max(ys))


def _input_lines(raw_lines: list[dict[str, Any]], scale: float) -> list[InputLine]:
    lines = []
    for i, ln in enumerate(raw_lines):
        texts, quads = ln.get("parts") or [], ln.get("quads") or []
        parts = (
            tuple(Part(t, _rect(_to_original(q, scale))) for t, q in zip(texts, quads, strict=True))
            if texts and len(texts) == len(quads)
            else ()
        )
        lines.append(
            InputLine(
                index=i,
                text=ln["text"],
                confidence=float(ln["rec_score"]),
                rect=_rect(_to_original(ln["box"], scale)),
                parts=parts,
                block=ln["block"],
            )
        )
    return lines


def _compact(p: ProcessedText, upscaled: bool, width: int, height: int, total_ms: int, model: str) -> OcrData:
    return OcrData(
        messages=[
            MessageOut(
                index=m.index,
                side=m.side,
                text=m.text,
                quote=m.quote,
                forwarded=True if m.forwarded else None,
                confidence=m.confidence,
            )
            for m in p.messages
        ],
        text_for_model=p.text_for_model,
        text_for_model_source=p.text_for_model_source,
        urls=[
            UrlOut(raw=u.raw, url=u.url, domain=u.domain, valid_tld=u.valid_tld, message_index=u.message_index)
            for u in p.urls
        ],
        files=[
            FileOut(
                name=f.name,
                extension=f.extension,
                double_extension=f.double_extension,
                name_truncated=f.name_truncated,
                size=f.size,
                message_index=f.message_index,
            )
            for f in p.files
        ],
        signals=SignalsOut(
            unknown_contact=p.signals.unknown_contact,
            forwarded=p.signals.forwarded,
            has_attachment=p.signals.has_attachment,
            has_url=p.signals.has_url,
        ),
        lang=p.lang,
        quality=QualityOut(
            avg_confidence=p.avg_confidence,
            dropped_lines=len(p.dropped),
            truncated=p.truncated,
            upscaled=upscaled,
        ),
        meta=MetaOut(image=MetaImage(width=width, height=height), total_ms=total_ms, model=model),
    )


def run_ocr(
    request: OcrRequest,
    engine: OcrEngine,
    detail: bool = False,
    settings: Settings | None = None,
) -> OcrData:
    s = settings or get_settings()

    t0 = time.perf_counter()
    image = prepare_image(request.req, s)
    t1 = time.perf_counter()
    raw: dict[str, Any] = engine.run(image.data)
    t2 = time.perf_counter()

    raw_lines: list[dict[str, Any]] = raw["lines"]
    if not raw_lines or not raw["text"].strip():
        raise AppError(ErrorCode.NO_TEXT_FOUND)

    lines = _input_lines(raw_lines, image.scale)
    processed = text_processing.process(lines, image.width, image.height)
    t3 = time.perf_counter()

    info = engine.info
    data = _compact(
        processed,
        upscaled=image.upscaled,
        width=image.width,
        height=image.height,
        total_ms=_ms(t0, t3),
        model=f"{info['name']} {info['version']} / {info['weights'][:8]}",
    )
    if detail:
        data.raw_text = raw["text"]
        data.lines = [
            LineOut(
                text=ln["text"],
                confidence=round(float(ln["rec_score"]), 3),
                box=_to_original(ln["box"], image.scale),
                block=ln["block"],
            )
            for ln in raw_lines
        ]
        data.removed_lines = [NoteOut(text=n.text, reason=n.reason) for n in processed.removed]
        data.dropped_lines = [NoteOut(text=n.text, reason=n.reason) for n in processed.dropped]

    logger.info(
        "ocr done",
        extra={
            "source": request.source,
            "detail": detail,
            "image_bytes": image.size_bytes,
            "image_w": image.width,
            "image_h": image.height,
            "upscaled": image.upscaled,
            "ocr_lines": len(raw_lines),
            "messages": len(processed.messages),
            "urls": len(processed.urls),
            "files": len(processed.files),
            "is_chat": processed.is_chat,
            "dropped": len(processed.dropped),
            "decode_ms": _ms(t0, t1),
            "ocr_ms": _ms(t1, t2),
            "process_ms": _ms(t2, t3),
            "total_ms": _ms(t0, t3),
        },
    )
    return data
