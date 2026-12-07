"""text_processing entry point (other modules call only this).

OCR lines → messages[], textForModel, urls, files, signals, lang, quality info.
Pure: no I/O, no models, no logging of text.
"""

from collections.abc import Sequence
from statistics import mean

from app.modules.text_processing.language import detect_language
from app.modules.text_processing.layout import (
    LineView,
    apply_header_zone,
    classify_parts,
    decide_side,
    group_lines,
    median_line_height,
    notes_from_parts,
    split_quote,
)
from app.modules.text_processing.normalize import is_truncated
from app.modules.text_processing.splitter import (
    extract_files,
    extract_urls,
    is_file_size,
    mask_for_model,
    match_file_line,
    strip_links_and_files,
)
from app.modules.text_processing.types import (
    FileItem,
    InputLine,
    LineNote,
    Message,
    ProcessedText,
    Signals,
    TextConfig,
    UrlItem,
)

FILE_PLACEHOLDER = "[FILE]"


def _body_text(lines: list[LineView], files: list[FileItem], removed: list[LineNote]) -> str:
    """Join bubble lines; a file-card line becomes [FILE] and the size line under it is absorbed."""
    texts: list[str] = []
    i = 0
    while i < len(lines):
        text = lines[i].text
        card = match_file_line(text)
        if card:
            if i + 1 < len(lines) and is_file_size(lines[i + 1].text):
                card.size = lines[i + 1].text.strip()
                removed.append(LineNote(lines[i + 1].text, "file_size", lines[i + 1].line.index))
                i += 1
            files.append(card)
            texts.append(FILE_PLACEHOLDER)
        else:
            texts.append(text)
        i += 1
    return "\n".join(texts)


def process(lines: Sequence[InputLine], width: int, height: int, cfg: TextConfig | None = None) -> ProcessedText:
    cfg = cfg or TextConfig()
    views = classify_parts(list(lines), width, height, cfg)
    has_header = apply_header_zone(views)
    removed, dropped = notes_from_parts(views)

    line_h = median_line_height(views)
    groups = group_lines(views, line_h, cfg, removed)
    is_chat = has_header or any(g.closed_by_time or g.ticks for g in groups)

    messages: list[Message] = []
    card_files: list[FileItem] = []
    used_confidences: list[float] = []
    for g in groups:
        quote_text: str | None = None
        body = g.lines
        split = split_quote(g, line_h, cfg)
        if split:
            author, quoted, body = split
            removed.append(LineNote(author.text, "quote_author", author.line.index))
            quote_text = "\n".join(v.text for v in quoted)
            used_confidences += [v.line.confidence for v in quoted]
        index = len(messages)
        new_files: list[FileItem] = []
        text = _body_text(body, new_files, removed)
        for f in new_files:
            f.message_index = index
        card_files += new_files
        if not text and not quote_text:
            continue
        confs = [v.line.confidence for v in g.lines if not split or v is not split[0]]
        used_confidences += [v.line.confidence for v in body]
        messages.append(
            Message(
                index=index,
                side=decide_side(g, width, cfg) if is_chat else "unknown",
                text=text,
                confidence=round(mean(confs), 2),
                quote=quote_text,
                forwarded=g.forwarded,
            )
        )

    # links and inline file names, from every message (each tagged with its message)
    urls: list[UrlItem] = []
    files: list[FileItem] = list(card_files)
    for m in messages:
        for chunk in (m.text, m.quote or ""):
            for u in extract_urls(chunk):
                if all(u.raw != x.raw for x in urls):
                    u.message_index = m.index
                    urls.append(u)
            for f in extract_files(chunk.replace(FILE_PLACEHOLDER, " ")):
                if all(f.name != x.name for x in files):
                    f.message_index = m.index
                    files.append(f)

    has_incoming = is_chat and any(m.side == "incoming" for m in messages)
    chosen = [m for m in messages if m.side != "outgoing"] if has_incoming else messages
    text_for_model = "\n".join(mask_for_model(m.text) for m in chosen if m.text)

    lang = detect_language(strip_links_and_files(t) for m in messages for t in (m.text, m.quote or ""))
    truncated = any(is_truncated(t) for m in messages for t in (m.text, m.quote or "")) or any(
        f.name_truncated for f in files
    )
    all_confs = used_confidences or [ln.confidence for ln in lines]

    return ProcessedText(
        messages=messages,
        text_for_model=text_for_model,
        text_for_model_source="incoming" if has_incoming else "all",
        urls=urls,
        files=files,
        signals=Signals(
            unknown_contact=any(v.ui("unknown_contact") for v in views),
            forwarded=any(m.forwarded for m in messages),
            has_attachment=bool(files),
            has_url=bool(urls),
        ),
        lang=lang,
        truncated=truncated,
        avg_confidence=round(mean(all_confs), 2) if all_confs else 0.0,
        is_chat=is_chat,
        removed=sorted(removed, key=lambda n: n.line),
        dropped=dropped,
    )
