import pytest

from app.core.exceptions import DEFAULT_MESSAGE, HTTP_STATUS, AppError, ErrorCode


@pytest.mark.parametrize("code", list(ErrorCode))
def test_every_code_has_status_and_message(code: ErrorCode) -> None:
    assert code in HTTP_STATUS
    assert DEFAULT_MESSAGE[code]


def test_status_table_matches_contract() -> None:
    assert HTTP_STATUS == {
        ErrorCode.INVALID_REQUEST: 400,
        ErrorCode.INVALID_BASE64: 400,
        ErrorCode.INVALID_IMAGE: 400,
        ErrorCode.UNSUPPORTED_FORMAT: 415,
        ErrorCode.IMG_TOO_LARGE: 413,
        ErrorCode.IMG_TOO_SMALL: 422,
        ErrorCode.IMG_LOW_QUALITY: 422,
        ErrorCode.NO_TEXT_FOUND: 422,
        ErrorCode.INTERNAL_ERROR: 500,
        ErrorCode.UNAUTHORIZED: 401,
        ErrorCode.TOKEN_EXPIRED: 401,
        ErrorCode.INVALID_CREDENTIALS: 401,
        ErrorCode.ACCOUNT_LOCKED: 423,
        ErrorCode.FORBIDDEN: 403,
    }


def test_app_error_defaults() -> None:
    err = AppError(ErrorCode.IMG_TOO_SMALL)
    assert err.code == "IMG_TOO_SMALL"
    assert err.http_status == 422
    assert err.message == "Image is too small"


def test_app_error_overrides() -> None:
    err = AppError(ErrorCode.INVALID_REQUEST, "type must be img", http_status=400)
    assert err.message == "type must be img"
    assert err.http_status == 400
