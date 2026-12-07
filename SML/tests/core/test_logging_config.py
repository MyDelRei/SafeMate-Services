import json
import logging

from app.core.logging_config import JsonFormatter, get_ref_id, set_ref_id, setup_logging


def make_record(msg: str = "hello", exc_info: object = None, **extra: object) -> logging.LogRecord:
    record = logging.LogRecord("test", logging.INFO, __file__, 1, msg, None, exc_info)  # type: ignore[arg-type]
    for key, value in extra.items():
        setattr(record, key, value)
    return record


def test_json_line_has_ref_id_and_extras() -> None:
    set_ref_id("ref-123")
    try:
        line = JsonFormatter().format(make_record("ocr done", ocr_ms=820, response_code="OK"))
    finally:
        set_ref_id(None)
    data = json.loads(line)
    assert data["ref_id"] == "ref-123"
    assert data["msg"] == "ocr done"
    assert data["level"] == "INFO"
    assert data["ocr_ms"] == 820
    assert data["response_code"] == "OK"


def test_ref_id_none_outside_request() -> None:
    assert get_ref_id() is None
    assert json.loads(JsonFormatter().format(make_record()))["ref_id"] is None


def test_exception_message_not_logged() -> None:
    # P14: exception messages may contain user text; only type + stack are logged.
    try:
        raise ValueError("secret extracted text 012 345 678")
    except ValueError:
        import sys

        line = JsonFormatter().format(make_record("failed", exc_info=sys.exc_info()))
    data = json.loads(line)
    assert data["exc_type"] == "ValueError"
    assert "stack" in data
    assert "secret" not in line


def test_setup_logging_is_idempotent() -> None:
    root = logging.getLogger()
    before = len(root.handlers)
    setup_logging("INFO")
    setup_logging("DEBUG")
    try:
        assert len(root.handlers) == before + 1
        assert root.level == logging.DEBUG
    finally:
        root.removeHandler(root.handlers[-1])
