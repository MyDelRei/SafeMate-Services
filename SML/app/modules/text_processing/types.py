"""Data types for text_processing. Plain dataclasses: no Pydantic, no I/O.

Coordinates are pixels of the ORIGINAL uploaded image: (x0, y0, x1, y1).
"""

from dataclasses import dataclass, field
from typing import Literal

Side = Literal["incoming", "outgoing", "unknown"]
Lang = Literal["en", "kh", "mixed"]
Rect = tuple[int, int, int, int]


@dataclass(frozen=True, slots=True)
class Part:
    """One horizontally separate piece of an OCR line (anaksor "parts")."""

    text: str
    rect: Rect


@dataclass(frozen=True, slots=True)
class InputLine:
    index: int
    text: str
    confidence: float
    rect: Rect
    parts: tuple[Part, ...]
    block: int = 0


@dataclass(frozen=True, slots=True)
class TextConfig:
    """Layout heuristics. Ratios are relative to image width/height or the median line height."""

    edge_ratio: float = 0.04  # short fragments this close to the left/right edge are junk
    short_max_chars: int = 3  # "short" fragment = at most this many letters/digits
    badge_max_digits: int = 3  # a number alone with at most this many digits = unread badge
    junk_min_confidence: float = 0.65  # short fragments below this confidence are junk
    header_zone: float = 0.25  # "last seen…" only counts as a chat header in the top 25 %
    composer_zone: float = 0.80  # "Message…" only counts as the input bar in the bottom 20 %
    gap_factor: float = 2.0  # vertical gap > 2 × line height starts a new message
    quote_gap_factor: float = 1.3  # gap inside a bubble that separates a reply quote from the reply
    side_margin: float = 0.05  # left/right margins must differ by 5 % of width to decide a side
    kh_min_ratio: float = 0.8  # Khmer share of letters ≥ this → "kh"
    en_max_ratio: float = 0.2  # Khmer share ≤ this → "en", between → "mixed"


@dataclass(frozen=True, slots=True)
class LineNote:
    """A line (or part of one) that was removed (UI) or dropped (junk), with the reason."""

    text: str
    reason: str
    line: int


@dataclass(slots=True)
class UrlItem:
    raw: str
    url: str
    domain: str
    valid_tld: bool
    message_index: int | None = None


@dataclass(slots=True)
class FileItem:
    name: str
    extension: str
    double_extension: bool
    name_truncated: bool
    size: str | None = None
    message_index: int | None = None


@dataclass(slots=True)
class Message:
    index: int
    side: Side
    text: str
    confidence: float
    quote: str | None = None
    forwarded: bool = False


@dataclass(slots=True)
class Signals:
    unknown_contact: bool = False
    forwarded: bool = False
    has_attachment: bool = False
    has_url: bool = False


@dataclass(slots=True)
class ProcessedText:
    messages: list[Message]
    text_for_model: str
    text_for_model_source: Literal["incoming", "all"]
    urls: list[UrlItem]
    files: list[FileItem]
    signals: Signals
    lang: Lang | None
    truncated: bool
    avg_confidence: float
    is_chat: bool
    removed: list[LineNote] = field(default_factory=list)
    dropped: list[LineNote] = field(default_factory=list)
