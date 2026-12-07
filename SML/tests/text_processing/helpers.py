"""Load saved anaksor output (tests/fixtures/ocr/*.json) as text_processing input — no model needed.

Snapshots were made by running the real engine on tests/fixtures/images/<name>.png after prepare_image.
Regenerate them when the OCR model or weights change.
"""

import json
from pathlib import Path

from app.modules.text_processing.types import InputLine, Part, Rect

OCR_FIXTURES = Path(__file__).parents[1] / "fixtures" / "ocr"


def _rect(quad: list[list[float]], scale: float) -> Rect:
    xs, ys = [p[0] for p in quad], [p[1] for p in quad]
    return (round(min(xs) / scale), round(min(ys) / scale), round(max(xs) / scale), round(max(ys) / scale))


def load_snapshot(name: str) -> tuple[list[InputLine], int, int]:
    d = json.loads((OCR_FIXTURES / f"{name}.json").read_text(encoding="utf-8"))
    s = d["image"]["scale"]
    lines = [
        InputLine(
            index=i,
            text=ln["text"],
            confidence=ln["rec_score"],
            rect=_rect(ln["box"], s),
            parts=tuple(Part(t, _rect(q, s)) for t, q in zip(ln["parts"], ln["quads"], strict=True)),
            block=ln["block"],
        )
        for i, ln in enumerate(d["raw"]["lines"])
    ]
    return lines, d["image"]["width"], d["image"]["height"]


def line(index: int, text: str, x0: int, y0: int, x1: int, y1: int, conf: float = 0.95) -> InputLine:
    """A synthetic one-part line."""
    return InputLine(index, text, conf, (x0, y0, x1, y1), (Part(text, (x0, y0, x1, y1)),))


def multi(index: int, parts: list[tuple[str, int, int]], y0: int, y1: int, conf: float = 0.95) -> InputLine:
    """A synthetic line made of several horizontal parts: (text, x0, x1)."""
    ps = tuple(Part(t, (a, y0, b, y1)) for t, a, b in parts)
    return InputLine(index, " ".join(t for t, _, _ in parts), conf, (ps[0].rect[0], y0, ps[-1].rect[2], y1), ps)
