"""Junk filter: OCR fragments that are not text anyone wrote.

Examples from real screenshots: avatar letters ("C", "e"), unread badges ("43"),
cut-off fragments at the image edge ("wy"), icons read as symbols ("||").
"""

import re

from app.modules.text_processing.normalize import meaningful_chars
from app.modules.text_processing.types import Rect, TextConfig

_NON_WORD_RE = re.compile(r"\W")


def junk_reason(text: str, rect: Rect, confidence: float, image_width: int, cfg: TextConfig) -> str | None:
    """Reason the fragment is junk, or None if it should be kept."""
    n = meaningful_chars(text)
    if n == 0:
        return "no_text"  # symbols / emoji only
    if n == 1:
        return "single_char"
    compact = _NON_WORD_RE.sub("", text)
    if compact.isdigit() and len(compact) <= cfg.badge_max_digits:
        return "badge"
    if n <= cfg.short_max_chars:
        x0, _, x1, _ = rect
        edge = cfg.edge_ratio * image_width
        if x0 < edge or x1 > image_width - edge:
            return "edge_fragment"
        if confidence < cfg.junk_min_confidence:
            return "low_confidence"
    return None
