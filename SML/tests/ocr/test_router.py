"""HTTP tests for POST /api/v1/ocr with a fake engine (no model loaded)."""

import base64
import uuid

import pytest
from fastapi.testclient import TestClient

from app.core.exceptions import AppError, ErrorCode
from app.main import create_app
from app.modules.auth.dependencies import get_principal
from app.modules.ocr.dependencies import get_ocr_engine
from tests.ocr.fakes import PRINCIPAL, FakeEngine, png_b64, raw_result

URL = "/api/v1/ocr"


def client_with(engine: FakeEngine) -> TestClient:
    app = create_app()
    app.dependency_overrides[get_ocr_engine] = lambda: engine
    app.dependency_overrides[get_principal] = lambda: PRINCIPAL  # auth itself: tests/auth
    # No `with` block → lifespan (real model) is not run.
    return TestClient(app, raise_server_exceptions=False)


@pytest.fixture
def client() -> TestClient:
    return client_with(FakeEngine())


def body(**overrides: object) -> dict[str, object]:
    return {"type": "img", "req": png_b64(), "source": "web", **overrides}


def test_success_shape(client: TestClient) -> None:
    resp = client.post(URL, json=body())
    assert resp.status_code == 200
    out = resp.json()
    assert set(out) == {"status", "ref_id", "data"}
    assert out["status"] == 0
    uuid.UUID(out["ref_id"])
    data = out["data"]
    assert set(data) == {
        "messages", "textForModel", "textForModelSource", "urls", "files", "signals", "lang", "quality", "meta",
    }  # fmt: skip
    assert "box" not in str(data)  # compact: no boxes


def test_detail_query(client: TestClient) -> None:
    data = client.post(URL + "?detail=true", json=body()).json()["data"]
    assert {"rawText", "lines", "removedLines", "droppedLines"} <= set(data)
    assert "box" in data["lines"][0]


def test_detail_false_is_compact(client: TestClient) -> None:
    data = client.post(URL + "?detail=false", json=body()).json()["data"]
    assert "lines" not in data


def test_data_url_and_mobile(client: TestClient) -> None:
    resp = client.post(URL, json=body(req="data:image/png;base64," + png_b64(), source="mobile"))
    assert resp.status_code == 200


@pytest.mark.parametrize(
    "payload",
    [
        {"type": "pdf", "req": "x", "source": "web"},
        {"type": "img", "req": "x", "source": "ios"},
        {"type": "img", "req": "", "source": "web"},
        {"type": "img", "source": "web"},
        {},
    ],
)
def test_invalid_request(client: TestClient, payload: dict[str, object]) -> None:
    resp = client.post(URL, json=payload)
    assert resp.status_code == 400
    assert resp.json()["response_code"] == "INVALID_REQUEST"


@pytest.mark.parametrize(
    ("req", "status", "code"),
    [
        ("!!!notbase64", 400, "INVALID_BASE64"),
        ("aGVsbG8gd29ybGQ=", 400, "INVALID_IMAGE"),
        (png_b64(fmt="GIF"), 415, "UNSUPPORTED_FORMAT"),
        (png_b64(150, 400), 422, "IMG_TOO_SMALL"),
    ],
)
def test_image_errors(client: TestClient, req: str, status: int, code: str) -> None:
    resp = client.post(URL, json=body(req=req))
    assert resp.status_code == status
    out = resp.json()
    assert out["status"] == -1
    assert out["response_code"] == code


def test_user_error_image_rejected_before_ocr() -> None:
    from pathlib import Path

    engine = FakeEngine()
    data = (Path(__file__).parents[1] / "fixtures" / "images" / "user_error.png").read_bytes()
    resp = client_with(engine).post(URL, json=body(req=base64.b64encode(data).decode()))
    assert resp.status_code == 422
    out = resp.json()
    assert out == {
        "status": -1,
        "ref_id": out["ref_id"],
        "message": "Image is too small: width must be at least 200 px",
        "response_code": "IMG_TOO_SMALL",
    }
    assert engine.calls == []  # rejected before OCR


def test_no_text_found() -> None:
    resp = client_with(FakeEngine(raw_result([]))).post(URL, json=body())
    assert resp.status_code == 422
    assert resp.json()["response_code"] == "NO_TEXT_FOUND"


def test_engine_app_error() -> None:
    resp = client_with(FakeEngine(error=AppError(ErrorCode.INVALID_IMAGE))).post(URL, json=body())
    assert resp.status_code == 400
    assert resp.json()["response_code"] == "INVALID_IMAGE"


def test_engine_crash_is_internal_error() -> None:
    resp = client_with(FakeEngine(error=RuntimeError("boom"))).post(URL, json=body())
    assert resp.status_code == 500
    assert resp.json()["response_code"] == "INTERNAL_ERROR"


def test_engine_not_loaded() -> None:
    app = create_app()  # no lifespan, no engine override
    app.dependency_overrides[get_principal] = lambda: PRINCIPAL
    client = TestClient(app, raise_server_exceptions=False)
    resp = client.post(URL, json=body())
    assert resp.status_code == 500
    assert resp.json()["response_code"] == "INTERNAL_ERROR"


def test_ref_id_new_per_request(client: TestClient) -> None:
    a = client.post(URL, json=body()).json()["ref_id"]
    b = client.post(URL, json=body()).json()["ref_id"]
    assert a != b


def test_no_token_is_401() -> None:
    client = TestClient(create_app(), raise_server_exceptions=False)  # real auth, no database needed
    resp = client.post(URL, json=body())
    assert resp.status_code == 401
    assert resp.json()["response_code"] == "UNAUTHORIZED"


def test_openapi_lists_endpoint(client: TestClient) -> None:
    assert URL in client.get("/openapi.json").json()["paths"]
