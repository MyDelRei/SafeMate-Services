"""Application errors. Every expected failure is an `AppError` with a `response_code`."""

from enum import StrEnum


class ErrorCode(StrEnum):
    INVALID_REQUEST = "INVALID_REQUEST"
    INVALID_BASE64 = "INVALID_BASE64"
    INVALID_IMAGE = "INVALID_IMAGE"
    UNSUPPORTED_FORMAT = "UNSUPPORTED_FORMAT"
    IMG_TOO_LARGE = "IMG_TOO_LARGE"
    IMG_TOO_SMALL = "IMG_TOO_SMALL"
    IMG_LOW_QUALITY = "IMG_LOW_QUALITY"
    NO_TEXT_FOUND = "NO_TEXT_FOUND"
    INTERNAL_ERROR = "INTERNAL_ERROR"
    # auth (Claude.md §12)
    UNAUTHORIZED = "UNAUTHORIZED"
    TOKEN_EXPIRED = "TOKEN_EXPIRED"
    INVALID_CREDENTIALS = "INVALID_CREDENTIALS"
    ACCOUNT_LOCKED = "ACCOUNT_LOCKED"
    FORBIDDEN = "FORBIDDEN"


# CLAUDE.md §5 response_code table
HTTP_STATUS: dict[ErrorCode, int] = {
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

DEFAULT_MESSAGE: dict[ErrorCode, str] = {
    ErrorCode.INVALID_REQUEST: "Invalid request",
    ErrorCode.INVALID_BASE64: "Image is not valid base64",
    ErrorCode.INVALID_IMAGE: "File is not a readable image",
    ErrorCode.UNSUPPORTED_FORMAT: "Image format must be PNG, JPEG or WEBP",
    ErrorCode.IMG_TOO_LARGE: "Image is too large",
    ErrorCode.IMG_TOO_SMALL: "Image is too small",
    ErrorCode.IMG_LOW_QUALITY: "Bad quality image",
    ErrorCode.NO_TEXT_FOUND: "No text found in image",
    ErrorCode.INTERNAL_ERROR: "Internal error",
    ErrorCode.UNAUTHORIZED: "Missing or invalid access token",
    ErrorCode.TOKEN_EXPIRED: "Session expired after inactivity: request a new token",
    ErrorCode.INVALID_CREDENTIALS: "Invalid username or password",
    ErrorCode.ACCOUNT_LOCKED: "Too many failed logins: account temporarily locked",
    ErrorCode.FORBIDDEN: "Not allowed to use this endpoint",
}


class AppError(Exception):
    """An expected error that maps to an error response.

    `message` is sent to the client. Never put extracted text, base64,
    or other user data in it (CLAUDE.md P14).
    """

    def __init__(
        self,
        code: ErrorCode,
        message: str | None = None,
        http_status: int | None = None,
        headers: dict[str, str] | None = None,
    ) -> None:
        self.code = code
        self.headers = headers
        self.message = message or DEFAULT_MESSAGE[code]
        self.http_status = http_status or HTTP_STATUS[code]
        super().__init__(f"{self.code}: {self.message}")
