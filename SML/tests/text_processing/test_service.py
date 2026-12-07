"""text_processing end to end on saved OCR output of real screenshots, plus synthetic layouts."""

from app.modules.text_processing.service import process
from tests.text_processing.helpers import line, load_snapshot, multi

# ---------- tg_forwarded_file.png (P2, P3, P8, P9) ----------


def test_tg_forwarded_file_messages() -> None:
    p = process(*load_snapshot("tg_forwarded_file"))
    assert [(m.side, m.text, m.quote, m.forwarded) for m in p.messages] == [
        ("outgoing", "i will check more with my team", None, False),
        ("outgoing", "yes thank you bong", "hm let's ask your team again, If I can support i..", False),
        ("incoming", "okie bong", None, False),
        ("incoming", "[FILE]", None, True),
    ]
    assert [m.index for m in p.messages] == [0, 1, 2, 3]
    assert p.is_chat is True


def test_tg_forwarded_file_model_text_and_signals() -> None:
    p = process(*load_snapshot("tg_forwarded_file"))
    assert p.text_for_model == "okie bong\n[FILE]"
    assert p.text_for_model_source == "incoming"
    assert p.signals.unknown_contact is True
    assert p.signals.forwarded is True
    assert p.signals.has_attachment is True
    assert p.signals.has_url is False
    assert p.lang == "en"
    assert p.truncated is True


def test_tg_forwarded_file_file() -> None:
    p = process(*load_snapshot("tg_forwarded_file"))
    (f,) = p.files
    assert f.name == "260120_STA_EM...ACCOUNT.docx.z"
    assert (f.extension, f.double_extension, f.name_truncated, f.size, f.message_index) == (
        ".z",
        True,
        True,
        "22.1 MB",
        3,
    )
    assert p.urls == []


def test_tg_forwarded_file_noise_kept_not_lost() -> None:
    p = process(*load_snapshot("tg_forwarded_file"))
    removed = {(n.text, n.reason) for n in p.removed}
    for item in [
        ("last seen recently", "header_status"),
        ("Unread Messages", "separator"),
        ("Today", "separator"),
        ("Add to Contacts", "unknown_contact"),
        ("Forwarded from", "forwarded"),
        ("Thanh Duy", "forward_source"),
        ("Thanh Duy", "quote_author"),
        ("22.1 MB", "file_size"),
        ("2:37 PM~/", "timestamp"),
        ("3:01 PM", "timestamp"),
    ]:
        assert item in removed
    assert [n.text for n in p.dropped] == ["e", "43", "ឳ", "C", "wy", "A ||"]


# ---------- other real screenshots ----------


def test_ad_is_not_a_chat_so_everything_goes_to_model() -> None:  # P7, P13
    p = process(*load_snapshot("scam1"))
    assert p.is_chat is False
    assert {m.side for m in p.messages} == {"unknown"}
    assert p.text_for_model_source == "all"
    assert "[URL]" in p.text_for_model
    assert "tax refund of $550" in p.text_for_model
    (u,) = p.urls
    assert (u.raw, u.valid_tld) == ("inf.gov.refund-claim", False)


def test_khmer_short_outgoing_falls_back_to_all() -> None:  # P5
    p = process(*load_snapshot("tg_message"))
    (m,) = p.messages
    assert m.side == "outgoing"  # right-side bubble with read ticks
    assert p.lang == "kh"
    assert p.text_for_model_source == "all"
    assert p.text_for_model == m.text
    assert {"December 6", "9:26 in the morning", "essage..."} <= {n.text for n in p.removed}


# ---------- synthetic layouts ----------

W, H = 1000, 2000


def test_incoming_and_outgoing_by_position() -> None:
    lines = [
        multi(0, [("hello, are you there?", 60, 400), ("9:00 PM", 420, 500)], 300, 330),
        multi(1, [("who is this", 600, 850), ("9:01 PM", 870, 960)], 400, 430),
    ]
    p = process(lines, W, H)
    assert [(m.side, m.text) for m in p.messages] == [
        ("incoming", "hello, are you there?"),
        ("outgoing", "who is this"),
    ]
    assert p.text_for_model == "hello, are you there?"


def test_ticks_mean_outgoing_even_on_the_left() -> None:
    lines = [multi(0, [("sent it", 60, 200), ("9:00 PM ✓✓", 220, 330)], 300, 330)]
    assert process(lines, W, H).messages[0].side == "outgoing"


def test_wrapped_lines_join_and_gap_splits() -> None:
    lines = [
        line(0, "You have won a prize", 60, 300, 600, 330),
        line(1, "claim at bit.ly/xyz", 60, 335, 500, 365),
        line(2, "Unrelated text far below", 60, 600, 600, 630),
    ]
    p = process(lines, W, H)
    assert [m.text for m in p.messages] == ["You have won a prize\nclaim at bit.ly/xyz", "Unrelated text far below"]
    assert p.messages[0].index == 0 and p.urls[0].message_index == 0


def test_separator_splits_messages() -> None:
    lines = [
        line(0, "first message", 60, 300, 400, 330),
        line(1, "Today", 450, 340, 550, 370),
        line(2, "second message", 60, 380, 400, 410),
    ]
    assert [m.text for m in process(lines, W, H).messages] == ["first message", "second message"]


def test_url_in_message_text_kept_and_masked_for_model() -> None:
    p = process([line(0, "verify at telegarm.im/i#wyO now", 60, 300, 600, 330)], W, H)
    assert p.messages[0].text == "verify at telegarm.im/i#wyO now"
    assert p.text_for_model == "verify at [URL] now"
    assert p.signals.has_url is True


def test_short_text_still_a_message() -> None:  # P5
    p = process([line(0, "ok", 300, 300, 340, 330)], W, H)
    assert [m.text for m in p.messages] == ["ok"]


def test_only_noise_gives_no_messages() -> None:
    p = process([line(0, "Today", 450, 300, 550, 330), line(1, "C", 900, 400, 920, 430)], W, H)
    assert p.messages == []
    assert p.text_for_model == ""
    assert p.lang is None
