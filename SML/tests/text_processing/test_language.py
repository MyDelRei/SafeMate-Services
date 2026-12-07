import pytest

from app.modules.text_processing.language import detect_language


@pytest.mark.parametrize(
    ("texts", "lang"),
    [
        (["okie bong", "yes thank you"], "en"),
        (["បងជួយឆែកឯកសាមួយមកហើយដូរ ពាក្យសំងាត់ផង"], "kh"),
        (["Hello បង សុខសប្បាយទេ", "ok"], "mixed"),
        (["🎉 123 !!!"], None),
        ([], None),
    ],
)
def test_detect_language(texts: list[str], lang: str | None) -> None:
    assert detect_language(texts) == lang
