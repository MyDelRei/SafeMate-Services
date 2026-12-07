"""Request / response models for the OCR module (CLAUDE.md §5).

JSON is camelCase (alias), Python is snake_case. `ref_id` keeps its name in JSON.
Default response is compact; `?detail=true` adds rawText, lines, removedLines, droppedLines.
"""

from typing import Any, Literal

from pydantic import BaseModel, Field

from app.core.response import CamelModel

Point = list[int]  # [x, y]
Box = list[Point]  # 4 corners, clockwise from top-left, in ORIGINAL image pixels


def _is_none(value: Any) -> bool:
    return value is None


# ---------- request ----------


class OcrRequest(BaseModel):
    type: Literal["img"]
    req: str = Field(min_length=1, description="base64 image, raw or data:image/...;base64, URL")
    source: Literal["web", "mobile"]


# ---------- compact response ----------


class MessageOut(CamelModel):
    index: int
    side: Literal["incoming", "outgoing", "unknown"]
    text: str  # file cards appear as [FILE]; links stay as written
    quote: str | None = Field(default=None, exclude_if=_is_none)  # quoted text of a reply
    forwarded: bool | None = Field(default=None, exclude_if=_is_none)  # only present when true
    confidence: float


class UrlOut(CamelModel):
    raw: str
    url: str
    domain: str
    valid_tld: bool
    message_index: int | None


class FileOut(CamelModel):
    name: str
    extension: str
    double_extension: bool
    name_truncated: bool
    size: str | None
    message_index: int | None


class SignalsOut(CamelModel):
    unknown_contact: bool
    forwarded: bool
    has_attachment: bool
    has_url: bool


class QualityOut(CamelModel):
    avg_confidence: float
    dropped_lines: int
    truncated: bool
    upscaled: bool


class MetaImage(CamelModel):
    width: int  # original upload, after EXIF rotation
    height: int


class MetaOut(CamelModel):
    image: MetaImage
    total_ms: int
    model: str  # "anaksor-ocr 0.1.4 / 7b88e650"


# ---------- detail-only ----------


class LineOut(CamelModel):
    text: str
    confidence: float
    box: Box
    block: int


class NoteOut(CamelModel):
    text: str
    reason: str


class OcrData(CamelModel):
    messages: list[MessageOut]
    text_for_model: str  # incoming messages, links → [URL], files → [FILE]
    text_for_model_source: Literal["incoming", "all"]  # "all" when no incoming message was found
    urls: list[UrlOut]
    files: list[FileOut]
    signals: SignalsOut
    lang: Literal["en", "kh", "mixed"] | None
    quality: QualityOut
    meta: MetaOut
    # ?detail=true only
    raw_text: str | None = Field(default=None, exclude_if=_is_none)
    lines: list[LineOut] | None = Field(default=None, exclude_if=_is_none)
    removed_lines: list[NoteOut] | None = Field(default=None, exclude_if=_is_none)
    dropped_lines: list[NoteOut] | None = Field(default=None, exclude_if=_is_none)


class OcrSuccessResponse(BaseModel):
    status: Literal[0] = 0
    ref_id: str
    data: OcrData
