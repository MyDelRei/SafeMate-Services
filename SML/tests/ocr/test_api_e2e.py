"""End-to-end: real lifespan, real model, real login on the test database, real screenshots.
Skipped without weights or without the test database."""

import base64
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import create_app
from tests.dbtest import TEST_PASSWORD, open_test_pool, require_test_db, temp_user, test_settings

FIXTURES = Path(__file__).parents[1] / "fixtures" / "images"

pytestmark = pytest.mark.skipif(
    not any(get_settings().anaksor_home.glob("*/*.safetensors")),
    reason="OCR weights not downloaded",
)


@pytest.fixture(scope="module")
def client() -> TestClient:
    require_test_db()
    with pytest.MonkeyPatch.context() as mp, open_test_pool() as pool, temp_user(pool) as username:
        mp.setenv("SML_DB_NAME", test_settings().sml_db_test_name)  # lifespan uses sml_test, never sml
        get_settings.cache_clear()
        try:
            with TestClient(create_app()) as c:  # `with` runs the lifespan → loads the model once
                resp = c.post("/api/v1/auth/token", json={"username": username, "password": TEST_PASSWORD})
                c.headers["Authorization"] = "Bearer " + resp.json()["data"]["accessToken"]
                yield c
        finally:
            get_settings.cache_clear()


def post(client: TestClient, name: str, detail: bool = False) -> dict:
    req = base64.b64encode((FIXTURES / name).read_bytes()).decode()
    url = "/api/v1/ocr" + ("?detail=true" if detail else "")
    resp = client.post(url, json={"type": "img", "req": req, "source": "web"})
    assert resp.status_code == 200, resp.json()
    return resp.json()["data"]


def test_lifespan_loads_engine_once(client: TestClient) -> None:
    engine = client.app.state.ocr_engine
    post(client, "tg_message.png")
    assert client.app.state.ocr_engine is engine


def test_tg_forwarded_file(client: TestClient) -> None:
    data = post(client, "tg_forwarded_file.png")
    msgs = data["messages"]
    assert len(msgs) == 4
    incoming = [m for m in msgs if m["side"] == "incoming"]
    assert [m["text"] for m in incoming] == ["okie bong", "[FILE]"]
    assert incoming[1]["forwarded"] is True
    assert msgs[1]["quote"].startswith("hm let's ask your team again")
    assert data["textForModel"] == "okie bong\n[FILE]"
    assert data["signals"] == {"unknownContact": True, "forwarded": True, "hasAttachment": True, "hasUrl": False}
    assert data["files"][0]["name"] == "260120_STA_EM...ACCOUNT.docx.z"
    assert data["files"][0]["size"] == "22.1 MB"
    assert data["quality"]["truncated"] is True


def test_tg_forwarded_file_detail(client: TestClient) -> None:
    data = post(client, "tg_forwarded_file.png", detail=True)
    assert "Add to Contacts" in data["rawText"]
    assert {"text": "Add to Contacts", "reason": "unknown_contact"} in data["removedLines"]
    assert len(data["droppedLines"]) == data["quality"]["droppedLines"]


def test_upscaled_ad(client: TestClient) -> None:
    data = post(client, "scam1.png", detail=True)
    assert data["urls"][0]["raw"] == "inf.gov.refund-claim"
    assert data["urls"][0]["validTld"] is False
    assert data["quality"]["upscaled"] is True
    assert data["meta"]["image"] == {"width": 335, "height": 597}
    assert max(x for ln in data["lines"] for x, _ in ln["box"]) <= 335  # original-image pixels


def test_user_error_too_small(client: TestClient) -> None:
    req = base64.b64encode((FIXTURES / "user_error.png").read_bytes()).decode()
    resp = client.post("/api/v1/ocr", json={"type": "img", "req": req, "source": "web"})
    assert resp.status_code == 422
    assert resp.json()["response_code"] == "IMG_TOO_SMALL"


def test_khmer(client: TestClient) -> None:
    data = post(client, "tg_message.png")
    assert data["lang"] == "kh"
    assert data["messages"][0]["side"] == "outgoing"
    assert data["textForModelSource"] == "all"
