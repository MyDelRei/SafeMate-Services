import pytest

from app.modules.text_processing.types import TextConfig
from app.modules.text_processing.ui_noise import forward_has_source, match_time, ui_kind

CFG = TextConfig()


@pytest.mark.parametrize(
    ("text", "ticks"),
    [
        ("2:37 PM", False),
        ("2:37 PM~/", True),
        ("3:01pm", False),
        ("14:05", False),
        ("9:26 in the morning", False),
        ("PM", False),
        ("edited 2:37 PM", False),
        ("2:37 PM ✓✓", True),
    ],
)
def test_time_only(text: str, ticks: bool) -> None:
    m = match_time(text)
    assert m is not None
    assert m.body == ""
    assert m.ticks is ticks


def test_trailing_time_with_ticks_is_stripped() -> None:
    m = match_time("i will check more with my team 2:37 PM~/")
    assert m is not None
    assert m.body == "i will check more with my team"
    assert m.ticks is True


@pytest.mark.parametrize("text", ["call me at 9:30 PM", "pay $5.50 today", "okie bong", "22.1 MB"])
def test_message_text_is_not_a_time(text: str) -> None:
    assert match_time(text) is None


@pytest.mark.parametrize(
    ("text", "y", "kind"),
    [
        ("Unread Messages", 0.5, "separator"),
        ("Today", 0.5, "separator"),
        ("December 6", 0.1, "separator"),
        ("Mon, Dec 6, 2025", 0.5, "separator"),
        ("December 6 at 9:26 PM", 0.5, "separator"),
        ("06/12/2025", 0.5, "separator"),
        ("ថ្ងៃនេះ", 0.5, "separator"),
        ("Add to Contacts", 0.9, "unknown_contact"),
        ("Report spam", 0.9, "unknown_contact"),
        ("Forwarded from", 0.5, "forwarded"),
        ("Forwarded from Thanh Duy", 0.5, "forwarded"),
        ("last seen recently", 0.1, "header_status"),
        ("online", 0.05, "header_status"),
        ("essage...", 0.9, "composer"),
        ("Write a message...", 0.95, "composer"),
        ("Home", 0.95, "nav"),
        ("Like Comment Share", 0.7, "nav"),
    ],
)
def test_ui_kind(text: str, y: float, kind: str) -> None:
    assert ui_kind(text, y, CFG) == kind


@pytest.mark.parametrize(
    ("text", "y"),
    [
        ("last seen recently", 0.6),  # not in header zone → could be a message
        ("Message", 0.3),  # not in composer zone
        ("pay by December 6", 0.5),  # contains a date, isn't one
        ("Today we give you $550", 0.5),
        ("okie bong", 0.5),
        ("Please share this post", 0.5),
    ],
)
def test_not_ui(text: str, y: float) -> None:
    assert ui_kind(text, y, CFG) is None


def test_forward_has_source() -> None:
    assert forward_has_source("Forwarded from Thanh Duy") is True
    assert forward_has_source("Forwarded from") is False
