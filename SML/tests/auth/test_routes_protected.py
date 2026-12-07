"""Every API route needs a token, except an explicit public list (Claude.md §12).

Checked by behaviour, not FastAPI internals: every operation in the OpenAPI spec is
called without a token and must answer 401 (no database needed — rejected before it).
"""

import pytest
from fastapi.testclient import TestClient

from app.main import create_app

PUBLIC = {("post", "/api/v1/auth/token"), ("get", "/health")}


def _spec() -> dict:
    return TestClient(create_app()).get("/openapi.json").json()


def _operations() -> list[tuple[str, str]]:
    return [(m, p) for p, ops in _spec()["paths"].items() for m in ops]


def test_public_list_is_current() -> None:
    assert set(_operations()) >= PUBLIC


@pytest.mark.parametrize(("method", "path"), [op for op in _operations() if op not in PUBLIC])
def test_route_rejects_missing_token(method: str, path: str) -> None:
    client = TestClient(create_app(), raise_server_exceptions=False)
    body = {"type": "img", "req": "x", "source": "web"} if method == "post" else None
    resp = client.request(method.upper(), path, json=body)
    assert resp.status_code == 401, f"{method.upper()} {path} answered {resp.status_code} without a token"
    assert resp.json()["response_code"] == "UNAUTHORIZED"
    assert resp.headers["www-authenticate"].startswith("Bearer")


@pytest.mark.parametrize(("method", "path"), [op for op in _operations() if op not in PUBLIC])
def test_route_documents_bearer(method: str, path: str) -> None:
    assert _spec()["paths"][path][method]["security"] == [{"HTTPBearer": []}]


def test_openapi_has_bearer_scheme() -> None:
    assert _spec()["components"]["securitySchemes"]["HTTPBearer"]["scheme"] == "bearer"
