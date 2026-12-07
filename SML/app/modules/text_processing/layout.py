"""P3: turn OCR lines into chat messages using only positions and UI cues (no app templates).

1. classify_parts  — every OCR part becomes content / timestamp / junk / ui
2. apply_header_zone — everything up to a "last seen…" header line is header
3. group_lines     — consecutive content lines form a bubble; a timestamp closes it,
                     separators and large vertical gaps split, "Forwarded from" starts one
4. split_quote     — reply bubbles: name + quoted text, gap, reply
5. decide_side     — incoming (left) / outgoing (right, or read ticks) / unknown
"""

from dataclasses import dataclass, field
from statistics import median
from typing import Literal

from app.modules.text_processing.junk import junk_reason
from app.modules.text_processing.normalize import meaningful_chars, normalize_text
from app.modules.text_processing.splitter import extract_urls, match_file_line
from app.modules.text_processing.types import InputLine, LineNote, Part, Rect, Side, TextConfig
from app.modules.text_processing.ui_noise import forward_has_source, match_time, ui_kind

PartStatus = Literal["content", "timestamp", "junk", "ui"]


@dataclass(slots=True)
class PartView:
    text: str
    rect: Rect
    status: PartStatus
    reason: str | None = None  # junk reason or ui kind
    ticks: bool = False
    closes: bool = False  # a timestamp was stripped from the end of this content part


@dataclass(slots=True)
class LineView:
    line: InputLine
    parts: list[PartView]

    @property
    def content(self) -> list[PartView]:
        return [p for p in self.parts if p.status == "content"]

    @property
    def text(self) -> str:
        return " ".join(p.text for p in self.content)

    @property
    def rect(self) -> Rect:
        parts = self.content or self.parts
        return union([p.rect for p in parts])

    @property
    def timestamps(self) -> list[PartView]:
        return [p for p in self.parts if p.status == "timestamp"]

    @property
    def closes(self) -> bool:
        return bool(self.timestamps) or any(p.closes for p in self.content)

    @property
    def ticks(self) -> bool:
        return any(p.ticks for p in self.parts)

    def ui(self, kind: str | None = None) -> list[PartView]:
        return [p for p in self.parts if p.status == "ui" and (kind is None or p.reason == kind)]


@dataclass(slots=True)
class Group:
    lines: list[LineView] = field(default_factory=list)
    rects: list[Rect] = field(default_factory=list)  # everything in the bubble, for side detection
    last_y1: int = 0
    forwarded: bool = False
    closed_by_time: bool = False
    ticks: bool = False

    def add_rects(self, rects: list[Rect]) -> None:
        self.rects.extend(rects)
        if rects:
            self.last_y1 = max(self.last_y1, max(r[3] for r in rects))


def union(rects: list[Rect]) -> Rect:
    return (min(r[0] for r in rects), min(r[1] for r in rects), max(r[2] for r in rects), max(r[3] for r in rects))


def _y_center(rect: Rect) -> float:
    return (rect[1] + rect[3]) / 2


# ---------- 1. classify ----------


def classify_parts(lines: list[InputLine], width: int, height: int, cfg: TextConfig) -> list[LineView]:
    views = []
    for line in sorted(lines, key=lambda ln: (ln.rect[1], ln.rect[0])):
        parts = line.parts or (Part(line.text, line.rect),)
        pvs = []
        for part in parts:
            text = normalize_text(part.text)
            tm = match_time(text)
            if tm and not tm.body:
                pvs.append(PartView(text, part.rect, "timestamp", "timestamp", ticks=tm.ticks))
                continue
            body = tm.body if tm else text
            jr = junk_reason(body, part.rect, line.confidence, width, cfg)
            if jr:
                pvs.append(PartView(text, part.rect, "junk", jr))
                continue
            kind = ui_kind(body, _y_center(part.rect) / max(height, 1), cfg)
            if kind:
                pvs.append(PartView(text, part.rect, "ui", kind))
                continue
            pvs.append(PartView(body, part.rect, "content", ticks=bool(tm), closes=bool(tm)))
        views.append(LineView(line, pvs))
    return views


# ---------- 2. header ----------


def apply_header_zone(views: list[LineView]) -> bool:
    """Everything down to the bottom of a 'last seen…' part is chat header (name, blurred text
    scrolling behind it). Returns True if a header was found."""
    status = [p for v in views for p in v.ui("header_status")]
    if not status:
        return False
    bottom = max(p.rect[3] for p in status)
    for v in views:
        for p in v.parts:
            if p.status != "junk" and p.reason != "header_status" and _y_center(p.rect) <= bottom:
                p.status, p.reason = "ui", "header"
    return True


# ---------- 3. group ----------


def is_name_like(text: str) -> bool:
    """A contact name line: short, no digits, not a sentence, not a link/file."""
    t = text.strip()
    return (
        0 < len(t.split()) <= 4
        and len(t) <= 40
        and meaningful_chars(t) >= 2
        and not any(c.isdigit() for c in t)
        and t[-1] not in ".?!:,"
        and not extract_urls(t)
        and match_file_line(t) is None
    )


def median_line_height(views: list[LineView]) -> float:
    heights = [v.rect[3] - v.rect[1] for v in views if v.content] or [v.line.rect[3] - v.line.rect[1] for v in views]
    return max(float(median(heights)), 1.0) if heights else 1.0


def group_lines(views: list[LineView], line_h: float, cfg: TextConfig, removed: list[LineNote]) -> list[Group]:
    groups: list[Group] = []
    cur: Group | None = None
    expect_source = False
    max_gap = cfg.gap_factor * line_h

    def close() -> None:
        nonlocal cur
        if cur is not None and cur.lines:
            groups.append(cur)
        cur = None

    for v in views:
        stamps = v.timestamps
        if not v.content:
            forwarded = v.ui("forwarded")
            if forwarded:
                close()
                cur = Group(forwarded=True)
                cur.add_rects([p.rect for p in forwarded])
                expect_source = not any(forward_has_source(p.text) for p in forwarded)
            elif stamps:
                target = cur
                if (
                    target is None
                    and groups
                    and not groups[-1].closed_by_time
                    and v.line.rect[1] - groups[-1].last_y1 <= max_gap
                ):
                    target = groups[-1]  # time printed under the bubble (after reactions)
                if target is not None:
                    target.add_rects([p.rect for p in stamps])
                    target.closed_by_time = True
                    target.ticks |= v.ticks
                    if target is cur:
                        close()
            elif v.ui():
                close()  # separators, header, unknown-contact bar, nav, composer
            continue  # junk-only lines don't split bubbles

        y0 = v.rect[1]
        if cur is not None and y0 - cur.last_y1 > max_gap:
            close()

        if expect_source and cur is not None and cur.forwarded and not cur.lines and is_name_like(v.text):
            removed.append(LineNote(v.text, "forward_source", v.line.index))
            cur.add_rects([p.rect for p in v.content])
            expect_source = False
            continue
        expect_source = False

        if cur is None:
            cur = Group()
        cur.lines.append(v)
        cur.add_rects([p.rect for p in v.content + stamps])
        if v.closes:
            cur.closed_by_time = True
            cur.ticks |= v.ticks
            close()
    close()
    return groups


# ---------- 4. quote ----------


def split_quote(group: Group, line_h: float, cfg: TextConfig) -> tuple[LineView, list[LineView], list[LineView]] | None:
    """Reply bubble = [author name, quoted line(s)] + gap + [reply line(s)].
    Only for real chat bubbles (closed by a timestamp) with at least 3 lines."""
    ls = group.lines
    if not group.closed_by_time or len(ls) < 3:
        return None
    gaps = [ls[i + 1].rect[1] - ls[i].rect[3] for i in range(len(ls) - 1)]
    k = max(range(len(gaps)), key=gaps.__getitem__)
    if k < 1 or gaps[k] < cfg.quote_gap_factor * line_h or not is_name_like(ls[0].text):
        return None
    return ls[0], ls[1 : k + 1], ls[k + 1 :]


# ---------- 5. side ----------


def decide_side(group: Group, width: int, cfg: TextConfig) -> Side:
    if group.ticks:
        return "outgoing"  # only your own messages show read ticks
    x0, _, x1, _ = union(group.rects)
    left, right = x0 / width, (width - x1) / width
    if left + cfg.side_margin < right:
        return "incoming"
    if right + cfg.side_margin < left:
        return "outgoing"
    return "unknown"


def notes_from_parts(views: list[LineView]) -> tuple[list[LineNote], list[LineNote]]:
    """(removed, dropped). Neighbouring parts of one line are merged: junk with any junk
    ("A ||" = one dropped line), UI parts only with the same reason."""
    removed: list[LineNote] = []
    dropped: list[LineNote] = []
    for v in views:
        run: list[PartView] = []
        for p in [*v.parts, None]:
            same = (
                bool(run)
                and p is not None
                and p.status == run[0].status
                and (p.status == "junk" or p.reason == run[0].reason)
            )
            if run and not same:
                note = LineNote(" ".join(x.text for x in run), run[0].reason or run[0].status, v.line.index)
                (dropped if run[0].status == "junk" else removed).append(note)
                run = []
            if p is not None and p.status != "content":
                run.append(p)
    return removed, dropped
