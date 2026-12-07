"""JSON logging with a `ref_id` on every line.

Privacy (CLAUDE.md P14): log `ref_id`, sizes, timings and codes only.
Exception messages are NOT written to logs, because they may contain user data;
only the exception type and the stack frames are.
"""

import json
import logging
import sys
import traceback
import uuid
from contextvars import ContextVar
from datetime import UTC, datetime

from starlette.types import ASGIApp, Receive, Scope, Send

_ref_id_var: ContextVar[str | None] = ContextVar("ref_id", default=None)

# Attributes every LogRecord has; anything else came from `extra=`.
_STANDARD_ATTRS: frozenset[str] = frozenset(vars(logging.LogRecord("", 0, "", 0, "", None, None))) | {
    "message",
    "asctime",
    "taskName",
}


def new_ref_id() -> str:
    return str(uuid.uuid4())


def get_ref_id() -> str | None:
    return _ref_id_var.get()


def set_ref_id(ref_id: str | None) -> None:
    _ref_id_var.set(ref_id)


class JsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, object] = {
            "ts": datetime.fromtimestamp(record.created, UTC).isoformat(timespec="milliseconds"),
            "level": record.levelname,
            "logger": record.name,
            "ref_id": get_ref_id(),
            "msg": record.getMessage(),
        }
        for key, value in vars(record).items():
            if key not in _STANDARD_ATTRS and not key.startswith("_"):
                payload[key] = value
        if record.exc_info and record.exc_info[0] is not None:
            payload["exc_type"] = record.exc_info[0].__name__
            # file:line in function only — no source lines, no exception message.
            payload["stack"] = [
                f"{frame.filename}:{frame.lineno} in {frame.name}" for frame in traceback.extract_tb(record.exc_info[2])
            ]
        return json.dumps(payload, default=str)


class _SmlHandler(logging.StreamHandler):
    """Marker class so `setup_logging` can replace its own handler without duplicates."""


def setup_logging(level: str = "INFO") -> None:
    root = logging.getLogger()
    for handler in list(root.handlers):
        if isinstance(handler, _SmlHandler):
            root.removeHandler(handler)
    handler = _SmlHandler(sys.stdout)
    handler.setFormatter(JsonFormatter())
    root.addHandler(handler)
    root.setLevel(level)


class RefIdMiddleware:
    """Gives every HTTP request a new `ref_id`.

    Stored in a context variable (for logs) and in `request.state.ref_id`
    (for error handlers that run after this middleware has returned).
    """

    def __init__(self, app: ASGIApp) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        ref_id = new_ref_id()
        scope.setdefault("state", {})["ref_id"] = ref_id
        token = _ref_id_var.set(ref_id)
        try:
            await self.app(scope, receive, send)
        finally:
            _ref_id_var.reset(token)
