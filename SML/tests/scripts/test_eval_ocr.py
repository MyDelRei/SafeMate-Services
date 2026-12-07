import importlib.util
from pathlib import Path

import pytest

_spec = importlib.util.spec_from_file_location("eval_ocr", Path(__file__).parents[2] / "scripts" / "eval_ocr.py")
assert _spec and _spec.loader
eval_ocr = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(eval_ocr)


@pytest.mark.parametrize(
    ("a", "b", "dist"),
    [("", "", 0), ("abc", "", 3), ("", "abc", 3), ("kitten", "sitting", 3), ("abc", "abc", 0)],
)
def test_levenshtein(a: str, b: str, dist: int) -> None:
    assert eval_ocr.levenshtein(a, b) == dist


def test_cer_exact_match() -> None:
    assert eval_ocr.cer("hello world", "hello world") == 0.0


def test_cer_one_error() -> None:
    assert eval_ocr.cer("abcd", "abcx") == 0.25


def test_cer_ignores_whitespace_differences() -> None:
    assert eval_ocr.cer("hello  world\n", "hello world") == 0.0


def test_cer_nfc_normalized() -> None:
    assert eval_ocr.cer("é", "é") == 0.0  # decomposed vs composed é


def test_cer_khmer() -> None:
    ref = "សួស្តី"
    assert eval_ocr.cer(ref, ref) == 0.0
    assert eval_ocr.cer(ref, ref[:-1]) == pytest.approx(1 / len(ref))


def test_cer_empty_reference() -> None:
    assert eval_ocr.cer("", "") == 0.0
    assert eval_ocr.cer("", "x") == 1.0


def test_main_rejects_missing_folder(tmp_path: Path) -> None:
    assert eval_ocr.main([str(tmp_path / "nope")]) == 2


def test_main_rejects_empty_folder(tmp_path: Path) -> None:
    assert eval_ocr.main([str(tmp_path)]) == 2
