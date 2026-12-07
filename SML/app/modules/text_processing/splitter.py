"""P6/P7: find links and file names in text, and mask them for the model.

- URLs: with scheme, www., or bare domain with a known TLD. Link-like text with an
  unknown TLD (`inf.gov.refund-claim`) is kept only if it contains a scam keyword,
  and is marked valid_tld=False.
- Files: tokens ending in an executable / archive / document extension;
  a line that is only a file name (Telegram file card) may contain spaces.
"""

import re

from app.modules.text_processing.normalize import is_truncated
from app.modules.text_processing.types import FileItem, UrlItem

FILE_EXTENSIONS = frozenset(
    {
        # apps / executables / scripts
        "apk", "xapk", "ipa", "exe", "msi", "bat", "cmd", "scr", "js", "vbs", "jar", "lnk", "ps1",
        # archives
        "zip", "rar", "7z", "z", "gz", "tgz", "tar", "iso", "img", "dmg",
        # documents
        "pdf", "doc", "docx", "docm", "xls", "xlsx", "xlsm", "ppt", "pptx", "txt", "rtf", "html", "htm", "csv",
    }
)  # fmt: skip
# Extensions that make a "double extension" when followed by another one (invoice.pdf.exe).
_INNER_EXTENSIONS = frozenset(
    {"pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "jpg", "jpeg", "png", "mp4", "mp3"}
)

KNOWN_TLDS = frozenset(
    {
        "com", "net", "org", "info", "biz", "io", "im", "me", "co", "app", "dev", "ai", "xyz", "top", "site",
        "online", "link", "click", "shop", "store", "club", "vip", "live", "cc", "tk", "ml", "ga", "cf", "gq",
        "ly", "gl", "to", "ws", "tv", "gov", "edu", "mil", "int", "page", "finance", "money", "bet", "win",
        "pro", "cloud", "icu", "buzz", "work", "sbs", "cfd", "cyou", "mobi", "asia", "today", "news", "tech",
        "kh", "vn", "th", "la", "mm", "cn", "hk", "tw", "jp", "kr", "sg", "my", "id", "ph", "in", "au", "nz",
        "us", "uk", "ca", "de", "fr", "it", "es", "nl", "ru", "ua", "br", "mx", "eu",
    }
)  # fmt: skip
_SUSPICIOUS_WORDS = frozenset(
    {
        "gov", "login", "signin", "verify", "verification", "claim", "refund", "secure", "account", "update",
        "bank", "bonus", "prize", "reward", "wallet", "auth", "confirm", "support", "pay", "payment", "otp",
    }
)  # fmt: skip

_FILE_TOKEN_RE = re.compile(r"(?<![\w/])[^\s/\\<>\"']+?\.([A-Za-z0-9]{1,5})(?=$|[\s,;:!?)\]\"'])")
_FILE_LINE_RE = re.compile(r"^\S.{0,118}\.([A-Za-z0-9]{1,5})$")
_EXT_RE = re.compile(r"\.([A-Za-z0-9]{1,5})$")
_INNER_EXT_RE = re.compile(r"(?<!\.)\.([A-Za-z0-9]{1,5})$")
_FILE_SIZE_RE = re.compile(r"^\d+(?:[.,]\d+)?\s?(?:B|KB|MB|GB)$", re.IGNORECASE)

_URL_RE = re.compile(
    r"""(?<![@\w.-])(?:
        (?:https?://|www\.)[^\s<>"'\[\]]+
      | (?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{1,24}(?::\d{2,5})?(?:[/?#][^\s<>"']*)?
    )""",
    re.IGNORECASE | re.VERBOSE,
)
_URL_TRAILING = ".,;:!?)]}'\""


# ---------- files ----------


def parse_file_name(name: str) -> FileItem:
    m = _EXT_RE.search(name)
    ext = f".{m.group(1).lower()}" if m else ""
    stem = name[: m.start()] if m else name
    inner = _INNER_EXT_RE.search(stem)
    return FileItem(
        name=name,
        extension=ext,
        double_extension=bool(inner and inner.group(1).lower() in _INNER_EXTENSIONS),
        name_truncated=is_truncated(name),
    )


def match_file_line(text: str) -> FileItem | None:
    """A line that is only a file name (Telegram/Messenger file card). Allows a few spaces."""
    t = text.strip()
    m = _FILE_LINE_RE.match(t)
    if not m or m.group(1).lower() not in FILE_EXTENSIONS or t.count(" ") > 3 or "://" in t:
        return None
    return parse_file_name(t)


def is_file_size(text: str) -> bool:
    return bool(_FILE_SIZE_RE.match(text.strip()))


def _file_spans(text: str) -> list[tuple[int, int, str]]:
    return [
        (m.start(), m.end(), m.group(0))
        for m in _FILE_TOKEN_RE.finditer(text)
        if m.group(1).lower() in FILE_EXTENSIONS and len(m.group(0)) > len(m.group(1)) + 1
    ]


def extract_files(text: str) -> list[FileItem]:
    return [parse_file_name(name) for _, _, name in _file_spans(text)]


# ---------- urls ----------


def _url_item(raw: str) -> UrlItem | None:
    has_scheme = bool(re.match(r"^(?:https?://|www\.)", raw, re.IGNORECASE))
    host = re.sub(r"^https?://", "", raw, flags=re.IGNORECASE)
    host = re.split(r"[/?#:]", host, maxsplit=1)[0].lower()
    labels = [lb for lb in host.split(".") if lb]
    if len(labels) < 2:
        return None
    tld = labels[-1]
    valid = tld in KNOWN_TLDS
    if not has_scheme:
        if tld in FILE_EXTENSIONS and not valid:
            return None
        if not valid:
            words = {w for lb in labels for w in lb.split("-")}
            if not words & _SUSPICIOUS_WORDS:
                return None  # "Mr.Smith", "e.g" …
    url = raw if re.match(r"^https?://", raw, re.IGNORECASE) else f"http://{raw}"
    return UrlItem(raw=raw, url=url, domain=host, valid_tld=valid)


def _url_spans(text: str, taken: list[tuple[int, int, str]]) -> list[tuple[int, int, UrlItem]]:
    spans = []
    for m in _URL_RE.finditer(text):
        raw = m.group(0).rstrip(_URL_TRAILING)
        start, end = m.start(), m.start() + len(raw)
        if any(s < end and start < e for s, e, _ in taken):
            continue  # part of a file name
        item = _url_item(raw)
        if item:
            spans.append((start, end, item))
    return spans


def extract_urls(text: str) -> list[UrlItem]:
    return [item for _, _, item in _url_spans(text, _file_spans(text))]


# ---------- model text ----------


def mask_for_model(text: str) -> str:
    """Replace links with [URL] and file names with [FILE]."""
    files = _file_spans(text)
    spans = [(s, e, "[FILE]") for s, e, _ in files] + [(s, e, "[URL]") for s, e, _ in _url_spans(text, files)]
    out, pos = [], 0
    for s, e, token in sorted(spans):
        out.append(text[pos:s])
        out.append(token)
        pos = e
    out.append(text[pos:])
    return "".join(out)


def strip_links_and_files(text: str) -> str:
    """Text without links/file names/placeholders — for language detection."""
    return mask_for_model(text).replace("[URL]", " ").replace("[FILE]", " ")
