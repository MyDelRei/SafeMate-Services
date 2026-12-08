# CLAUDE.md — SMD (SafeMate Back Office)

> Read this file fully before changing code. If a request conflicts with it, ask first.
>
> **Rule:** before developing, also read `docs/guide/modular-guide.txt`, `docs/guide/rest-connector.txt`
> and `docs/guide/thirdparty-api.txt` (setup: `docs/guide/getting-started.txt`).
> Where the work stands and what was decided: `docs/context-continue.md`.

---

## 1. Project

**SMD** is the internal back office for **SafeMate (Safy)**, a scam detection thesis project (team of 5).

It is used by the team, not end users. It calls the **SML** ML service (FastAPI) and shows the results.

**Goal of this stage:** a simple back office with a **left sidebar** and 3 menus:

| Menu | Content now |
|---|---|
| **Dashboard** | Empty page ("Coming soon") |
| **ML → OCR** | Upload an image → save it in SMD → convert to base64 → call SML `/api/v1/ocr` → show the result |
| **ML → Scam Model** | Empty page ("Coming soon") |
| **Global Report** | Report picker + filters + paged table. First report: OCR uploads (§15) |

Design reference: `docs/design/ocr-page.png` (ML › OCR screen). Follow it.

---

## 2. Scope

### Build now
- Layout (left sidebar: Dashboard, ML group → OCR, Scam Model; user at the bottom)
- Dashboard page (empty state)
- OCR page: upload, store, call SML, show result, list recent uploads
- Scam Model page (empty state)
- SML HTTP client + error mapping
- Back office login (§14): one role `ADMIN`, sessions in Postgres, 5 min idle timeout, activity tracking
- Global Report menu (§15): report catalog in the DB, report picker, server-side filters / sort / paging
- `rest` module (§16): one REST connector for all outbound calls; SML token login (auth flow)

### Do NOT build
- More roles / permissions, user management pages, password reset, self sign-up
- App end-user accounts (they live in a separate table in the user-facing service, never in SMD)
- Scam model logic, scores, scam types
- Dataset entry / labeling
- Khmer translation (English only)
- Icons (text only, keep it simple)

If a task seems to need any of these, **stop and ask**.

---

## 3. Stack

| Item | Choice |
|---|---|
| Java | 21 |
| Spring Boot | 4.2.0 (Gradle) |
| Web | Spring MVC (`spring-boot-starter-webmvc`) + **Thymeleaf** server-side pages |
| CSS | **Tailwind CSS v4 browser build** via CDN (no Node build step) |
| Modules | **Spring Modulith** |
| DB | PostgreSQL |
| Group / package | `com.aub` / `com.aub.smd` |

### Dependencies to add (approved)
```groovy
implementation 'org.springframework.boot:spring-boot-starter-thymeleaf'
implementation 'org.springframework.boot:spring-boot-starter-validation'
implementation 'org.springframework.boot:spring-boot-starter-restclient'
implementation 'org.springframework.boot:spring-boot-starter-data-jpa'
implementation 'org.springframework.boot:spring-boot-starter-flyway'
implementation 'org.flywaydb:flyway-database-postgresql'
implementation 'org.springframework.boot:spring-boot-starter-security'      // §14
implementation 'org.springframework.boot:spring-boot-starter-session-jdbc'  // §14
testImplementation 'org.springframework.boot:spring-boot-starter-security-test'
```
Any other dependency: **ask first**.

---

## 4. Modules (Spring Modulith)

### Standard module layout (every module, no exceptions)
```
com.aub.smd.<module>/
├── package-info.java   @ApplicationModule(displayName, allowedDependencies): what it is + who it may use
├── api/                PUBLIC: the only package other modules may import (@NamedInterface("api"))
├── web/                controllers, page view models, servlet filters, @ControllerAdvice
├── service/            business logic (@Service), use-case input/output models
├── domain/             JPA entities, enums, Spring Data repositories
├── infra/              adapters to the outside: HTTP, disk, raw SQL / DB functions
└── config/             @Configuration, @ConfigurationProperties, security/bean wiring
```
- A module creates **only the folders it needs** (no empty folders), but never invents other names.
- The module's base package holds **only** `package-info.java`. No classes directly in it.
- Dependency direction inside a module: `web → service → domain`, `service → infra`, `config` wires everything.
  `domain` never imports `service`, `web` or `infra`.
- Same layout for resources and tests:
  - templates: `templates/<module>/...`, shared page parts in `templates/shared/`, Boot's `error.html` at the root
  - migrations: `db/migration/<module>/V<n>__<name>.sql` (version numbers stay global and unique)
  - tests mirror the class's package (`ocr/service/OcrServiceTest`); a module's end-to-end test sits in the
    module's base test package (`auth/AuthFlowTest`, `report/ReportFlowTest`)

### Modules
| Module | Folders | May use | Purpose |
|---|---|---|---|
| `shared` (open) | config | — | Clock; tiny cross-cutting helpers only |
| `rest` | api | — | `RestConnector`: every outbound HTTP call (§16) |
| `storage` | api, infra, config | — | Validate + save uploaded images to disk |
| `sml` | api, infra, config | `rest :: api` | The ONLY code that calls SML (token login + OCR) |
| `ocr` | web, service, domain | `storage :: api`, `sml :: api` | ML → OCR menu |
| `report` | web, service, domain, infra, config | — | Global Report menu (§15) |
| `auth` | web, service, domain, config | — | Back office login, sessions, activity (§14) |
| `dashboard` | web | — | Dashboard (empty state) |
| `scam` | web | — | ML → Scam Model (empty state) |

```
src/main/resources/
├── application.yml
├── db/migration/
│   ├── ocr/V1__ocr_upload.sql
│   ├── auth/V2__backoffice_auth.sql
│   └── report/V3__report.sql
└── templates/
    ├── error.html                  (Spring Boot error page; must stay at the root)
    ├── shared/layout.html          (head, Tailwind, sidebar + content area; head reused by auth/login)
    ├── shared/sidebar.html, shared/ui.html
    ├── auth/login.html
    ├── dashboard/index.html
    ├── ocr/index.html
    ├── report/index.html
    └── scam/index.html
```

### Module rules
1. Controllers have **no business logic**: validate → call service → return view.
2. **Only `sml` module** calls SML over HTTP. `ocr` uses `SmlClient`, never `RestClient` directly.
   All outbound HTTP (SML and any future service) goes through `rest.api.RestConnector`, never a raw `RestClient`.
3. **Only `storage` module** writes files to disk.
4. Modules use each other only through the other module's **`api` package**, and only if listed in its
   `allowedDependencies`. Everything else is private to the module. `ModularityTests` fails the build otherwise.
5. Modulith verification test: `ApplicationModules.of(SmdApplication.class).verify()` (`ModularityTests`).
6. **Only `auth`** handles login, sessions and `bo_*` tables. Other modules never check users themselves:
   the security chain protects every route.
7. **Lists with paging live in Global Report**, not on feature pages. Filtering, sorting and paging run in the
   report's database function, never in Java collections or browser JS.
8. New module: create `package-info.java` first (with `allowedDependencies`), then only the folders it needs.

---

## 5. OCR flow (must follow this order)

```
Browser (multipart upload)
  → OcrController  POST /ml/ocr
  → OcrService
      1. Validate: not empty, ≤ 10 MB, real image (check magic bytes, not only Content-Type),
         PNG / JPEG / WEBP only. Nothing else: the min-width rule (200 px) belongs to SML
         (it returns IMG_TOO_SMALL, which SMD records like any SML error)
      2. ImageStorage.save(bytes) → storage/uploads/yyyy/MM/dd/<uuid>.<ext>
      3. Insert ocr_upload row, status = PENDING  (with sha256, size, stored path)
      4. Base64-encode the stored bytes
      5. SmlClient.ocr({type:"img", req:<base64>, source:<"web"|"mobile">}, detail)
      6. Update row: status SUCCESS / FAILED, sml_ref_id, response_json, error_code, duration_ms
  → redirect to GET /ml/ocr/{id}  (Post/Redirect/Get, so refresh doesn't re-upload)
```

Rules:
- The image is **saved before** calling SML. If SML fails, the upload and the error are still recorded.
- Never put base64 in logs, the DB, or the page.
- File names on disk are **UUIDs**; never use the user's file name in a path.
- Store the original file name only as a display value.
- Upload form fields: **Source** dropdown with `web` and `mobile` (default `web`; reject any
  other value) and **Include debug detail** checkbox (→ `?detail=true` and the `detail` column).

---

## 6. SML API (what SMD calls)

`POST {sml.base-url}/api/v1/ocr` (optional `?detail=true`)

Request:
```json
{ "type": "img", "req": "<base64>", "source": "web" }
```

Success (`status: 0`) — main fields used by the page:
```json
{
  "status": 0,
  "ref_id": "uuid",
  "data": {
    "messages": [ { "index": 0, "side": "incoming", "text": "...", "quote": "...", "forwarded": true, "confidence": 0.98 } ],
    "textForModel": "...",
    "textForModelSource": "incoming",
    "urls": [ { "raw": "bit.ly/x1", "url": "https://bit.ly/x1", "domain": "bit.ly", "validTld": true, "messageIndex": 1 } ],
    "files": [ { "name": "...", "extension": ".z", "doubleExtension": true, "nameTruncated": true, "size": "22.1 MB", "messageIndex": 3 } ],
    "signals": { "unknownContact": true, "forwarded": true, "hasAttachment": true, "hasUrl": false },
    "lang": "en",
    "quality": { "avgConfidence": 0.98, "droppedLines": 6, "truncated": true, "upscaled": false },
    "meta": { "image": { "width": 1290, "height": 1747 }, "totalMs": 1503, "model": "anaksor-ocr 0.1.4 / 7b88e650" }
  }
}
```

Error (`status: -1`):
```json
{ "status": -1, "ref_id": "uuid", "message": "...", "response_code": "IMG_TOO_SMALL" }
```
Codes: `INVALID_REQUEST`, `INVALID_BASE64`, `INVALID_IMAGE`, `UNSUPPORTED_FORMAT`, `IMG_TOO_LARGE`, `IMG_TOO_SMALL`, `IMG_LOW_QUALITY`, `NO_TEXT_FOUND`, `INTERNAL_ERROR`.

Client rules:
- DTOs ignore unknown JSON fields (SML may add fields).
- Connect timeout **5 s**, read timeout **60 s** (OCR on CPU can be slow).
- Error handling (decided):

| SML outcome | Retry | Row result |
|---|---|---|
| 4xx with SML error JSON | No | FAILED, SML's `response_code` + `message` |
| 5xx | **Once** | If the retry succeeds → SUCCESS. If it fails again → FAILED with SML's own `response_code` + `message` (e.g. `INTERNAL_ERROR`) |
| Timeout (read 60 s) | No | FAILED, `SML_UNAVAILABLE` |
| Connection refused | No | FAILED, `SML_UNAVAILABLE` |
| Any status with a non-JSON / unreadable body | No (5xx: see row above) | FAILED, `SML_UNAVAILABLE` |

- `SML_UNAVAILABLE` (SMD-side code) is used **only when there is no usable SML response**:
  connection refused, timeout, or a body that is not SML's JSON. If SML answered with its JSON, keep its code.
- `SMD_ERROR` (SMD-side code): SMD itself failed after the row was created (e.g. the stored file
  could not be read back). The row still ends FAILED, never stays PENDING.
- Store the full SML JSON in `response_json` so the "View raw JSON" link works without calling SML again.

### SML authentication (since SML added login)
Every SML call except `POST /api/v1/auth/token` and `GET /health` needs `Authorization: Bearer <token>`.
SMD logs in with the service account (`SML_USERNAME` / `SML_PASSWORD`) and handles the token itself (§16).

| SML outcome | SMD does | Row result |
|---|---|---|
| 401 `TOKEN_EXPIRED` / `UNAUTHORIZED` | Log in again, resend **once** | Result of the resend; a second 401 → FAILED with SML's code |
| Login 401 `INVALID_CREDENTIALS` / 423 `ACCOUNT_LOCKED` | No OCR call | FAILED with SML's code + message |
| 403 `FORBIDDEN` (role lacks `ocr:run`) | No retry | FAILED, `FORBIDDEN` |
| Login: no response | No OCR call | FAILED, `SML_UNAVAILABLE` |
| Credentials not set | No call at all | FAILED, `SML_UNAVAILABLE` ("SML credentials are not configured") |

---

## 7. Database

`V1__ocr_upload.sql`:
```sql
CREATE TABLE ocr_upload (
    id             BIGSERIAL    PRIMARY KEY,
    original_name  VARCHAR(255) NOT NULL,
    stored_path    TEXT         NOT NULL,
    content_type   VARCHAR(50)  NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    width_px       INT,
    height_px      INT,
    sha256         CHAR(64)     NOT NULL,
    source         VARCHAR(20)  NOT NULL DEFAULT 'web',
    detail         BOOLEAN      NOT NULL DEFAULT FALSE,
    status         VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING','SUCCESS','FAILED')),
    sml_ref_id     VARCHAR(64),
    error_code     VARCHAR(50),
    error_message  TEXT,
    response_json  JSONB,
    duration_ms    INT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_ocr_upload_created ON ocr_upload (created_at DESC);
```
Schema changes = new Flyway file (`V4__...`). **Never edit an already-applied migration**: Flyway's checksum
check then stops startup on every machine that applied it. A change is always a new `V<n>__<what>.sql`.
`V2__backoffice_auth.sql` (applied) adds the login tables: see §14.
`V3__report.sql` (applied) adds the report catalog and `rpt_ocr_uploads`: see §15.

---

## 8. UI theme (match the SafeMate user app)

Light, clean, lots of white space. No icons, no gradients.

| Token | Value | Use |
|---|---|---|
| `page` | `#F4F6FA` | Page background |
| `surface` | `#FFFFFF` | Cards, header |
| `line` | `#E2E8F0` | Borders, dividers |
| `ink` | `#0F172A` | Main text, headings |
| `muted` | `#64748B` | Secondary text |
| `brand` | `#4CC3E6` | Primary button, active sidebar border |
| `brand-ink` | `#1E7A91` | Eyebrow labels, links |
| `brand-soft` | `#E8F7FC` | Active sidebar item, incoming tag |
| Safe pill | bg `#ECF8F1`, border `#A7DDBD`, text `#1F6B43` | Success |
| Warning pill | bg `#FEF5E7`, border `#F4D3A1`, text `#92400E` | Signals |
| Danger pill | bg `#FDEDED`, border `#F3C1C1`, text `#A61B1B` | Errors, risky files |

- Font: **Inter** (Google Fonts), weights 400–800.
- Page header: eyebrow (uppercase, letter-spaced, `brand-ink`) → big bold H1 (~44 px) → muted subtitle.
- Cards: white, 1 px `line` border, radius ~18 px.
- Pills: fully rounded, 1 px border, 12–13 px semibold text.
- Primary button: `brand` background, `ink` text, bold, radius 12 px, height ≥ 44 px.
- Sidebar: white, 240 px wide, 1 px `line` right border. Logo + "Back Office" at top, user at bottom.
- Sidebar items: 12 px padding, radius 10 px. ML is a collapsible group (▾ / ▸).
- Active sidebar item: `brand-soft` background, 3 px `brand` left border, semibold `ink` text.
- On narrow screens the sidebar stacks above the content (flex-wrap), never fixed/100vh.

Tailwind setup in `templates/shared/layout.html`:
```html
<script src="https://cdn.jsdelivr.net/npm/@tailwindcss/browser@4"></script>
<style type="text/tailwindcss">
  @theme {
    --font-sans: "Inter", ui-sans-serif, system-ui, sans-serif;
    --color-page: #F4F6FA;
    --color-line: #E2E8F0;
    --color-ink: #0F172A;
    --color-muted: #64748B;
    --color-brand: #4CC3E6;
    --color-brand-ink: #1E7A91;
    --color-brand-soft: #E8F7FC;
  }
</style>
```
Then use classes like `bg-page`, `text-ink`, `border-line`, `bg-brand`.

---

## 9. Pages

| Route | View | Notes |
|---|---|---|
| `GET /` | redirect → `/dashboard` | |
| `GET /dashboard` | `dashboard/index` | Empty state |
| `GET /ml/ocr` | `ocr/index` | Upload form (+ link to Global Report › OCR uploads) |
| `POST /ml/ocr` | redirect | Runs the flow in §5 |
| `GET /ml/ocr/{id}` | `ocr/index` | Same page with result panel filled |
| `GET /ml/ocr/{id}/raw` | JSON | Stored `response_json` (pretty) |
| `GET /ml/ocr/{id}/image` | image | Serves the stored file (correct Content-Type) |
| `GET /ml/scam` | `scam/index` | Empty state |
| `GET /reports` | redirect | To `?report=<code>` or the first report the user may open |
| `GET /reports/{code}` | `report/index` | Query: `f_<param>`, `sort`, `dir`, `size`, `page` |
| `GET /login` | `auth/login` | Public. Messages: `?error`, `?expired`, `?logout` |
| `POST /login`, `POST /logout` | redirect | Spring Security (CSRF token required) |

Every route except `/login` and `/error` needs a signed-in `ADMIN`.

OCR result panel shows: status pill, duration, lang, model · signals as pills · messages (side tag, quote, text, confidence) · files (double extension = danger pill) · textForModel box · quality numbers · ref_id · "View raw JSON".

On SML error: show a danger pill with `response_code` and the `message`.

---

## 10. Configuration (`application.yml`)

```yaml
# =====================================================================
# Usernames, passwords and URLs are NOT here. They come from ONE file outside the repo:
#   ~/.safemate/smd.config   (or the file in SMD_CONFIG). Never committed; keys: CLAUDE.md §10
# Keys: DB_URL DB_USER DB_PASSWORD SMD_ADMIN_USERNAME SMD_ADMIN_PASSWORD
#       SML_BASE_URL SML_USERNAME SML_PASSWORD SMD_STORAGE_ROOT SMD_COOKIE_SECURE
# A missing file or key stops the app at startup with the key's name.
# Environment variables with the same name override the file (e.g. in Docker).
# This file only holds non-secret tuning (timeouts, limits, rules).
# =====================================================================
spring:
  config:
    import: file:${SMD_CONFIG:${user.home}/.safemate/smd.config}[.properties]
  application:
    name: smd
  datasource:
    url: ${DB_URL}
    username: ${DB_USER}
    password: ${DB_PASSWORD}
  jpa:
    hibernate.ddl-auto: validate
    open-in-view: false
  servlet:
    multipart:
      max-file-size: 10MB
      max-request-size: 11MB
  # Never expose exception details or stack traces (CLAUDE.md §11.1).
  # Set explicitly: spring-boot-devtools turns these on by default.
  web:
    error:
      include-stacktrace: never
      include-message: never
      include-exception: false
      include-binding-errors: never
  # Back office sessions are stored in Postgres (Flyway V2 owns the tables).
  session:
    timeout: 5m                  # idle timeout: every request resets it
    jdbc:
      initialize-schema: never

# Login sessions (Spring Session JDBC). Cookie only: never put a session id in URLs.
server:
  servlet:
    session:
      timeout: 5m                # keep equal to spring.session.timeout
      tracking-modes: cookie
      cookie:
        # HttpOnly + SameSite=Lax are always set (auth.SecurityConfig#cookieSerializer).
        secure: ${SMD_COOKIE_SECURE}   # true when served over HTTPS

sml:
  base-url: ${SML_BASE_URL}
  connect-timeout: 5s
  read-timeout: 60s
  # SML service account (token login, CLAUDE.md §16).
  auth:
    username: ${SML_USERNAME}
    password: ${SML_PASSWORD}
    refresh-before-idle: 15s     # log in again this long before SML's 5 min idle timeout

smd:
  storage:
    root: ${SMD_STORAGE_ROOT}
    max-file-size: 10MB   # keep equal to spring.servlet.multipart.max-file-size
  security:
    max-failed-logins: 5         # then the account is locked for lock-duration
    lock-duration: 15m
    # Creates this ADMIN on startup if the username does not exist yet. Never changes an existing user.
    bootstrap-admin:
      username: ${SMD_ADMIN_USERNAME}
      password: ${SMD_ADMIN_PASSWORD}
  report:
    query-timeout: 30s           # longest a report function may run (read-only transaction)
```
### The one config file: `~/.safemate/smd.config` (outside the repo)
Every username, password and URL SMD uses lives in **one file**, never in the repo:

| Key | Used for |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | SMD's Postgres (`sma`) |
| `SMD_ADMIN_USERNAME`, `SMD_ADMIN_PASSWORD` | First back office admin (§14); may be empty after the first start |
| `SML_BASE_URL`, `SML_USERNAME`, `SML_PASSWORD` | SML API and its service account (§16) |
| `SMD_STORAGE_ROOT`, `SMD_COOKIE_SECURE` | Upload folder; Secure cookie behind HTTPS |

- SML's own settings (its database role, auth, OCR) are **not** here: they live in `~/.safemate/sml.config`
  (SML/Claude.md §7).
- Format `KEY=VALUE` (template: `smd/smd.config.example`), read by Spring Boot (`spring.config.import`) and the
  shell (`set -a; . ~/.safemate/smd.config; set +a`). No `.env` files anywhere.
- Docker (root `compose.yml` for dev, `deploy/qa/compose.yml` for QA): the file is mounted read-only at
  `/config/smd.config` (`SMD_CONFIG`); `environment:` overrides `DB_URL`, `SML_BASE_URL`, `SMD_STORAGE_ROOT`
  (QA also `SMD_COOKIE_SECURE=true`, `SERVER_FORWARD_HEADERS_STRATEGY=native`). The container runs as UID 1000.
- `DB_PASSWORD` must equal `~/.safemate/secrets/smd_db_password`: `db/init/` creates role `sma` with it when the
  Postgres volume is first created (deploy/qa/README.txt §1.3).
- Another location: set `SMD_CONFIG=/path/to/file`. Environment variables with the same name override the file.
- **Never committed**: it lives outside the repo, and the root `.gitignore` blocks `*.config` in every app
  so a copy can never be added by mistake. Only `smd.config.example` (keys + placeholders) is committed. Keep it `chmod 600`.
- `application.yml` has **no** connection values or defaults, only non-secret tuning (timeouts, limits, rules).
- Startup check (`shared/config/RequiredSettings`): a missing file, or a missing / empty key, stops the app with
  "SMD settings are missing or empty: <KEY>". Needed because Spring would otherwise bind the literal text `${KEY}`.
- `ddl-auto: validate`: Flyway owns the schema.
- Local DB: service `postgres` of the root `compose.yml` (Postgres 17, 127.0.0.1:5432), database `sma`, role `sma`
  (owns only `sma`, not a superuser). Admin user: `postgres` (`~/.safemate/secrets/postgres_password`).
- `storage/` is git-ignored.

---

## 11. Coding rules

1. **Correctness first.** Validate input; every error path ends in a clear message, never a stack trace page.
2. Constructor injection only; `record` for DTOs.
3. `@ConfigurationProperties` for settings; no hardcoded URLs, paths or limits.
4. Transactions: save row (PENDING) in one transaction, call SML **outside** a transaction, update row in a second transaction.
5. Logs: upload id, sml ref_id, sizes, durations, codes. **Never** base64, image bytes or extracted text.
6. Escape all user/OCR text in templates (`th:text`, never `th:utext`).
7. Tests: `SmlClient` (mock server), `OcrService` (storage + client mocked), image validation, Modulith verify.
8. No new dependencies without asking.
9. Small steps. After each task: files changed, why, and how to test.

---

## 12. Build order

| Step | Task | Status |
|---|---|---|
| 1 | Add dependencies, `application.yml`, Flyway V1, Postgres DB `sma` | ✅ (V1 applied) |
| 2 | `layout.html` + sidebar + Dashboard + Scam Model empty pages | ✅ |
| 3 | `storage` module + image validation + tests | ✅ |
| 4 | `sml` module: `SmlClient`, DTOs, timeouts, error mapping + tests | ✅ |
| 5 | `ocr` module: entity, repository, service flow (§5) + tests | ✅ |
| 6 | OCR page: upload form, result panel, recent uploads, raw JSON, image view | ✅ |
| 7 | Manual test with SML running (uvicorn, then Docker) using the 5 sample screenshots | ✅ uvicorn and Docker |
| 8 | Back office login (§14): V2 tables, Spring Security + Session JDBC, login page, activity tracking + tests | ✅ (V2 applied) |
| 9 | Global Report (§15): catalog tables, `rpt_ocr_uploads`, picker, filters, server paging; OCR recent list moved there | ✅ (V3 applied) |
| 10 | `rest` module + SML token auth flow (§16) + tests; live-tested against SML with auth | ✅ |
| 11 | Standard module layout (§4) for all modules, templates, migrations and tests; boundaries enforced by `allowedDependencies` | ✅ |
| 12 | One external config file `~/.safemate/smd.config` for all usernames, passwords, URLs (§10) + startup check | ✅ |

---

## 13. Commands

```bash
mkdir -p ~/.safemate && touch ~/.safemate/smd.config && chmod 600 ~/.safemate/smd.config
                              # once, then write every key of §10 into it (KEY=VALUE, plain text)
(cd .. && docker compose up -d postgres sml)   # root compose.yml: Postgres (5432) + SML (8000, CPU)
                              # (stop a local uvicorn on 8000 first; `docker compose up -d` also starts smd on 8080)
./gradlew bootRun             # Flyway migrates on start
./gradlew test                # contextLoads needs the dev Postgres running
```
- Gradle needs **JDK 21**: `export JAVA_HOME=$(/usr/libexec/java_home -v 21)` if your default Java is older.
- SML must be running at `SML_BASE_URL` (default `http://localhost:8000`).

---

## 14. Back office login (`auth` module)

Decided: **Spring Security + Spring Session JDBC**, passwords as **one-way BCrypt** hashes (cost 12,
stored with the `{bcrypt}` prefix), one role **`ADMIN`**, **5 min idle timeout** (each request resets it).

### Tables (`V2__backoffice_auth.sql`)
| Table | Holds |
|---|---|
| `bo_user` | Back office staff only (app end users are in another table, another service). Username unique ignoring case, `password_hash`, `role`, `status` ACTIVE/DISABLED, `failed_login_count`, `locked_until`, `last_login_at`, `password_changed_at` |
| `bo_session` | One row per login: SMD's own UUID (never the cookie value), user, IP, user agent, `login_at`, `last_seen_at`, `ended_at` + `end_reason` LOGOUT / EXPIRED / REVOKED. Kept as history |
| `bo_activity` | One row per request inside a login: method, **path only** (no query, no body), status, duration |
| `bo_auth_event` | LOGIN_SUCCESS, LOGIN_FAILURE (+ reason), LOGOUT, SESSION_EXPIRED, ACCOUNT_LOCKED, with typed username and IP |
| `spring_session`, `spring_session_attributes` | Live sessions (official Spring Session schema; `initialize-schema: never`, Flyway owns it) |

### Rules
- The first admin is created at startup from `SMD_ADMIN_USERNAME` / `SMD_ADMIN_PASSWORD` (`~/.safemate/smd.config`) **only if that
  username does not exist**. It never updates an existing user. Never commit a password; never log one.
- 5 wrong passwords in a row → locked 15 min (`smd.security.*`). The login page shows **one generic message**
  for every failure (never reveal whether a username exists).
- Session cookie `SESSION`: HttpOnly, SameSite=Lax, Secure when `SMD_COOKIE_SECURE=true` (set it behind HTTPS).
- CSRF is on: every POST form uses `th:action` (adds the token). Logout is a POST.
- `SessionExpiryJob` (every minute) marks idle `bo_session` rows EXPIRED. Setting `ended_at` on a row in the DB
  (e.g. `end_reason='REVOKED'`) signs that session out on its next request.
- Session attributes are JDK types only (UUID, Long, Spring's `User`), so stored sessions survive restarts.
- `bo_activity` grows with every request: add a retention job before production (e.g. keep 180 days).
- Behind a reverse proxy set `server.forward-headers-strategy`, or every IP is the proxy's.

---

## 15. Global Report (`report` module)

A report = one **database function** + **catalog rows**. Adding a report needs a Flyway migration only
(function + `rpt_report` / `rpt_report_column` / `rpt_report_param` rows), no Java change.

### Tables (`V3__report.sql`)
| Table | Holds |
|---|---|
| `rpt_report` | `code` (URL), `name`, `description`, `category` (picker group), `procedure_name`, settings: `default_page_size`, `max_page_size` (≤ 500), `default_sort_key`, `default_sort_dir`, `required_role`, `enabled`, `sort_order` |
| `rpt_report_column` | Columns in order: `column_key` (key in row JSON), `label`, `data_type` TEXT / NUMBER / DATETIME / DATE / BYTES / DURATION_MS / PILL, `sort_key` (NULL = not sortable), `tone_key` (PILL colour field), `link_pattern` (e.g. `/ml/ocr/{id}`) |
| `rpt_report_param` | Filters in order: `param_key`, `label`, `param_type` TEXT / SELECT / DATE, `options` (SELECT values, JSON), `placeholder`, `max_length`, `default_value` |

### Function contract
```sql
<procedure_name>(p_params jsonb, p_sort text, p_dir text, p_limit int, p_offset int)
  RETURNS TABLE (total_count bigint, row_data jsonb)   -- total_count = count(*) OVER ()
```
- The function filters, sorts and pages. Static SQL only (sort with `CASE`), no `EXECUTE`.
- Always end `ORDER BY` with a unique column (e.g. `id DESC`) so pages are stable.
- Escape `%` `_` `\` in ILIKE searches (see `rpt_ocr_uploads`).

### Rules (enforced in `ReportService` / `ReportExecutor`)
- Filters: only catalog params; SELECT value must be an option; DATE must be `YYYY-MM-DD`; TEXT ≤ `max_length`.
  Invalid values are **not sent** and are listed on the page. `sort` must be a column `sort_key`; `dir` asc/desc;
  `size` 1..`max_page_size`; a page past the end shows the last page.
- The function name must match `^[a-z_][a-z0-9_]*$` **and** exist with the exact signature before it is called.
- Calls run in their own **READ ONLY** transaction with `smd.report.query-timeout` (30 s).
- Errors show one generic `REPORT_ERROR` message; details go to the log only.
- `required_role` is checked for the picker and for `/reports/{code}` (404 if not allowed).
- Links (sort, pages, row links) are built on the server; row links must be SMD paths (`/...`, never `//`).

---

## 16. Outbound REST (`rest` module) and the SML auth flow

### RestConnector (one per remote service, made by `RestConnectorFactory.create(RestConnectorSettings)`)
| Piece | What it does |
|---|---|
| `RestConnectorSettings` | `name` (logs), `baseUrl`, `connectTimeout`, `readTimeout`, `maxResponseBytes` (10 MB), `defaultHeaders` (User-Agent) |
| `RestRequest` | Builder: `get/post/put/patch/delete(path)`, `.name()`, `.pathVar()`, `.query()` (null = skipped), `.header()`, `.accept()`, `.jsonBody()` / `.formBody()` / `.bytesBody()`, `.retryOnServerError(0..3)`. Path must be relative (`/...`). `Authorization` header is refused: use `RestAuth` |
| `exec(request)` | No auth |
| `exec(request, auth)` | `auth.apply(headers)` before each send; on **401** `auth.renewAfterUnauthorized(...)` → resend **once** |
| `RestResponse` | Any HTTP status (4xx/5xx are not exceptions): `status`, `headers`, `body`, `attempts`, `durationMs`, `bodyAsJson()`, `bodyAs(Class)` |
| `RestTransportException` | No usable response: `CONNECT`, `READ_TIMEOUT`, `RESPONSE_TOO_LARGE`, `OTHER`. Never retried |
| `RestAuthException` | Credentials could not be obtained (login refused → carries the login response; or not configured) |
| `RestAuth` | `bearer(token)`, `basic(user, pw)`, `apiKey(header, key)`, or a custom token flow |

- HTTP/1.1, no redirects followed. Logs: connector, operation name, method, path **template**, status, attempts,
  duration. Never bodies, header values, query values, tokens or passwords.

### SML token flow (`sml/infra/SmlTokenAuth`)
1. First SML call: `POST /api/v1/auth/token` `{"username","password"}` → `data.accessToken`, `idleTimeoutSeconds`.
2. Every call: `Authorization: Bearer <token>`. Token kept **in memory only** (never DB, never logs).
3. SML ends a token after 300 s idle. If SMD hasn't used it for 300 s − `sml.auth.refresh-before-idle` (15 s),
   it logs in again **before** sending (so a 1.5 MB upload is not wasted on a 401).
4. A 401 anyway (expired, SML restarted, revoked): log in again and resend once. A second 401 is the result.
5. One login at a time (synchronized); threads that waited reuse the new token.
6. Shutdown: `POST /api/v1/auth/logout` (best effort).
- Retries per OCR call: at most 1 re-login resend + 1 resend on 5xx.
