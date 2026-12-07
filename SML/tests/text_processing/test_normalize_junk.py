import pytest

from app.modules.text_processing.junk import junk_reason
from app.modules.text_processing.normalize import is_truncated, meaningful_chars, normalize_text, ui_key
from app.modules.text_processing.types import TextConfig

CFG = TextConfig()
W = 1000
MID = (300, 0, 400, 30)  # far from both edges


def test_normalize_text() -> None:
    assert normalize_text("  hello    world \t") == "hello world"
    assert normalize_text("é") == "é"  # NFC


def test_ui_key() -> None:
    assert ui_key("  Unread  Messages: ") == "unread messages"


@pytest.mark.parametrize(("text", "truncated"), [("EM...ACCOUNT", True), ("i..", True), ("cut…", True), ("a.b", False)])
def test_is_truncated(text: str, truncated: bool) -> None:
    assert is_truncated(text) is truncated


def test_meaningful_chars_counts_khmer_marks() -> None:
    assert meaningful_chars("||~/") == 0
    assert meaningful_chars("ចា៎") == 3  # consonant + vowel sign + mark: a real short reply
    assert meaningful_chars("ok 🙏") == 2


@pytest.mark.parametrize(
    ("text", "rect", "conf", "reason"),
    [
        ("||", MID, 0.9, "no_text"),
        ("🙏", MID, 0.9, "no_text"),
        ("C", MID, 0.9, "single_char"),
        ("ឳ", MID, 0.9, "single_char"),
        ("43", MID, 0.9, "badge"),
        ("wy", (39, 0, 63, 30), 0.95, "edge_fragment"),  # left edge
        ("ab", (980, 0, 999, 30), 0.95, "edge_fragment"),  # right edge
        ("AXA", MID, 0.61, "low_confidence"),
    ],
)
def test_junk(text: str, rect: tuple[int, int, int, int], conf: float, reason: str) -> None:
    assert junk_reason(text, rect, conf, W, CFG) == reason


@pytest.mark.parametrize("text", ["ok", "okie bong", "ចា៎", "Hi!", "2024 tax refund", "1234"])
def test_not_junk(text: str) -> None:
    assert junk_reason(text, MID, 0.95, W, CFG) is None
