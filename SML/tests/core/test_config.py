import pytest
from pydantic import ValidationError

from app.core.config import PROJECT_ROOT, Settings, get_settings

ENV_KEYS = [
    "APP_NAME",
    "LOG_LEVEL",
    "ANAKSOR_HOME",
    "OCR_DEVICE",
    "OCR_ALLOW_DOWNLOAD",
    "OCR_MIN_REC_SCORE",
    "MAX_IMAGE_MB",
    "MAX_IMAGE_PIXELS",
    "MIN_IMAGE_WIDTH",
    "UPSCALE_BELOW_WIDTH",
    "LOW_CONFIDENCE",
]


@pytest.fixture(autouse=True)
def clean_env(monkeypatch: pytest.MonkeyPatch) -> None:
    for key in ENV_KEYS:
        monkeypatch.delenv(key, raising=False)


def make(**kwargs: object) -> Settings:
    return Settings(_env_file=None, **kwargs)  # type: ignore[call-arg]


def test_defaults() -> None:
    s = make()
    assert s.app_name == "SML"
    assert s.ocr_device == "auto"
    assert s.ocr_allow_download is False
    assert s.ocr_min_rec_score == 0.5
    assert s.max_image_mb == 10
    assert s.max_image_bytes == 10 * 1024 * 1024
    assert s.max_image_pixels == 50_000_000
    assert s.min_image_width == 200
    assert s.upscale_below_width == 600
    assert s.low_confidence == 0.80


def test_env_overrides(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("MIN_IMAGE_WIDTH", "300")
    monkeypatch.setenv("LOW_CONFIDENCE", "0.6")
    s = make()
    assert s.min_image_width == 300
    assert s.low_confidence == 0.6


def test_relative_anaksor_home_resolved_from_project_root() -> None:
    s = make(anaksor_home="./models/ocr")
    assert s.anaksor_home == (PROJECT_ROOT / "models" / "ocr").resolve()


def test_absolute_anaksor_home_kept(tmp_path) -> None:
    assert make(anaksor_home=tmp_path).anaksor_home == tmp_path


@pytest.mark.parametrize(
    "kwargs",
    [
        {"low_confidence": 1.5},
        {"low_confidence": -0.1},
        {"ocr_min_rec_score": 1.1},
        {"max_image_mb": 0},
        {"max_image_pixels": 0},
        {"min_image_width": 0},
        {"min_image_width": 700, "upscale_below_width": 600},
        {"log_level": "LOUD"},
    ],
)
def test_invalid_values_rejected(kwargs: dict[str, object]) -> None:
    with pytest.raises(ValidationError):
        make(**kwargs)


def test_get_settings_is_cached() -> None:
    get_settings.cache_clear()
    try:
        assert get_settings() is get_settings()
    finally:
        get_settings.cache_clear()


# ---------- config file (~/.safemate/sml.config) ----------


def test_config_file_default_and_override(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    from pathlib import Path

    from app.core.config import config_file

    monkeypatch.delenv("SML_CONFIG", raising=False)
    assert config_file() == Path.home() / ".safemate" / "sml.config"
    monkeypatch.setenv("SML_CONFIG", str(tmp_path / "x.config"))
    assert config_file() == tmp_path / "x.config"


def test_reads_config_file_with_comments_and_env_wins(monkeypatch: pytest.MonkeyPatch, tmp_path) -> None:
    cfg = tmp_path / "sml.config"
    cfg.write_text("# comment\n# [dev] note\nSML_DB_HOST=localhost\nSML_DB_PASSWORD=pw\nLOG_LEVEL=DEBUG\n")
    monkeypatch.setenv("SML_CONFIG", str(cfg))
    monkeypatch.setenv("SML_DB_HOST", "postgres")  # Docker Compose style override
    get_settings.cache_clear()
    try:
        s = get_settings()
        assert s.sml_db_host == "postgres"
        assert s.sml_db_password is not None and s.sml_db_password.get_secret_value() == "pw"
        assert s.log_level == "DEBUG"
    finally:
        get_settings.cache_clear()


def test_smd_db_keys_are_ignored(monkeypatch: pytest.MonkeyPatch) -> None:
    # smd.config's DB_USER / DB_PASSWORD (database `sma`) are often exported in the same shell.
    monkeypatch.setenv("DB_USER", "sma")
    monkeypatch.setenv("DB_PASSWORD", "not-ours")
    s = make()
    assert s.sml_db_user == "sml_app" and s.sml_db_password is None
