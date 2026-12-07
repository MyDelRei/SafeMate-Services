"""Turn the request's base64 string into image bytes ready for OCR.

Steps: base64 decode (raw or data URL) → size limit → format check (by content,
not by the data URL's claim) → full decode → EXIF rotation → min width → upscale.

Every failure raises `AppError` with a §5 response_code. Never logs image data (P14).
"""

import base64
import binascii
import io
import re
from dataclasses import dataclass

from PIL import Image, ImageOps, UnidentifiedImageError

from app.core.config import Settings, get_settings
from app.core.exceptions import AppError, ErrorCode

UPSCALE_FACTOR = 2

# Pillow format name → format we report. iPhone JPEGs are often reported as "MPO".
_ALLOWED_FORMATS: dict[str, str] = {"PNG": "PNG", "JPEG": "JPEG", "MPO": "JPEG", "WEBP": "WEBP"}
_ALLOWED_DATA_URL_MIME: frozenset[str] = frozenset({"image/png", "image/jpeg", "image/jpg", "image/webp"})

_DATA_URL_RE = re.compile(r"^data:(?P<mime>[\w.+-]+/[\w.+-]+)?(?P<params>(;[^,;]*)*?);base64,", re.IGNORECASE)
_WHITESPACE_RE = re.compile(r"\s+")

_EXIF_ORIENTATION = 0x0112
_PNG_MODES: frozenset[str] = frozenset({"1", "L", "LA", "P", "RGB", "RGBA", "I", "I;16"})


@dataclass(frozen=True, slots=True)
class PreparedImage:
    data: bytes  # bytes to give to OCR (original bytes if nothing changed, else PNG)
    format: str  # PNG | JPEG | WEBP — the uploaded format
    size_bytes: int  # decoded upload size
    width: int  # original size (after EXIF rotation)
    height: int
    processed_width: int  # size of `data`
    processed_height: int
    scale: float  # processed / original; divide OCR boxes by this to get original coordinates
    upscaled: bool


def decode_base64(value: str, max_bytes: int) -> bytes:
    """Decode raw base64 or a `data:image/...;base64,` URL. Rejects oversize input before decoding."""
    text = value.strip()
    if text[:5].lower() == "data:":
        match = _DATA_URL_RE.match(text)
        if match is None:
            raise AppError(ErrorCode.INVALID_BASE64, "Data URL must look like data:image/png;base64,...")
        mime = (match.group("mime") or "").lower()
        if mime not in _ALLOWED_DATA_URL_MIME:
            raise AppError(ErrorCode.UNSUPPORTED_FORMAT)
        text = text[match.end() :]

    payload = _WHITESPACE_RE.sub("", text)  # some clients wrap base64 at 76 chars
    if not payload:
        raise AppError(ErrorCode.INVALID_BASE64, "Image data is empty")

    # 4 base64 chars → 3 bytes. Check before decoding so huge input costs nothing.
    if len(payload) * 3 // 4 > max_bytes + 2:
        raise AppError(ErrorCode.IMG_TOO_LARGE)

    payload += "=" * (-len(payload) % 4)  # tolerate missing padding
    try:
        data = base64.b64decode(payload, validate=True)
    except (binascii.Error, ValueError):
        raise AppError(ErrorCode.INVALID_BASE64) from None

    if not data:
        raise AppError(ErrorCode.INVALID_BASE64, "Image data is empty")
    if len(data) > max_bytes:
        raise AppError(ErrorCode.IMG_TOO_LARGE)
    return data


def _looks_like_other_format(data: bytes) -> bool:
    """Known non-image or unsupported container formats Pillow can't open (PDF, HEIC/AVIF, MP4/MOV)."""
    return data.startswith(b"%PDF") or data[4:8] == b"ftyp"


def _open_image(data: bytes, max_pixels: int) -> tuple[Image.Image, str]:
    try:
        img = Image.open(io.BytesIO(data))
    except Image.DecompressionBombError:
        raise AppError(ErrorCode.IMG_TOO_LARGE) from None
    except (UnidentifiedImageError, OSError, ValueError):
        if _looks_like_other_format(data):
            raise AppError(ErrorCode.UNSUPPORTED_FORMAT) from None
        raise AppError(ErrorCode.INVALID_IMAGE) from None

    fmt = _ALLOWED_FORMATS.get(img.format or "")
    if fmt is None:
        raise AppError(ErrorCode.UNSUPPORTED_FORMAT)

    # Header-only size check before decoding pixels.
    if img.width * img.height > max_pixels:
        raise AppError(ErrorCode.IMG_TOO_LARGE)
    if img.width <= 0 or img.height <= 0:
        raise AppError(ErrorCode.INVALID_IMAGE)

    try:
        img.load()  # full decode: catches truncated / corrupt files
    except Image.DecompressionBombError:
        raise AppError(ErrorCode.IMG_TOO_LARGE) from None
    except (OSError, ValueError, SyntaxError):
        raise AppError(ErrorCode.INVALID_IMAGE) from None
    return img, fmt


def prepare_image(value: str, settings: Settings | None = None) -> PreparedImage:
    """base64 string → validated, oriented, possibly upscaled image bytes for OCR."""
    s = settings or get_settings()
    data = decode_base64(value, s.max_image_bytes)
    img, fmt = _open_image(data, s.max_image_pixels)

    needs_reencode = bool(getattr(img, "is_animated", False))  # OCR the first frame only

    if img.getexif().get(_EXIF_ORIENTATION, 1) != 1:  # phone photos can be stored sideways
        img = ImageOps.exif_transpose(img)
        needs_reencode = True

    width, height = img.size
    if width < s.min_image_width:
        raise AppError(
            ErrorCode.IMG_TOO_SMALL,
            f"Image is too small: width must be at least {s.min_image_width} px",
        )

    upscaled = width < s.upscale_below_width
    if upscaled:
        img = img.resize((width * UPSCALE_FACTOR, height * UPSCALE_FACTOR), Image.Resampling.LANCZOS)
        needs_reencode = True

    if needs_reencode:
        if img.mode not in _PNG_MODES:  # e.g. CMYK JPEG can't be saved as PNG
            img = img.convert("RGB")
        buf = io.BytesIO()
        img.save(buf, format="PNG")  # lossless; anaksor reads PNG bytes
        out = buf.getvalue()
    else:
        out = data

    return PreparedImage(
        data=out,
        format=fmt,
        size_bytes=len(data),
        width=width,
        height=height,
        processed_width=img.width,
        processed_height=img.height,
        scale=img.width / width,
        upscaled=upscaled,
    )
