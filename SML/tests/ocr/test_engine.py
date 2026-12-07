"""Integration tests: load the real anaksor model. Skipped if weights are not downloaded."""

import os
from pathlib import Path

import pytest

from app.core.config import Settings
from app.core.exceptions import AppError, ErrorCode
from app.modules.ocr.engine import OcrEngine

FIXTURES = Path(__file__).parents[1] / "fixtures" / "images"
SETTINGS = Settings(_env_file=None)  # type: ignore[call-arg]

pytestmark = pytest.mark.skipif(
    not any(SETTINGS.anaksor_home.glob("*/*.safetensors")),
    reason=f"OCR weights not found in {SETTINGS.anaksor_home}",
)


@pytest.fixture(scope="module")
def engine() -> OcrEngine:
    return OcrEngine(SETTINGS)


def test_sets_anaksor_home(engine: OcrEngine) -> None:
    assert os.environ["ANAKSOR_HOME"] == str(SETTINGS.anaksor_home)


def test_info(engine: OcrEngine) -> None:
    assert engine.info["name"] == "anaksor-ocr"
    assert engine.info["version"] == "0.1.4"
    assert engine.info["weights"] == "7b88e650814bb93a7a1b78524f980631d5806df8"


def test_raw_result_shape(engine: OcrEngine) -> None:
    result = engine.run((FIXTURES / "scam1.png").read_bytes())
    assert {"text", "blocks", "lines", "width", "height", "time"} <= set(result)
    assert (result["width"], result["height"]) == (335, 597)
    line = result["lines"][0]
    assert {"text", "box", "rec_score", "det_score", "block"} <= set(line)
    assert len(line["box"]) == 4


def test_english_text(engine: OcrEngine) -> None:
    text = engine.run((FIXTURES / "scam1.png").read_bytes())["text"]
    assert "tax refund" in text
    assert "inf.gov.refund-claim" in text


def test_khmer_text(engine: OcrEngine) -> None:
    text = engine.run((FIXTURES / "tg_message.png").read_bytes())["text"]
    assert any("ក" <= c <= "៿" for c in text)


def test_unreadable_bytes(engine: OcrEngine) -> None:
    with pytest.raises(AppError) as exc_info:
        engine.run(b"not an image")
    assert exc_info.value.code == ErrorCode.INVALID_IMAGE


def test_missing_weights_fail_without_download(tmp_path: Path) -> None:
    s = Settings(_env_file=None, anaksor_home=tmp_path, ocr_allow_download=False)  # type: ignore[call-arg]
    try:
        with pytest.raises(RuntimeError, match="OCR weights not available"):
            OcrEngine(s)
        assert not any(tmp_path.iterdir())  # nothing downloaded
    finally:
        os.environ["ANAKSOR_HOME"] = str(SETTINGS.anaksor_home)
