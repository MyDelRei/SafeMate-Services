import re
import unicodedata

_SPACES_RE = re.compile(r"[ \t ]+")
_TRUNCATION_RE = re.compile(r"\.{2,}|…")


def normalize_text(text: str) -> str:
    """NFC (Khmer has several code-point orders for the same text) + collapse spaces."""
    return _SPACES_RE.sub(" ", unicodedata.normalize("NFC", text)).strip()


def ui_key(text: str) -> str:
    """Lowercase key for UI-phrase lookups: no surrounding punctuation, single spaces."""
    return normalize_text(text).lower().strip(" .,:;!?·•-–—|()[]")


def is_truncated(text: str) -> bool:
    """P8: '...', '..' or '…' — text cut off by the app."""
    return bool(_TRUNCATION_RE.search(text))


def meaningful_chars(text: str) -> int:
    """Letters, digits and combining marks (Khmer vowels/signs are marks)."""
    return sum(1 for c in text if unicodedata.category(c)[0] in "LNM")
