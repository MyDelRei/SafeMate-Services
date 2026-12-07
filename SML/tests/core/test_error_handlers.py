import uuid
from typing import Literal

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pydantic import BaseModel

from app.core.error_handlers import register_error_handlers
from app.core.exceptions import AppError, ErrorCode
from app.core.logging_config import RefIdMiddleware, get_ref_id

ERROR_KEYS = {"status", "ref_id", "message", "response_code"}


class Body(BaseModel):
    type: Literal["img"]
    req: str


def build_app() -> FastAPI:
    app = FastAPI()
    app.add_middleware(RefIdMiddleware)
    register_error_handlers(app)

    @app.post("/echo")
    def echo(body: Body) -> dict[str, bool]:
        return {"ok": True}

    @app.get("/app-error")
    def app_error() -> None:
        raise AppError(ErrorCode.IMG_TOO_SMALL)

    @app.get("/ref-in-error")
    def ref_in_error() -> None:
        # Puts the ref_id seen inside the endpoint into the message.
        raise AppError(ErrorCode.INVALID_REQUEST, message=get_ref_id())

    @app.get("/boom")
    def boom() -> None:
        raise RuntimeError("secret extracted text")

    @app.get("/ref")
    def ref() -> dict[str, str | None]:
        return {"ref_id": get_ref_id()}

    return app


@pytest.fixture
def client() -> TestClient:
    return TestClient(build_app(), raise_server_exceptions=False)


def assert_error(resp, http_status: int, code: str) -> dict:
    assert resp.status_code == http_status
    data = resp.json()
    assert set(data) == ERROR_KEYS
    assert data["status"] == -1
    assert data["response_code"] == code
    uuid.UUID(data["ref_id"])
    return data


def test_app_error(client: TestClient) -> None:
    data = assert_error(client.get("/app-error"), 422, "IMG_TOO_SMALL")
    assert data["message"] == "Image is too small"


def test_validation_error_is_400_and_does_not_echo_input(client: TestClient) -> None:
    secret = "iVBORw0KGgoSECRETBASE64"
    resp = client.post("/echo", json={"type": "pdf", "req": secret})
    data = assert_error(resp, 400, "INVALID_REQUEST")
    assert "type" in data["message"]
    assert secret not in resp.text


def test_missing_field(client: TestClient) -> None:
    data = assert_error(client.post("/echo", json={"type": "img"}), 400, "INVALID_REQUEST")
    assert "req" in data["message"]


def test_malformed_json(client: TestClient) -> None:
    resp = client.post("/echo", content=b"{not json", headers={"content-type": "application/json"})
    assert_error(resp, 400, "INVALID_REQUEST")


def test_unknown_route(client: TestClient) -> None:
    assert_error(client.get("/nope"), 404, "INVALID_REQUEST")


def test_method_not_allowed(client: TestClient) -> None:
    assert_error(client.get("/echo"), 405, "INVALID_REQUEST")


def test_unhandled_error_hides_details(client: TestClient) -> None:
    resp = client.get("/boom")
    data = assert_error(resp, 500, "INTERNAL_ERROR")
    assert data["message"] == "Internal error"
    assert "secret" not in resp.text
    assert "Traceback" not in resp.text


def test_ref_id_same_inside_request_and_in_response(client: TestClient) -> None:
    data = assert_error(client.get("/ref-in-error"), 400, "INVALID_REQUEST")
    assert data["message"] == data["ref_id"]


def test_ref_id_new_per_request_and_cleared_after(client: TestClient) -> None:
    a = client.get("/ref").json()["ref_id"]
    b = client.get("/ref").json()["ref_id"]
    uuid.UUID(a)
    assert a != b
    assert get_ref_id() is None


def test_success_passes_through(client: TestClient) -> None:
    resp = client.post("/echo", json={"type": "img", "req": "abc"})
    assert resp.status_code == 200
    assert resp.json() == {"ok": True}
