"""OCR engine. The ONLY file that imports anaksor (CLAUDE.md §4 rule 2).

Takes image bytes, returns anaksor's raw result:
    {"text", "blocks", "lines", "width", "height", "time"}
Coordinates are pixels of the image it was given (i.e. after any upscaling).
"""

import os
import threading
from typing import Any

import anaksor

from app.core.config import Settings, get_settings
from app.core.exceptions import AppError, ErrorCode

MODEL_NAME = "anaksor-ocr"


class OcrEngine:
    """Load once at startup and reuse; never create per request."""

    def __init__(self, settings: Settings | None = None) -> None:
        s = settings or get_settings()
        # Must be set before any anaksor model is created (CLAUDE.md §6 rule 6).
        os.environ["ANAKSOR_HOME"] = str(s.anaksor_home)
        try:
            detector = anaksor.Detector(device=s.ocr_device, download=s.ocr_allow_download)
            recognizer = anaksor.Recognizer(device=s.ocr_device, download=s.ocr_allow_download)
        except anaksor.WeightsError as e:
            raise RuntimeError(f"OCR weights not available in ANAKSOR_HOME={s.anaksor_home}: {e}") from e

        self._ocr = anaksor.OCR(detector=detector, recognizer=recognizer, min_rec_score=s.ocr_min_rec_score)
        # One model instance shared by all requests; torch inference is not guaranteed thread-safe.
        self._lock = threading.Lock()
        self.info: dict[str, str] = {
            "name": MODEL_NAME,
            "version": anaksor.__version__,
            "weights": detector.weights.parent.name,  # ANAKSOR_HOME/<revision>/<file>
            "device": str(getattr(detector, "device", s.ocr_device)),
        }

    def run(self, image: bytes) -> dict[str, Any]:
        """OCR one image. Raises AppError(INVALID_IMAGE) if anaksor can't read the bytes."""
        with self._lock:
            try:
                return self._ocr(image)
            except anaksor.InputError:
                raise AppError(ErrorCode.INVALID_IMAGE) from None
