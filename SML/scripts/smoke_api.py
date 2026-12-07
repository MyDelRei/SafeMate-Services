"""End-to-end check of a running SML: login → OCR one image → session → logout.

    python scripts/smoke_api.py                                   # tests/fixtures/images/tg_message.png
    python scripts/smoke_api.py path/to/screenshot.png --detail

Uses SML_BASE_URL, SML_USERNAME, SML_PASSWORD from ~/.safemate/sml.config (or SML_CONFIG).
Prints status codes and counts only (never the token or the password). Standard library only.
"""

import argparse
import base64
import json
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core.config import get_settings

DEFAULT_IMAGE = Path(__file__).resolve().parents[1] / "tests" / "fixtures" / "images" / "tg_message.png"


def call(method: str, url: str, body: dict[str, Any] | None = None, token: str | None = None) -> tuple[int, Any]:
    req = urllib.request.Request(url, method=method, data=json.dumps(body).encode() if body is not None else None)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=120) as resp:
            return resp.status, json.load(resp)
    except urllib.error.HTTPError as err:
        return err.code, json.load(err)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("image", nargs="?", type=Path, default=DEFAULT_IMAGE)
    ap.add_argument("--detail", action="store_true")
    args = ap.parse_args(argv)

    s = get_settings()
    if not s.sml_username or s.sml_password is None:
        sys.exit("SML_USERNAME / SML_PASSWORD are not set in the config file")
    base = s.sml_base_url.rstrip("/")

    status, out = call("GET", f"{base}/health")
    print(f"health      {status} db={out.get('db')}")
    status, out = call(
        "POST",
        f"{base}/api/v1/auth/token",
        {"username": s.sml_username, "password": s.sml_password.get_secret_value()},
    )
    print(f"login       {status} {out.get('response_code', '')}")
    if status != 200:
        return 1
    token = out["data"]["accessToken"]

    body = {"type": "img", "source": "web", "req": base64.b64encode(args.image.read_bytes()).decode()}
    t0 = time.perf_counter()
    status, out = call("POST", f"{base}/api/v1/ocr" + ("?detail=true" if args.detail else ""), body, token)
    ms = round((time.perf_counter() - t0) * 1000)
    if status == 200:
        d = out["data"]
        print(f"ocr         {status} {ms} ms messages={len(d['messages'])} lang={d['lang']} urls={len(d['urls'])}")
    else:
        print(f"ocr         {status} {ms} ms {out.get('response_code')}")

    status, out = call("GET", f"{base}/api/v1/auth/session", token=token)
    print(f"session     {status} expiresAt={out.get('data', {}).get('expiresAt')}")
    status, out = call("POST", f"{base}/api/v1/auth/logout", {}, token)
    print(f"logout      {status} revoked={out.get('data', {}).get('revoked')}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
