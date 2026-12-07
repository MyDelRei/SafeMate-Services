import pytest

from app.core.config import Settings
from app.core.exceptions import AppError, ErrorCode
from app.modules.ocr.schemas import OcrRequest
from app.modules.ocr.service import run_ocr
from tests.ocr.fakes import FakeEngine, png_b64, raw_result

SETTINGS = Settings(_env_file=None)  # type: ignore[call-arg]
COMPACT_KEYS = {
    "messages", "textForModel", "textForModelSource", "urls", "files", "signals", "lang", "quality", "meta",
}  # fmt: skip
DETAIL_KEYS = {"rawText", "lines", "removedLines", "droppedLines"}


def run(engine: FakeEngine, req: str | None = None, detail: bool = False):
    request = OcrRequest(type="img", req=req or png_b64(), source="web")
    return run_ocr(request, engine, detail=detail, settings=SETTINGS)  # type: ignore[arg-type]


def test_compact_shape() -> None:
    data = run(FakeEngine()).model_dump()
    assert set(data) == COMPACT_KEYS
    assert set(data["quality"]) == {"avgConfidence", "droppedLines", "truncated", "upscaled"}
    assert set(data["meta"]) == {"image", "totalMs", "model"}
    assert data["meta"]["model"] == "anaksor-ocr 0.1.4 / 7b88e650"
    assert data["meta"]["image"] == {"width": 800, "height": 400}


def test_detail_adds_fields() -> None:
    data = run(FakeEngine(), detail=True).model_dump()
    assert set(data) == COMPACT_KEYS | DETAIL_KEYS
    assert data["rawText"].startswith("Hello world")
    assert set(data["lines"][0]) == {"text", "confidence", "box", "block"}


def test_message_optional_fields_omitted() -> None:
    msg = run(FakeEngine()).model_dump()["messages"][0]
    assert set(msg) == {"index", "side", "text", "confidence"}


def test_text_processing_applied() -> None:
    data = run(FakeEngine()).model_dump()
    assert data["urls"][0]["domain"] == "telegarm.im"
    assert "[URL]" in data["textForModel"]
    assert data["signals"]["hasUrl"] is True
    assert data["quality"]["truncated"] is True
    assert data["lang"] == "en"


def test_boxes_in_original_coordinates_when_upscaled() -> None:
    data = run(FakeEngine(), png_b64(335, 597), detail=True).model_dump()
    assert data["quality"]["upscaled"] is True
    assert data["meta"]["image"] == {"width": 335, "height": 597}
    # fake box [[20,40],[200,40],[200,60],[20,60]] on the ×2 image → halved
    assert data["lines"][0]["box"] == [[10, 20], [100, 20], [100, 30], [10, 30]]


def test_engine_gets_prepared_bytes() -> None:
    engine = FakeEngine()
    run(engine)
    assert engine.calls[0][:8] == b"\x89PNG\r\n\x1a\n"


@pytest.mark.parametrize("lines", [[], [("   ", 0.9)]])
def test_no_text_found(lines: list[tuple[str, float]]) -> None:
    with pytest.raises(AppError) as exc_info:
        run(FakeEngine(raw_result(lines)))
    assert exc_info.value.code == ErrorCode.NO_TEXT_FOUND


def test_image_errors_stop_before_engine() -> None:
    engine = FakeEngine()
    with pytest.raises(AppError) as exc_info:
        run(engine, png_b64(150, 400))
    assert exc_info.value.code == ErrorCode.IMG_TOO_SMALL
    assert engine.calls == []
