from collections.abc import Iterable

from app.modules.text_processing.types import Lang, TextConfig


def _is_khmer(c: str) -> bool:
    return "ក" <= c <= "៿" or "᧠" <= c <= "᧿"


def detect_language(texts: Iterable[str], cfg: TextConfig | None = None) -> Lang | None:
    """en | kh | mixed by share of Khmer vs Latin letters. None if there are no letters."""
    cfg = cfg or TextConfig()
    khmer = latin = 0
    for text in texts:
        for c in text:
            if _is_khmer(c):
                khmer += 1
            elif c.isascii() and c.isalpha():
                latin += 1
    total = khmer + latin
    if total == 0:
        return None
    ratio = khmer / total
    if ratio >= cfg.kh_min_ratio:
        return "kh"
    if ratio <= cfg.en_max_ratio:
        return "en"
    return "mixed"
