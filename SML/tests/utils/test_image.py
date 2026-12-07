import base64
import io

import pytest
from PIL import Image

from app.core.config import Settings
from app.core.exceptions import AppError, ErrorCode
from app.utils.image import PreparedImage, decode_base64, prepare_image


@pytest.fixture
def settings() -> Settings:
    # Fixed values so tests don't depend on the developer's sml.config
    return Settings(
        _env_file=None,  # type: ignore[call-arg]
        max_image_mb=1,
        max_image_pixels=10_000_000,
        min_image_width=200,
        upscale_below_width=600,
    )


def image_bytes(width: int = 800, height: int = 400, fmt: str = "PNG", mode: str = "RGB", **save: object) -> bytes:
    buf = io.BytesIO()
    Image.new(mode, (width, height), "white").save(buf, format=fmt, **save)
    return buf.getvalue()


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode()


def expect(code: ErrorCode, value: str, settings: Settings) -> AppError:
    with pytest.raises(AppError) as exc_info:
        prepare_image(value, settings)
    assert exc_info.value.code == code
    return exc_info.value


def processed(result: PreparedImage) -> Image.Image:
    return Image.open(io.BytesIO(result.data))


# ---------- success ----------


@pytest.mark.parametrize("fmt", ["PNG", "JPEG", "WEBP"])
def test_accepts_supported_formats(fmt: str, settings: Settings) -> None:
    result = prepare_image(b64(image_bytes(fmt=fmt)), settings)
    assert result.format == fmt
    assert (result.width, result.height) == (800, 400)


@pytest.mark.parametrize("mime", ["image/png", "image/jpeg", "image/jpg", "image/webp", "IMAGE/PNG"])
def test_accepts_data_url(mime: str, settings: Settings) -> None:
    result = prepare_image(f"data:{mime};base64,{b64(image_bytes())}", settings)
    assert result.format == "PNG"  # content decides, not the data URL's claim


def test_data_url_with_extra_params(settings: Settings) -> None:
    assert prepare_image(f"data:image/png;name=a.png;base64,{b64(image_bytes())}", settings).format == "PNG"


def test_accepts_wrapped_base64_and_surrounding_whitespace(settings: Settings) -> None:
    raw = b64(image_bytes())
    wrapped = "\n".join(raw[i : i + 76] for i in range(0, len(raw), 76))
    assert prepare_image(f"  {wrapped}\n", settings).format == "PNG"


def test_accepts_missing_padding(settings: Settings) -> None:
    raw = b64(image_bytes())
    assert prepare_image(raw.rstrip("="), settings).format == "PNG"


def test_unchanged_image_keeps_original_bytes(settings: Settings) -> None:
    data = image_bytes(800, 400, "JPEG")
    result = prepare_image(b64(data), settings)
    assert result.data == data
    assert result.size_bytes == len(data)
    assert result.upscaled is False
    assert result.scale == 1.0


# ---------- upscale (P12) ----------


def test_upscales_below_threshold(settings: Settings) -> None:
    result = prepare_image(b64(image_bytes(335, 597)), settings)  # real sample size
    assert result.upscaled is True
    assert result.scale == 2.0
    assert (result.width, result.height) == (335, 597)
    assert (result.processed_width, result.processed_height) == (670, 1194)
    img = processed(result)
    assert img.format == "PNG"
    assert img.size == (670, 1194)


@pytest.mark.parametrize(("width", "upscaled"), [(599, True), (600, False)])
def test_upscale_boundary(width: int, upscaled: bool, settings: Settings) -> None:
    assert prepare_image(b64(image_bytes(width, 300)), settings).upscaled is upscaled


@pytest.mark.parametrize("mode", ["RGBA", "L", "P", "CMYK"])
def test_upscale_handles_color_modes(mode: str, settings: Settings) -> None:
    fmt = "JPEG" if mode == "CMYK" else "PNG"
    result = prepare_image(b64(image_bytes(300, 300, fmt, mode)), settings)
    assert processed(result).size == (600, 600)


def test_exif_rotation_applied(settings: Settings) -> None:
    exif = Image.Exif()
    exif[0x0112] = 6  # rotate 90°
    result = prepare_image(b64(image_bytes(300, 700, "JPEG", exif=exif)), settings)
    assert (result.width, result.height) == (700, 300)  # 700 ≥ min width, no upscale
    assert result.upscaled is False
    assert processed(result).size == (700, 300)


def test_animated_webp_uses_first_frame(settings: Settings) -> None:
    frames = [Image.new("RGB", (800, 400), c) for c in ("white", "black")]
    buf = io.BytesIO()
    frames[0].save(buf, format="WEBP", save_all=True, append_images=frames[1:])
    result = prepare_image(b64(buf.getvalue()), settings)
    img = processed(result)
    assert img.format == "PNG"
    assert getattr(img, "n_frames", 1) == 1


# ---------- INVALID_BASE64 ----------


@pytest.mark.parametrize(
    "value",
    [
        "",
        "   \n",
        "not base64 !!!",
        "abc$def",
        "data:image/png;base64,",
        "data:image/png,iVBORw0KGgo",  # missing ;base64
        "data:;base64",
    ],
)
def test_invalid_base64(value: str, settings: Settings) -> None:
    expect(ErrorCode.INVALID_BASE64, value, settings)


# ---------- UNSUPPORTED_FORMAT ----------


@pytest.mark.parametrize("fmt", ["GIF", "BMP", "TIFF"])
def test_unsupported_image_format(fmt: str, settings: Settings) -> None:
    expect(ErrorCode.UNSUPPORTED_FORMAT, b64(image_bytes(fmt=fmt)), settings)


@pytest.mark.parametrize(
    "data",
    [
        b"%PDF-1.7\n1 0 obj <<>> endobj\n",
        b"\x00\x00\x00\x18ftypheic\x00\x00\x00\x00mif1heic",  # iPhone HEIC
        b"\x00\x00\x00\x18ftypmp42\x00\x00\x00\x00isommp42",  # MP4 video
    ],
)
def test_unsupported_non_image_files(data: bytes, settings: Settings) -> None:
    expect(ErrorCode.UNSUPPORTED_FORMAT, b64(data), settings)


@pytest.mark.parametrize("mime", ["image/gif", "application/pdf", "video/mp4", "text/plain"])
def test_unsupported_data_url_mime(mime: str, settings: Settings) -> None:
    expect(ErrorCode.UNSUPPORTED_FORMAT, f"data:{mime};base64,{b64(image_bytes())}", settings)


# ---------- INVALID_IMAGE ----------


def test_random_bytes_are_invalid_image(settings: Settings) -> None:
    expect(ErrorCode.INVALID_IMAGE, b64(b"hello, this is not an image at all"), settings)


@pytest.mark.parametrize("fmt", ["PNG", "JPEG"])
def test_truncated_image(fmt: str, settings: Settings) -> None:
    data = image_bytes(800, 400, fmt)
    expect(ErrorCode.INVALID_IMAGE, b64(data[: len(data) // 2]), settings)


# ---------- IMG_TOO_LARGE ----------


def test_too_large_bytes(settings: Settings) -> None:
    data = image_bytes(800, 400) + b"\x00" * (1024 * 1024)  # > 1 MB limit
    expect(ErrorCode.IMG_TOO_LARGE, b64(data), settings)


def test_too_large_rejected_before_decoding() -> None:
    # Not valid base64 at all — proves the size check runs first.
    with pytest.raises(AppError) as exc_info:
        decode_base64("!" * 2_000_000, max_bytes=1024 * 1024)
    assert exc_info.value.code == ErrorCode.IMG_TOO_LARGE


def test_exactly_at_byte_limit_is_ok() -> None:
    data = b"\x01" * 3000
    assert decode_base64(b64(data), max_bytes=3000) == data


def test_too_many_pixels(settings: Settings) -> None:
    # Small file (solid color compresses well) but 4000 × 3000 = 12 M px > 10 M limit.
    expect(ErrorCode.IMG_TOO_LARGE, b64(image_bytes(4000, 3000)), settings)


# ---------- IMG_TOO_SMALL ----------


def test_too_small(settings: Settings) -> None:
    err = expect(ErrorCode.IMG_TOO_SMALL, b64(image_bytes(199, 400)), settings)
    assert err.http_status == 422
    assert "200" in err.message


def test_min_width_boundary_ok(settings: Settings) -> None:
    assert prepare_image(b64(image_bytes(200, 400)), settings).width == 200


def test_too_small_checked_after_exif_rotation(settings: Settings) -> None:
    exif = Image.Exif()
    exif[0x0112] = 6  # stored 400 × 150, displayed 150 × 400
    expect(ErrorCode.IMG_TOO_SMALL, b64(image_bytes(400, 150, "JPEG", exif=exif)), settings)


# ---------- real fixtures ----------


def test_real_user_error_image_too_small(settings: Settings) -> None:
    from pathlib import Path

    data = (Path(__file__).parents[1] / "fixtures" / "images" / "user_error.png").read_bytes()  # 154 × 110
    err = expect(ErrorCode.IMG_TOO_SMALL, b64(data), settings)
    assert err.http_status == 422


@pytest.mark.parametrize(
    ("name", "upscaled"),
    [("scam1.png", True), ("tg_forwarded_file.png", False), ("tg_message.png", False)],
)
def test_real_fixtures(name: str, upscaled: bool, settings: Settings) -> None:
    from pathlib import Path

    data = (Path(__file__).parents[1] / "fixtures" / "images" / name).read_bytes()
    big = settings.model_copy(update={"max_image_mb": 10})
    result = prepare_image(b64(data), big)
    assert result.format == "PNG"
    assert result.upscaled is upscaled
