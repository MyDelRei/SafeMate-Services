"""HTTP tests for GET /health (no model loaded)."""

import pytest
from fastapi.testclient import TestClient

from app.main import create_app
from app.modules.health import router as health_router
from tests.ocr.fakes import FakeEngine


@pytest.fixture(autouse=True)
def db_up(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(health_router, "db_ok", lambda pool: True)


def client(engine: object | None) -> TestClient:
    app = create_app()
    # No `with` block → lifespan (real model) is not run; set the engine by hand.
    app.state.ocr_engine = engine
    return TestClient(app, raise_server_exceptions=False)


def test_ok_when_model_loaded() -> None:
    engine = FakeEngine()
    resp = client(engine).get("/health")
    assert resp.status_code == 200
    assert resp.json() == {"status": "ok", "model": engine.info, "db": "ok"}


def test_503_when_model_not_loaded() -> None:
    resp = client(None).get("/health")
    assert resp.status_code == 503
    assert resp.json() == {"status": "loading", "model": None, "db": None}


def test_503_when_db_down(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(health_router, "db_ok", lambda pool: False)
    engine = FakeEngine()
    resp = client(engine).get("/health")
    assert resp.status_code == 503
    assert resp.json() == {"status": "degraded", "model": engine.info, "db": "down"}


def test_health_is_public() -> None:
    assert client(FakeEngine()).get("/health").status_code == 200  # no Authorization header


def test_no_image_or_text_in_response() -> None:
    body = client(FakeEngine()).get("/health").text
    assert "req" not in body and "messages" not in body
