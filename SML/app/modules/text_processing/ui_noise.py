"""P2: app UI text (timestamps, dates, separators, headers, nav bars) and the signals it carries.

Matching is per OCR part and whole-text only, so message text that merely
*contains* a UI word ("pay by December 6") is never removed.
"""

import re
from dataclasses import dataclass
from typing import Literal

from app.modules.text_processing.normalize import normalize_text, ui_key
from app.modules.text_processing.types import TextConfig

UiKind = Literal[
    "separator",  # Unread Messages, Today, dates
    "unknown_contact",  # Add to Contacts, Block, Report spam → signal
    "forwarded",  # Forwarded from … → starts a forwarded message
    "header_status",  # last seen recently, online → chat header (top of screen)
    "composer",  # Message…, Aa → input bar (bottom of screen)
    "nav",  # Facebook Home / Friends / Like / Share …
]

# ---------- time ----------

_TIME = r"\d{1,2}[:.]\d{2}(?:\s?[ap]\.?\s?m\.?)?(?:\s+(?:in the (?:morning|afternoon|evening)|at night))?"
_TICKS = r"(?:[✓✔√/\\~]{1,3}|vv)"
_TIME_PART_RE = re.compile(
    rf"^(?:edited\s+)?(?:{_TIME}|[ap]\.?m\.?)\s*(?P<ticks>{_TICKS})?$",
    re.IGNORECASE,
)
# Only stripped from the end of a part when read ticks follow: ticks never appear in typed text,
# so "call me at 9:30 PM" is left alone.
_TRAILING_TIME_TICKS_RE = re.compile(rf"^(?P<body>.*?\S)\s+{_TIME}\s*{_TICKS}$", re.IGNORECASE)


@dataclass(frozen=True, slots=True)
class TimeMatch:
    body: str  # text left after removing the time ("" if the part was only a time)
    ticks: bool  # read ticks seen → the bubble is outgoing


def match_time(text: str) -> TimeMatch | None:
    t = normalize_text(text)
    m = _TIME_PART_RE.match(t)
    if m:
        return TimeMatch(body="", ticks=bool(m.group("ticks")))
    m = _TRAILING_TIME_TICKS_RE.match(t)
    if m:
        return TimeMatch(body=m.group("body"), ticks=True)
    return None


# ---------- dates ----------

_MONTH = r"(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?"
_WEEKDAY = r"(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*\.?"
_DATE_RE = re.compile(
    rf"""^(?:
        (?:{_WEEKDAY},?\s+)?{_MONTH}\s+\d{{1,2}}(?:,?\s+\d{{4}})?(?:\s+at\s+{_TIME})?  # December 6 (at 9:26 PM)
      | (?:{_WEEKDAY},?\s+)?\d{{1,2}}\s+{_MONTH}(?:,?\s+\d{{4}})?(?:\s+at\s+{_TIME})?  # 6 December 2025
      | \d{{1,2}}[/.-]\d{{1,2}}[/.-]\d{{2,4}}                           # 06/12/2025
      | {_WEEKDAY}
      | (?:today|yesterday)(?:\s+(?:at\s+)?{_TIME})?
    )$""",
    re.IGNORECASE | re.VERBOSE,
)

# ---------- phrases (keys are ui_key(): lowercase, no surrounding punctuation) ----------

_SEPARATORS = frozenset(
    {
        "unread messages",
        "unread message",
        "new messages",
        "today",
        "yesterday",
        "ថ្ងៃនេះ",  # today      (verify against real Khmer-locale screenshots)
        "ម្សិលមិញ",  # yesterday
    }
)
_UNKNOWN_CONTACT = frozenset(
    {
        "add to contacts",
        "add contact",
        "add",
        "block",
        "block user",
        "block contact",
        "report",
        "report spam",
        "report junk",
        "not in your contacts",
        "unknown sender",
        "this sender is not in your contact list",
        "the sender is not in your contact list",
    }
)
_FORWARDED_RE = re.compile(r"^forwarded(?:\s+(?:from|message)\b.*)?$")
_HEADER_STATUS_RE = re.compile(
    r"^(?:last seen\b.*|was online\b.*|online|typing|active now|active (?:today|\d+\s?\w+ ago))$"
)
_COMPOSER_RE = re.compile(r"^(?:\w*essage|write a message|type a message|aa)(?:\s*(?:\.{2,}|…))?$")
_NAV_WORDS = frozenset(
    {
        "home",
        "friends",
        "marketplace",
        "menu",
        "notifications",
        "video",
        "watch",
        "groups",
        "posts",
        "reels",
        "join",
        "like",
        "comment",
        "share",
        "send",
        "follow",
        "see more",
        "see translation",
        "most relevant",
        "all comments",
    }
)


def ui_kind(text: str, y_center_ratio: float, cfg: TextConfig) -> UiKind | None:
    """Classify a part as UI, or None if it is (possibly) message content."""
    key = ui_key(text)
    if not key:
        return None
    if key in _SEPARATORS or _DATE_RE.match(key):
        return "separator"
    if key in _UNKNOWN_CONTACT:
        return "unknown_contact"
    if _FORWARDED_RE.match(key):
        return "forwarded"
    if _HEADER_STATUS_RE.match(key) and y_center_ratio <= cfg.header_zone:
        return "header_status"
    if _COMPOSER_RE.match(key) and y_center_ratio >= cfg.composer_zone:
        return "composer"
    if key in _NAV_WORDS or all(w in _NAV_WORDS for w in key.split()):
        return "nav"
    return None


def forward_has_source(text: str) -> bool:
    """'Forwarded from Thanh Duy' (name on the same part) vs 'Forwarded from' (name on next line)."""
    return bool(re.match(r"^forwarded\s+from\s+\S", ui_key(text)))
