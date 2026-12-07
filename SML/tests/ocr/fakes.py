"""A stand-in for OcrEngine so service/router tests don't load the real model."""

import base64
import io
from datetime import UTC, datetime
from typing import Any

from PIL import Image

from app.modules.auth.schemas import Principal

# A logged-in caller with ocr:run, for HTTP tests that override auth (tests/auth covers the real flow).
PRINCIPAL = Principal("u-test", "svc@test", "service", frozenset({"ocr:run"}), "s-test", datetime.now(UTC), 300)

INFO = {"name": "anaksor-ocr", "version": "0.1.4", "weights": "7b88e650814bb93a7a1b78524f980631d5806df8"}


def raw_result(lines: list[tuple[str, float]] | None = None) -> dict[str, Any]:
    """anaksor-shaped result, one line per block, boxes in processed-image pixels, no parts."""
    lines = [("Hello world", 0.95), ("Click telegarm.im now...", 0.70)] if lines is None else lines
    raw_lines, blocks = [], []
    for i, (text, score) in enumerate(lines):
        y = 40 + i * 40
        box = [[20, y], [200, y], [200, y + 20], [20, y + 20]]
        raw_lines.append({"text": text, "box": box, "rec_score": score, "det_score": 0.9, "block": i})
        blocks.append({"text": text, "box": box, "rec_score": score, "det_score": 0.9, "lines": [i]})
    return {
        "text": "\n\n".join(t for t, _ in lines),
        "lines": raw_lines,
        "blocks": blocks,
        "width": 0,
        "height": 0,
        "time": {"det": 0.1, "rec": 0.2, "total": 0.3},
    }


class FakeEngine:
    def __init__(self, result: dict[str, Any] | None = None, error: Exception | None = None) -> None:
        self.info = INFO
        self.result = raw_result() if result is None else result
        self.error = error
        self.calls: list[bytes] = []

    def run(self, image: bytes) -> dict[str, Any]:
        self.calls.append(image)
        if self.error:
            raise self.error
        return self.result


def png_b64(width: int = 800, height: int = 400, fmt: str = "PNG") -> str:
    buf = io.BytesIO()
    Image.new("RGB", (width, height), "white").save(buf, format=fmt)
    return base64.b64encode(buf.getvalue()).decode()
