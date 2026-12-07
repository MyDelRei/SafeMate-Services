"""Application settings, read from environment variables and the config file.

Config file: `~/.safemate/sml.config` (outside the repo), or the path in `SML_CONFIG`.
Format `KEY=value`, `#` comment lines. Environment variables override the file.
Read settings only through `get_settings()` (CLAUDE.md §6 rule 5).
"""

import os
from functools import lru_cache
from pathlib import Path
from typing import Self

from pydantic import Field, SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

# SML/ — two levels above app/core/config.py
PROJECT_ROOT: Path = Path(__file__).resolve().parents[2]


def config_file() -> Path:
    return Path(os.environ.get("SML_CONFIG") or Path.home() / ".safemate" / "sml.config").expanduser()


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        # No file by default: get_settings() passes config_file(), so SML_CONFIG is read at call
        # time and tests can build Settings(...) without the developer's file.
        env_file=None,
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore",
    )

    app_name: str = "SML"
    log_level: str = Field(default="INFO", pattern=r"^(DEBUG|INFO|WARNING|ERROR|CRITICAL)$")

    # OCR
    anaksor_home: Path = Path("models/ocr")
    ocr_device: str = "auto"
    # False: weights must already be in ANAKSOR_HOME; startup fails instead of downloading.
    ocr_allow_download: bool = False
    # anaksor drops lines whose recognition score is below this (its own default is 0.5).
    ocr_min_rec_score: float = Field(default=0.5, ge=0, le=1)

    # Image limits
    max_image_mb: float = Field(default=10, gt=0)
    # Decoded width × height. Guards against small files that decode to huge images.
    # A 1290 × 20000 scrolling screenshot is ~26 M px.
    max_image_pixels: int = Field(default=50_000_000, gt=0)
    min_image_width: int = Field(default=200, gt=0)
    upscale_below_width: int = Field(default=600, gt=0)

    # Quality
    low_confidence: float = Field(default=0.80, ge=0, le=1)

    # Database (auth + sessions). SML_DB_ prefix: smd.config's DB_USER / DB_PASSWORD (the `sma`
    # database) are often exported in the same shell and must never be picked up here.
    sml_db_host: str = "localhost"
    sml_db_port: int = Field(default=5432, gt=0)
    sml_db_name: str = "sml"
    sml_db_test_name: str = "sml_test"  # pytest only
    sml_db_user: str = "sml_app"
    sml_db_password: SecretStr | None = None  # required at startup
    sml_db_pool_min_size: int = Field(default=1, ge=1)
    sml_db_pool_max_size: int = Field(default=5, ge=1)
    sml_db_connect_timeout_s: float = Field(default=10, gt=0)

    # Service account for clients and scripts (create_user.py, smoke_api.py). Not used by the API,
    # which only checks the hash stored in the database.
    sml_base_url: str = "http://localhost:8000"
    sml_username: str | None = None
    sml_password: SecretStr | None = None

    # Auth (Claude.md §12)
    # A session expires after this many seconds without a request; the client logs in again.
    auth_idle_timeout_seconds: int = Field(default=300, gt=0)
    # Wrong passwords in a row before the account is locked for auth_lockout_minutes.
    auth_max_failed_logins: int = Field(default=5, ge=1)
    auth_lockout_minutes: int = Field(default=15, ge=1)

    @model_validator(mode="after")
    def _check(self) -> Self:
        if self.sml_db_pool_max_size < self.sml_db_pool_min_size:
            raise ValueError("SML_DB_POOL_MAX_SIZE must be >= SML_DB_POOL_MIN_SIZE")
        if self.upscale_below_width < self.min_image_width:
            raise ValueError("UPSCALE_BELOW_WIDTH must be >= MIN_IMAGE_WIDTH")
        # Relative paths are relative to the project root, not the current directory,
        # so the app and tests work no matter where they are started from.
        if not self.anaksor_home.is_absolute():
            self.anaksor_home = (PROJECT_ROOT / self.anaksor_home).resolve()
        return self

    @property
    def max_image_bytes(self) -> int:
        return int(self.max_image_mb * 1024 * 1024)


@lru_cache
def get_settings() -> Settings:
    return Settings(_env_file=config_file())  # type: ignore[call-arg]
