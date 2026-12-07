import pytest

from app.modules.text_processing.splitter import (
    extract_files,
    extract_urls,
    is_file_size,
    mask_for_model,
    match_file_line,
    parse_file_name,
    strip_links_and_files,
)


def test_typosquat_urls() -> None:  # P6 sample
    urls = extract_urls("Go to telegarm.im/i#wyO or Telegarn.com now.")
    assert [(u.raw, u.domain, u.valid_tld) for u in urls] == [
        ("telegarm.im/i#wyO", "telegarm.im", True),
        ("Telegarn.com", "telegarn.com", True),
    ]
    assert urls[0].url == "http://telegarm.im/i#wyO"


def test_fake_tld_with_keyword() -> None:  # P7 sample
    (u,) = extract_urls("Click the link to claim now:\ninf.gov.refund-claim")
    assert (u.raw, u.domain, u.valid_tld) == ("inf.gov.refund-claim", "inf.gov.refund-claim", False)


@pytest.mark.parametrize(
    ("text", "raw"),
    [
        ("see https://aba-bank.secure-login.xyz/verify?id=1.", "https://aba-bank.secure-login.xyz/verify?id=1"),
        ("www.example.com/page", "www.example.com/page"),
        ("visit acleda.com.kh", "acleda.com.kh"),
    ],
)
def test_urls(text: str, raw: str) -> None:
    assert [u.raw for u in extract_urls(text)] == [raw]


@pytest.mark.parametrize(
    "text",
    ["e.g. this", "Mr.Smith said", "tax refund of $550.", "22.1 MB", "2:37 PM", "me@gmail.com", "report.pdf", "i.."],
)
def test_not_urls(text: str) -> None:
    assert extract_urls(text) == []


def test_file_card_line() -> None:  # P8 sample
    f = match_file_line("260120_STA_EM...ACCOUNT.docx.z")
    assert f is not None
    assert (f.extension, f.double_extension, f.name_truncated) == (".z", True, True)


def test_file_card_line_with_space() -> None:
    f = match_file_line("260120_STA_ EM...ACCOUNT.docx.z")
    assert f is not None and f.name == "260120_STA_ EM...ACCOUNT.docx.z"


@pytest.mark.parametrize("text", ["okie bong", "Telegarn.com", "Please open the file I sent you about the tax.pdf now"])
def test_not_file_card(text: str) -> None:
    assert match_file_line(text) is None


@pytest.mark.parametrize(
    ("name", "ext", "double"),
    [("invoice.pdf.exe", ".exe", True), ("app.apk", ".apk", False), ("photo.jpg.scr", ".scr", True)],
)
def test_parse_file_name(name: str, ext: str, double: bool) -> None:
    f = parse_file_name(name)
    assert (f.extension, f.double_extension, f.name_truncated) == (ext, double, False)


def test_inline_files() -> None:
    assert [f.name for f in extract_files("install update.apk and open invoice.pdf.exe")] == [
        "update.apk",
        "invoice.pdf.exe",
    ]


@pytest.mark.parametrize(("text", "ok"), [("22.1 MB", True), ("512 KB", True), ("1,2 GB", True), ("22 people", False)])
def test_file_size(text: str, ok: bool) -> None:
    assert is_file_size(text) is ok


def test_mask_for_model() -> None:
    assert mask_for_model("open telegarm.im/i#wyO and run setup.exe now") == "open [URL] and run [FILE] now"
    assert mask_for_model("nothing here") == "nothing here"


def test_emoji_does_not_break() -> None:  # P11
    assert mask_for_model("🎉🎉 claim at inf.gov.refund-claim 🙏") == "🎉🎉 claim at [URL] 🙏"


def test_strip_links_and_files() -> None:
    assert "[" not in strip_links_and_files("see telegarm.im and a.apk")
