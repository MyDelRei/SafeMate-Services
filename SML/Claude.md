# CLAUDE.md — SML (Safemate ML Service)

> Read this file fully before changing code. If a request conflicts with it, ask first.
> Last updated: 2026-12-07 (config moved to ~/.safemate/sml.config)

---

## 1. Project

**SML** is the ML API for **Safemate**, a scam detection app (university thesis, team of 5).

Users upload a **screenshot of a message or social post** (Telegram, Messenger, SMS, Facebook…).
SML:

1. **OCR + text processing** — read the text (Khmer + English), split it into messages, find links/files/UI signals ← **✅ built (v1)**
2. **Docker** — package the API so Spring Boot can call it ← **✅ built (§10)**
3. **Auth** — bearer token per request, sessions in PostgreSQL, 5-min idle expiry ← **✅ built (§12)**
4. **Scam model** — score the text for scam risk ← **not designed yet, do not build**

The only caller is a **Spring Boot** backend.

---

## 2. Scope

### Done
- `core/` — config, JSON logging with `ref_id`, errors
- `utils/image.py` — base64 decode, validation, EXIF rotation, upscale
- `modules/ocr/` — engine (anaksor), service, `POST /api/v1/ocr`
- `modules/text_processing/` — junk filter, UI noise, message grouping, side detection, links/files, language
- `scripts/eval_ocr.py` — OCR report (confidence, timing, CER)
- `modules/health/` — `GET /health` (Docker HEALTHCHECK, SMD readiness)
- `Dockerfile`, `.dockerignore` (§10)
- `modules/auth/` + PostgreSQL `sml` database — login, bearer tokens, sessions, permissions, audit (§12)
- 311 tests (unit + HTTP + real test database + end-to-end with the real model)

### Do NOT build (not designed yet)
- Scam model, scam types, scores, severity, advice
- Database, dataset, labeling
- `/api/v1/analyze` or any response format beyond the OCR endpoint

If a task seems to need any of these, **stop and ask**.

---

## 3. Input reality (from real samples)

| # | Problem | Example | How it's handled |
|---|---|---|---|
| P1 | Many apps, themes, devices | Telegram dark, SMS light, pink Telegram | No app templates. OCR full image; layout from box positions only. |
| P2 | UI noise mixed with message text | `last seen recently`, `2:37 PM`, `9:26 in the morning`, `Today`, `December 6`, `Unread Messages`, `Add to Contacts`, FB nav | `ui_noise.py`: whole-part matches only (EN + a few KH). Removed text kept in `removedLines` with a reason. |
| P3 | Several messages / speakers | Telegram chat with the user's replies | `layout.py` groups lines into `messages[]`, sets `side` by position or read ticks. Sides only when the image looks like a chat. |
| P4 | Long text | Facebook post | No length limit. |
| P5 | Very short text | One Khmer line | Still a message. Short Khmer replies (`ចា៎`) are not treated as junk. |
| P6 | Links, typos, fake TLDs | `telegarm.im`, `Telegarn.com`, `inf.gov.refund-claim` | `splitter.py`; unknown TLD kept only with a scam keyword → `validTld=false`. |
| P7 | File attachments shown as names | `260120_STA_EM...ACCOUNT.docx.z` | File card → `[FILE]` in message, entry in `files[]` with size, double extension, truncation. |
| P8 | Truncated / blurred / overlapped text | `...`, text behind chat header | Accepted. `truncated=true`; text behind the header removed as `header`. |
| P9 | User drawings over text | pink circles | Lower confidence expected; not rejected. |
| P10 | Photos inside posts | dog photo | Ignored; text only. |
| P11 | Emoji | 🎉 🙏 | Never breaks processing; emoji-only lines dropped as `no_text`. |
| P12 | Image sizes vary | 154 → 1290 px wide | Reject < `MIN_IMAGE_WIDTH` (`IMG_TOO_SMALL`); upscale ×2 < `UPSCALE_BELOW_WIDTH`. |
| P13 | Out-of-scope images | photo with no text, official letter | No text → `NO_TEXT_FOUND`. Document detection = later. |
| P14 | Private data in images | names, faces, phone numbers | **Never** log image data or extracted text. Logs carry counts/timings only. |
| P15 | Terminal can't render Khmer (◌) | dev | Check Khmer in JSON files / API responses. |

---

## 4. Structure

```
SML/
├── app/
│   ├── main.py                    # create_app(); lifespan loads OcrEngine once; RefIdMiddleware; error handlers
│   ├── core/
│   │   ├── config.py              # Settings from ~/.safemate/sml.config (+ env), get_settings() cached
│   │   ├── logging_config.py      # JSON logs, ref_id contextvar, RefIdMiddleware
│   │   ├── exceptions.py          # ErrorCode, AppError, HTTP status + default messages
│   │   ├── error_handlers.py      # every error → {status:-1, ref_id, message, response_code}
│   │   ├── db.py                  # psycopg ConnectionPool, startup schema check, db_ok()
│   │   └── response.py            # CamelModel (snake_case ↔ camelCase)
│   ├── modules/
│   │   ├── auth/                  # §12
│   │   │   ├── router.py          # POST /token · GET /session · POST /logout
│   │   │   ├── dependencies.py    # get_principal (Bearer), require_permission("…")
│   │   │   ├── service.py         # login, authenticate, authorize, logout
│   │   │   ├── repository.py      # ONLY auth file with SQL
│   │   │   ├── security.py        # scrypt hashing, token generation, SHA-256 token hash
│   │   │   └── schemas.py         # TokenRequest, TokenData, SessionData, Principal
│   │   ├── health/router.py       # GET /health (public)
│   │   ├── ocr/
│   │   │   ├── router.py          # POST /api/v1/ocr (?detail)
│   │   │   ├── schemas.py         # OcrRequest, OcrData, OcrSuccessResponse
│   │   │   ├── service.py         # prepare_image → engine → text_processing → OcrData
│   │   │   ├── engine.py          # ONLY file that imports anaksor; thread lock; no downloads
│   │   │   └── dependencies.py    # engine from app.state, ref_id
│   │   ├── text_processing/       # pure functions, no I/O, no models
│   │   │   ├── service.py         # process(lines, width, height) — only entry point
│   │   │   ├── types.py           # dataclasses + TextConfig (layout thresholds)
│   │   │   ├── normalize.py       # NFC, UI keys, truncation, char counting
│   │   │   ├── junk.py            # avatar letters, badges, edge fragments
│   │   │   ├── ui_noise.py        # timestamps, dates, UI phrases, signals
│   │   │   ├── layout.py          # header zone, grouping, quotes, side
│   │   │   ├── splitter.py        # urls, files, [URL]/[FILE] masking
│   │   │   └── language.py        # en | kh | mixed
│   │   ├── scam/                  # EMPTY until designed
│   │   └── analyze/               # EMPTY until designed
│   └── utils/
│       └── image.py               # prepare_image(): decode, validate, rotate, upscale
├── db/migration/                  # Flyway (service sml-migrate), run as sml_owner. NEVER edit an applied file.
│   ├── V1__init.sql               # tables, seed role/permission, grants (was 001_auth.sql)
│   └── V2__flyway_history.sql     # drops the old schema_migrations table, sml_app may read the Flyway history
├── models/ocr/<revision>/         # anaksor weights (not committed)
├── tests/
│   ├── core/  utils/  ocr/  text_processing/  scripts/
│   └── fixtures/
│       ├── images/                # real screenshots (+ optional .txt ground truth for CER)
│       └── ocr/                   # saved raw OCR output → text_processing tests run without the model
├── scripts/
│   ├── eval_ocr.py                # OCR report → results/ocr_results.json
│   ├── smoke_ocr.py               # quick one-image check
│   ├── smoke_api.py               # login → OCR → session → logout against a running SML
│   └── create_user.py             # add a user / reset a password (hash only)
├── results/                       # local outputs (contains real screenshot text — do not commit)
├── pyproject.toml                 # ruff config
├── requirements.txt               # runtime (pinned)
└── requirements-dev.txt           # -r requirements.txt + pytest + ruff

~/.safemate/sml.config             # ALL settings + secrets, outside the repo (§7). Template: sml.config.example.
                                   # Roles + databases: ../db/init/ (once, empty Postgres volume).
```

### Module rules
1. **Router has no logic**: parse request → call service → return.
2. **Only `ocr/engine.py` imports anaksor.** Swapping the OCR model = change one file.
3. Modules talk to each other **only through `service.py`** (`ocr/service.py` → `text_processing/service.py`).
4. `core/` never imports from `modules/`.
5. `text_processing/` = pure functions, unit-tested without the model (uses `tests/fixtures/ocr/*.json`).
6. OCR model loads **once** at startup (`lifespan`), never per request. One OCR runs at a time (engine lock).
7. **Every route needs a token** except `POST /api/v1/auth/token` and `GET /health`. Protect a router in `main.py`
   with `dependencies=[Depends(require_permission("<code>"))]` (modules don't import auth themselves).
   `tests/auth/test_routes_protected.py` calls every OpenAPI operation without a token and expects 401.
8. Only `auth/repository.py` and `core/db.py` run SQL. Repository methods never raise `AppError`
   (the transaction commits first, then the service raises).

---

## 5. API contract — `POST /api/v1/ocr`

> Contract v2 (approved). Compact by default; debug fields only with `?detail=true`.
> Adding fields is OK. **Renaming, removing or retyping fields requires team approval.**

### Endpoints

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/v1/auth/token` | **public** · username + password → bearer token (§12) |
| `GET` | `/api/v1/auth/session` | 🔒 who am I, permissions, `expiresAt` |
| `POST` | `/api/v1/auth/logout` | 🔒 revoke the current token |
| `POST` | `/api/v1/ocr` | 🔒 `ocr:run` · Screenshot → messages, links, files, signals, language |
| `GET` | `/health` | **public** · `200 {"status":"ok","model":{…},"db":"ok"}`; `503` `{"status":"loading"}` before the model loads or `{"status":"degraded","db":"down"}`. No image, no OCR. |
| `GET` | `/docs` · `/redoc` · `/openapi.json` | Auto docs (page is public; "Authorize" button for 🔒 calls) |

🔒 = header `Authorization: Bearer <accessToken>` required (§12).

### Request
Headers `Content-Type: application/json`, `Authorization: Bearer <accessToken>`. Query `detail` (bool, default `false`).
```json
{ "type": "img", "req": "<base64>", "source": "web" }
```
| Field | Rule |
|---|---|
| `type` | `"img"` only |
| `req` | base64, raw or `data:image/...;base64,` prefix; ≤ `MAX_IMAGE_MB` decoded; PNG / JPEG / WEBP (checked by content); width ≥ `MIN_IMAGE_WIDTH` |
| `source` | `"web"` \| `"mobile"` |

### Success (HTTP 200)
```json
{
  "status": 0,
  "ref_id": "uuid",
  "data": {
    "messages": [
      { "index": 0, "side": "outgoing", "text": "i will check more with my team", "confidence": 0.95 },
      { "index": 1, "side": "outgoing", "text": "yes thank you bong", "quote": "hm let's ask your team again, If I can support i..", "confidence": 0.99 },
      { "index": 2, "side": "incoming", "text": "okie bong", "confidence": 1.0 },
      { "index": 3, "side": "incoming", "text": "[FILE]", "forwarded": true, "confidence": 0.98 }
    ],
    "textForModel": "okie bong\n[FILE]",
    "textForModelSource": "incoming",
    "urls": [],
    "files": [ { "name": "260120_STA_EM...ACCOUNT.docx.z", "extension": ".z", "doubleExtension": true, "nameTruncated": true, "size": "22.1 MB", "messageIndex": 3 } ],
    "signals": { "unknownContact": true, "forwarded": true, "hasAttachment": true, "hasUrl": false },
    "lang": "en",
    "quality": { "avgConfidence": 0.98, "droppedLines": 6, "truncated": true, "upscaled": false },
    "meta": { "image": { "width": 1290, "height": 1747 }, "totalMs": 1503, "model": "anaksor-ocr 0.1.4 / 7b88e650" }
  }
}
```
(Real response for `tg_forwarded_file.png`.)

| Field | Meaning |
|---|---|
| `messages[].side` | `incoming` (left bubble) · `outgoing` (right bubble or read ticks) · `unknown` (not a chat / can't tell) |
| `messages[].text` | Lines joined with `\n`. File card = `[FILE]`; links stay as written. |
| `messages[].quote` | Quoted text of a reply (author name removed). Omitted when absent. |
| `messages[].forwarded` | `true` for "Forwarded from" bubbles. Omitted otherwise. |
| `textForModel` | Incoming + unknown messages; links → `[URL]`, files → `[FILE]`; quotes excluded |
| `textForModelSource` | `incoming`, or `all` when there is no incoming message (non-chat image, or only outgoing bubbles) |
| `urls[]` / `files[]` | From every message, tagged with `messageIndex`. `validTld=false` = link-like text without a real TLD. `size` may be `null`. |
| `signals` | `unknownContact` (Add to Contacts / Block / Report bar), `forwarded`, `hasAttachment`, `hasUrl` |
| `lang` | `en` \| `kh` \| `mixed` from message text (links/files excluded); `null` if no letters |
| `quality` | `avgConfidence` of used lines, `droppedLines` = junk count, `truncated`, `upscaled` |
| `meta.image` | Original upload size (after EXIF rotation) |

A chat is detected when there is a `last seen…` header, a bubble timestamp, or read ticks. Otherwise every message is `unknown` and all text goes to `textForModel`.

### `?detail=true` adds to `data`
```json
{
  "rawText": "full OCR text, reading order",
  "lines": [ { "text": "…", "confidence": 0.95, "box": [[x,y],[x,y],[x,y],[x,y]], "block": 0 } ],
  "removedLines": [ { "text": "Unread Messages", "reason": "separator" } ],
  "droppedLines": [ { "text": "43", "reason": "badge" } ]
}
```
- Boxes in **original-image pixels** (scaled back after upscaling).
- `removedLines.reason`: `timestamp`, `separator`, `header`, `header_status`, `unknown_contact`, `forwarded`, `forward_source`, `quote_author`, `file_size`, `composer`, `nav`.
- `droppedLines.reason`: `no_text`, `single_char`, `badge`, `edge_fragment`, `low_confidence`.
- Every OCR line ends up in a message, `removedLines` or `droppedLines` — nothing silently lost.

### Errors
```json
{ "status": -1, "ref_id": "uuid", "message": "Image is too small: width must be at least 200 px", "response_code": "IMG_TOO_SMALL" }
```
| response_code | HTTP | When | Retry |
|---|---|---|---|
| `INVALID_REQUEST` | 400 | missing/wrong field, bad JSON (also 404/405 with their own status) | no |
| `INVALID_BASE64` | 400 | empty or not base64 | no |
| `INVALID_IMAGE` | 400 | not a readable image / truncated file | no |
| `UNSUPPORTED_FORMAT` | 415 | GIF, BMP, TIFF, HEIC, PDF, video… | no |
| `IMG_TOO_LARGE` | 413 | > `MAX_IMAGE_MB` or > `MAX_IMAGE_PIXELS` | no |
| `IMG_TOO_SMALL` | 422 | width < `MIN_IMAGE_WIDTH` (checked before OCR) | no |
| `IMG_LOW_QUALITY` | 422 | **defined, not used yet** (rule undecided) | no |
| `NO_TEXT_FOUND` | 422 | OCR found no text | no |
| `INTERNAL_ERROR` | 500 | unexpected error / model or database not available | yes, once |
| `UNAUTHORIZED` | 401 | no / malformed / unknown / logged-out token | log in |
| `TOKEN_EXPIRED` | 401 | no request for 5 min on this token | log in, retry once |
| `INVALID_CREDENTIALS` | 401 | wrong username or password (same error for both) | no |
| `ACCOUNT_LOCKED` | 423 | 5 wrong passwords in a row → locked 15 min | after the lock |
| `FORBIDDEN` | 403 | valid token, role lacks the permission | no |

401 responses carry `WWW-Authenticate: Bearer realm="sml"`.

Field names: camelCase in JSON (Pydantic alias), snake_case in Python; `ref_id` and error fields keep snake_case.

---

## 6. Coding rules

1. **Correctness first.** Validate input at the boundary. Errors return a `response_code`, never a stack trace.
2. Python 3.11+ (venv is 3.13), type hints everywhere, Pydantic for request/response, dataclasses inside `text_processing/`.
3. `ruff check .` + `ruff format --check .` must pass (config in `pyproject.toml`, line length 120).
4. **No new dependencies without asking.** Runtime → `requirements.txt`; dev-only → `requirements-dev.txt`; always pinned.
5. Settings only via `get_settings()`. Exception: layout heuristics live in `TextConfig` (`text_processing/types.py`) — move to settings if the team wants them tunable per deployment.
6. `ocr/engine.py` sets `os.environ["ANAKSOR_HOME"]` from settings **before** creating the models, and builds them with `download=OCR_ALLOW_DOWNLOAD` (default false → missing weights fail at startup).
7. Pass **bytes** to anaksor; no temp files.
8. anaksor line keys: `text`, `box`, `quads`, `parts`, `rec_score`, `det_score`, `block`. `parts`/`quads` = horizontally separate pieces — used for timestamps and edge fragments.
9. Logs: `ref_id`, sizes, counts, timings, codes only. **Never** log base64, image bytes, extracted text,
   passwords, tokens or connection strings (auth logs carry `user_id` / `session_id` only). Exception logs carry type + `file:line` only (no message). Don't use `extra={"name": …}` (reserved by `logging`).
10. Don't touch `models/`. Never put settings or secrets in the repo: they live in `~/.safemate/sml.config` (§7).
    Database keys use the `SML_DB_` prefix so smd.config's `DB_USER` / `DB_PASSWORD` (database `sma`) are never read.
11. Every new text rule gets a unit test; every real screenshot gets a fixture + test (§8).
12. Small steps. After each task: list files changed, why, and how to test.

---

## 7. Commands

```bash
source .venv/bin/activate
pip install -r requirements-dev.txt                 # runtime + pytest + ruff

uvicorn app.main:app --reload --port 8000           # run (model loads in ~2 s)
pytest -q                                           # all tests (~12 s, real model + sml_test database)
python scripts/smoke_api.py                         # running server: login → OCR → session → logout
pytest -q tests/text_processing                     # no model needed
ruff check . && ruff format .
python scripts/eval_ocr.py tests/fixtures/images/   # → results/ocr_results.json
```

Send a request by hand (every call except login and /health needs the token, §12):
```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8000/api/v1/auth/token -H 'Content-Type: application/json' \
  -d '{"username":"SMAML@svc.co","password":"<SML_PASSWORD>"}' | python -c "import json,sys;print(json.load(sys.stdin)['data']['accessToken'])")
python -c "import base64,json;print(json.dumps({'type':'img','source':'web','req':base64.b64encode(open('tests/fixtures/images/tg_message.png','rb').read()).decode()}))" > /tmp/req.json
curl -s -X POST "http://127.0.0.1:8000/api/v1/ocr?detail=true" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' --data @/tmp/req.json > results/out_detail.json
```

### The one config file: `~/.safemate/sml.config` (outside the repo)
Every URL, username and password SML uses lives in **one file**, like SMD's `~/.safemate/smd.config`.
- Another location: `SML_CONFIG=/path/to/file`. Environment variables with the same name override the file.
- Read by the API (`get_settings()`), `scripts/` (create_user.py, smoke_api.py), pytest, and Docker: the root
  `compose.yml` / `deploy/qa/compose.yml` mount it read-only at `/config/sml.config` (`SML_CONFIG`) and override
  `SML_DB_HOST`, `SML_DB_PORT`, `SML_BASE_URL`, `ANAKSOR_HOME`, `OCR_DEVICE`. No `.env` files.
- Format `KEY=value`, `#` comment lines (comments on their own line). `[dev]` marks development-only values.
  **Never committed** (root `.gitignore` blocks `*.config`, `.dockerignore` too). Keep it `chmod 600`.
- Required: `SML_DB_PASSWORD` (startup fails without it). Everything else has the default shown.
  It must equal `~/.safemate/secrets/sml_db_password`: `db/init/` creates role `sml_app` with it when the Postgres
  volume is first created (deploy/qa/README.txt §1.3).

```
# ---- SML API: base URL + service account (clients + scripts; the API stores only the hash) ----
SML_BASE_URL=http://localhost:8000
SML_USERNAME=SMAML@svc.co
SML_PASSWORD=<service account password>

# ---- SML database (service postgres of the root compose.yml) ----
# [dev] localhost; Docker Compose: postgres
SML_DB_HOST=localhost
SML_DB_PORT=5432
SML_DB_NAME=sml
# [dev] pytest only (must end with _test)
SML_DB_TEST_NAME=sml_test
SML_DB_USER=sml_app
SML_DB_PASSWORD=<sml_app password>          # REQUIRED
SML_DB_POOL_MIN_SIZE=1
SML_DB_POOL_MAX_SIZE=5
SML_DB_CONNECT_TIMEOUT_S=10

# ---- Auth ----
AUTH_IDLE_TIMEOUT_SECONDS=300                # session expires after 5 min without a request
AUTH_MAX_FAILED_LOGINS=5
AUTH_LOCKOUT_MINUTES=15

# ---- App + OCR ----
APP_NAME=SML
LOG_LEVEL=INFO
# [dev] relative to SML/; Docker Compose: /models/ocr
ANAKSOR_HOME=./models/ocr
# [dev] auto (MPS on a Mac); Docker Compose: cpu      (auto | cpu | cuda | mps)
OCR_DEVICE=auto
OCR_ALLOW_DOWNLOAD=false
OCR_MIN_REC_SCORE=0.5                        # anaksor drops lines below this

# ---- Image limits ----
MAX_IMAGE_MB=10
MAX_IMAGE_PIXELS=50000000
MIN_IMAGE_WIDTH=200
UPSCALE_BELOW_WIDTH=600
LOW_CONFIDENCE=0.80                          # scripts/eval_ocr.py only
```
(Trailing `# …` notes above are documentation; in the real file put comments on their own line.)

Model versions:
| Model | Version |
|---|---|
| anaksor OCR | package 0.1.4, weights `7b88e650814bb93a7a1b78524f980631d5806df8` |
| Scam text model | not designed |

Measured on a MacBook (MPS): model load ~1.8 s; OCR 0.4–1.5 s per image; rejected-before-OCR errors ~2–4 ms.

Docker (CPU, Docker Desktop on Apple Silicon, linux/arm64): image **1.27 GB** (with psycopg); DB connect ~26 ms; model load ~1.0–1.3 s;
OCR 1.2–5.4 s per image (`tg_message` 1.2 s, `scam1` 2.8 s, `tg_forwarded_file` 5.4 s); rejected-before-OCR errors ~5 ms.

```bash
cd .. && docker compose up -d --build postgres sml     # root compose.yml: Postgres + sml-migrate + SML
curl -s localhost:8000/health
```

---

## 8. Test fixtures

`tests/fixtures/images/` (+ saved OCR in `tests/fixtures/ocr/<name>.json` — regenerate when the model changes).

| File | Content | Expected | Tested |
|---|---|---|---|
| `tg_forwarded_file.png` | Telegram dark chat, reply quote, forwarded `.docx.z` | 4 messages; incoming = `okie bong` + forwarded `[FILE]`; `unknownContact=true`; file size `22.1 MB`; 6 dropped | ✅ |
| `scam1.png` (rename → `ad_tax_refund.png`) | Ad showing a chat: "tax refund $550", `inf.gov.refund-claim` | not a chat → all `unknown`, `textForModelSource=all`; link `validTld=false`; upscaled | ✅ |
| `tg_message.png` | Short Khmer Telegram message, outgoing bubble with ticks | 1 message `outgoing`, `lang=kh`, `textForModelSource=all` | ✅ |
| `user_error.png` | 154 × 110 px, no text | `IMG_TOO_SMALL` (422), OCR never called | ✅ |
| `test3.png` (rename → `no_text.png`) | 620 × 854 pink clouds, no text | `NO_TEXT_FOUND` (422) after OCR | ❌ no test yet |
| `sms_tg_delete.png` | SMS with `telegarm.im`, `Telegarn.com` | both links, `validTld=true`, typosquat domains | ❌ image missing |
| `fb_post_long.png` | Long Facebook post with photos + drawings | full text, nav removed, not a chat | ❌ image missing |

---

## 9. Status

| Step | Status |
|---|---|
| Setup: venv, folders, OCR weights | ✅ |
| `core/` (config, logging, errors) | ✅ |
| `utils/image.py` | ✅ |
| `ocr/engine.py` + `scripts/eval_ocr.py` | ✅ |
| `ocr` schemas / service / router (contract v2) | ✅ |
| `text_processing/` v1 | ✅ |
| Tests | ✅ 311 passing · ⏳ `test3.png` test, 2 fixture images missing |
| `GET /health` | ✅ |
| **Docker** | ✅ Dockerfile, `.dockerignore`, service `sml` in root `compose.yml` + `deploy/qa/compose.yml` (§10) |
| Auth: tokens, sessions (5-min idle), roles/permissions, audit (§12) | ✅ |
| Spring Boot side of auth (fetch token, re-login on `TOKEN_EXPIRED`) | ⬜ smd team |
| Scam model | ⬜ not designed |

### Known limitations (v1)
- Messenger / iMessage show no time per bubble → without a header status the image isn't detected as a chat, sides are `unknown`, all text goes to the model.
- Khmer UI phrases (`ថ្ងៃនេះ`, `ម្សិលមិញ`) not yet checked against a real Khmer-locale screenshot.
- Layout thresholds tuned on 3 real screenshots only.
- One OCR at a time per process (engine lock).

### Housekeeping not done yet
- Rename `scam1.png` → `ad_tax_refund.png`, `test3.png` → `no_text.png`.
- Test warning: Starlette wants `httpx2` instead of `httpx`.

---

## 10. Docker (✅ implemented)

**Decided (team):** weights **mounted** read-only · torch/torchvision from the **CPU-only** index (same versions as
`requirements.txt`) · `GET /health` added · SML runs as service `sml` in the root `compose.yml` (dev) and `deploy/qa/compose.yml` (QA) · Python 3.13-slim,
multi-stage (venv) · 1 uvicorn worker · user UID:GID 1000:1000 · no config file copied in (mounted read-only at
`/config/sml.config`) · weights mounted at `/models/ocr` · no Tesseract (OCR is anaksor) · migrations by `sml-migrate`.

**Done-when checks (all passed):** `/api/v1/ocr` with the fixtures returns the same results as uvicorn; without the
weights mount the container exits (code 3) with `WeightsError … downloads are off`; `HEALTHCHECK` → `healthy`;
no extracted text in `docker logs`. Still open below: auth, `X-Request-ID`, request-size limit at a proxy.

_Original plan, kept for reference:_

Goal: Spring Boot calls SML over HTTP inside Docker. Same endpoint, same contract.

### Planned files
| File | Purpose |
|---|---|
| `Dockerfile` | Python 3.11/3.13 slim, install `requirements.txt`, copy `app/`, non-root user, `uvicorn app.main:app --host 0.0.0.0 --port 8000` |
| `.dockerignore` | exclude `.venv/`, `.env`, `*.config`, `results/`, `tests/`, `notebooks/`, `__pycache__/`, `.git` (and `models/` if mounted) |
| `docker-compose.yml` (optional) | SML + Spring Boot on one network; Spring Boot calls `http://sml:8000/api/v1/ocr` |
| `GET /health` | needed for Docker `HEALTHCHECK` and Spring Boot readiness — **new endpoint, needs approval** |

### Decisions needed before implementing
| Decision | Options / default proposal |
|---|---|
| OCR weights | **Mount** `models/ocr` as a read-only volume (small image, swap weights without rebuild) vs **bake** into the image (self-contained). `OCR_ALLOW_DOWNLOAD=false` either way → container fails fast if missing. |
| Torch size | Default torch wheel is very large. CPU-only wheels (`--index-url https://download.pytorch.org/whl/cpu`) make the image much smaller — changes how deps are installed, needs approval. |
| Device | Docker on Mac has **no MPS/GPU** → `OCR_DEVICE=cpu`, expect slower OCR than local dev. Measure before deciding server size. |
| Workers | 1 uvicorn worker per container (each worker loads its own model; engine lock = 1 OCR at a time). Scale with more containers, not workers. |
| Health endpoint | `GET /health` → `{status, model loaded}`; no image needed. |
| Auth | Internal network only, or `X-API-Key` header from Spring Boot. |
| `ref_id` | SML generates it today; option to accept Spring Boot's `X-Request-ID`. |
| Request size | Limit body size (10 MB image ≈ 13.4 MB base64) at uvicorn / proxy level. |
| Config | Pass settings via `env_file` / environment, never bake a config file into the image. |
| Logs | JSON to stdout (already) → `docker logs`. Still no text in logs. |
| Python version | Match venv (3.13) or minimum (3.11). |

### Done when
- `docker build` + `docker run` → `POST /api/v1/ocr` with `tg_forwarded_file.png` returns the §5 example.
- Container fails fast with a clear log line if weights are missing.
- `HEALTHCHECK` passes; image size and OCR time on CPU recorded in §7.

---

## 11. Open decisions

| Decision | Current default |
|---|---|
| `IMG_LOW_QUALITY` rule | Not returned; low confidence only reported in `quality` |
| `OCR_MIN_REC_SCORE` | 0.5 (anaksor default) — lines below are dropped by anaksor before processing |
| `ref_id` from Spring Boot | SML generates a new UUID per request |
| Auth between Spring Boot and SML | ✅ Bearer token + 5-min idle session (§12) |
| Absolute session lifetime | None: a token used at least every 5 min never expires (add `max_lifetime` if needed) |
| Old session / event cleanup | Rows are kept; no purge job yet |
| Document / letter detection (P13) | Not implemented; later heuristic or classifier |
| Layout thresholds in settings | In `TextConfig` code defaults |
| Retention of uploaded images | Not stored by SML |

---

## 12. Authentication & authorization (✅ implemented 2026-12-07)

### Flow
```
Spring Boot                                    SML                         PostgreSQL (sml)
  POST /api/v1/auth/token {username,password} ─▶ scrypt verify ───────────▶ users
                                               ◀─ accessToken (sml_…)      sessions (+ SHA-256 of token)
  POST /api/v1/ocr  Authorization: Bearer … ───▶ touch session ───────────▶ last_activity_at = now()
                                                  permission ocr:run?        roles → role_permissions
  … no request for 5 min …
  POST /api/v1/ocr  Authorization: Bearer … ───▶ 401 TOKEN_EXPIRED          revoke_reason = idle_timeout
  POST /api/v1/auth/token (again) ─────────────▶ new token
```
- **Token**: opaque, `sml_` + 43 random chars. Only its SHA-256 is stored. Not a JWT (sessions are server-side, so
  logout and idle expiry take effect immediately).
- **Idle timeout**: 300 s since the last authenticated request on that token, measured with the DB clock. Every
  authenticated request (incl. `GET /auth/session`) restarts it. Expired → `TOKEN_EXPIRED`; the client logs in again.
- **Several tokens** per user may be active (e.g. several Spring Boot instances); each expires independently.
- **Password**: scrypt (n=2¹⁴, r=8, p=1, 16-byte salt) via Python's `hashlib`, format `scrypt$n$r$p$salt$hash`.
  Unknown users get the same error and the same hashing cost (no user enumeration).
- **Lockout**: 5 wrong passwords in a row → `ACCOUNT_LOCKED` for 15 min; a successful login resets the counter.

### Accounts
| Username | Role | Permissions |
|---|---|---|
| `SMAML@svc.co` | `service` | `ocr:run` |

The password is not in the repo: it is `SML_PASSWORD` in `~/.safemate/sml.config` (and `SML_PASSWORD` in
`smd.config` for Spring Boot). To change it: edit both files, then `python scripts/create_user.py --reset-password`
(stores the new hash, unlocks the account, revokes its sessions).

### Database `sml`
| Table | Purpose |
|---|---|
| `users` | username (unique, case-insensitive), `password_hash`, `role_id`, `is_active`, `failed_login_count`, `locked_until`, `last_login_at` |
| `roles` · `permissions` · `role_permissions` | authorization: role → permission codes (`ocr:run`) |
| `sessions` | one row per token: `token_hash`, `created_at`, `last_activity_at`, `idle_timeout_seconds`, `request_count`, `revoked_at` + `revoke_reason` (`logout` · `idle_timeout` · `user_disabled` · `password_reset`), `client_ip`, `user_agent` |
| `auth_events` | audit: `login_success` · `login_failed` · `login_locked` · `logout` · `session_expired` · `access_denied`, with `ref_id`, `user_id`, `session_id`, short `detail` code. Never passwords or tokens. |
| `flyway_schema_history` | Flyway's applied versions; the app refuses to start unless `REQUIRED_MIGRATION` (`app/core/db.py`) is applied |

Roles (created by `../db/init/`): `sml_owner` (LOGIN, owns the databases and every table; used only by Flyway /
`sml-migrate`) and `sml_app` (the API: SELECT/INSERT/UPDATE only, no DDL, no DELETE, no access to `sma`).
`sml_test` (dev compose only) has the same schema; there `sml_app` may also DELETE (test cleanup).

**Migrations:** Flyway files in `db/migration/V<n>__<what>.sql`. **Never edit an already-applied migration**:
a schema change is always a new file. Raise `REQUIRED_MIGRATION` when the code needs the new version.
Databases created before Flyway were baselined at V1 (`flyway baseline -baselineVersion=1`).

### Setup (once per machine)
```bash
# 1. write ~/.safemate/sml.config (§7), chmod 600; pick SML_DB_PASSWORD and SML_PASSWORD
# 2. ~/.safemate/secrets/* (deploy/qa/README.txt §1.3), then from the repo root:
docker compose up -d postgres sml-migrate   # roles + sml/sml_test (first time), Flyway migrations
python scripts/create_user.py        # SML_USERNAME / SML_PASSWORD from the config → users (hash only)
python scripts/smoke_api.py          # check: login → OCR → session → logout
```
Docker (root `compose.yml`, service `sml`): mounts `~/.safemate/sml.config` read-only and connects to
`postgres:5432`. Missing password / unreachable DB / unapplied migration → startup fails.
Verified 2026-12-07 in Docker: 401 without token, login, OCR 200, `TOKEN_EXPIRED` after 301 s idle, logout, `healthy`,
wrong DB password → `RuntimeError: database not reachable (PoolTimeout)` + exit (password not printed).

