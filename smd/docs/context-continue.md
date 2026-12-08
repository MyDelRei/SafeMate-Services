# Context to continue: SMD (SafeMate Back Office)

Handoff for any agent or teammate who picks up SMD. It says what exists, what was decided and why,
and how to work here. Keep it current: when you finish a task, update section 4 and section 6.

---

## 0. Rule: read before you develop (mandatory)

Before writing or changing any code in `smd/`, read these files in full, in this order:

1. `smd/CLAUDE.md`: the rules and decisions (section numbers below are its sections, written §)
2. `smd/docs/guide/modular-guide.txt`: module layout, where every class goes, boundaries
3. `smd/docs/guide/rest-connector.txt`: the only allowed way to make outbound HTTP calls
4. `smd/docs/guide/thirdparty-api.txt`: how to connect a new outside API
5. `smd/docs/guide/getting-started.txt`: machine setup, run, test (read it if you will run anything)

If a request conflicts with these files, **stop and ask the owner**. Do not "fix" a rule by deleting it.

---

## 1. What SMD is

- The internal back office of **SafeMate (Safy)**, a scam-detection thesis project (team of 5).
  Used by the team only, never by app end users.
- It calls **SML** (our FastAPI ML service, `../SML`) and shows the results.
- Stack: Java 21, Spring Boot 4.2 (Gradle), Spring MVC + Thymeleaf, Tailwind v4 browser CDN (no Node),
  Spring Modulith, PostgreSQL + Flyway, Spring Security + Spring Session JDBC.
- Repo: `SafeMate-Services` (one git repo) holds `smd/` (this app) and `SML/` (Python).
  Work branch: `development`. Main branch: `main`.

---

## 2. What the owner asked for, in order (all done)

| # | Owner's request | Result |
|---|---|---|
| 1 | Back office with a left sidebar: Dashboard, ML → OCR, ML → Scam Model | Layout + pages. Dashboard and Scam Model are "Coming soon" on purpose |
| 2 | OCR test page: upload an image, store it, base64 → SML `/api/v1/ocr`, show the result | `ocr` + `storage` + `sml` modules (§5, §6) |
| 3 | Login for **one ADMIN user only**; back office users in a different table from app users; sessions expire after **5 min idle**; encrypted passwords; sessions **stored in the DB** for activity tracking; production-ready tables | `auth` module, BCrypt cost 12, Spring Session JDBC, `bo_*` tables (§14) |
| 4 | Move "recent uploads" to a new **Global Report** menu with **server-side** paging, sorting, filtering (never in HTML/JS); a report picker; a DB design for reports (name, procedure, settings) | `report` module, `rpt_*` catalog + DB function per report (§15) |
| 5 | A **RestConnector** for every REST call (exec with/without auth, URL, params, everything) and the new SML **token login** flow | `rest` module + `sml/infra/SmlTokenAuth` (§16) |
| 6 | Make it a clean **modular** project: every module the same structure, no messy folders | Standard layout enforced by Spring Modulith (§4, `modular-guide.txt`) |
| 7 | Read all usernames, passwords and URLs from **one config file outside the repo**, as a `.config` plain-text file, **never committed** (not even a template) | `~/.safemate/smd.config` + startup check (§10) |
| 8 | Team guides so nobody gets lost | `docs/guide/*.txt` |
| 9 | Handoff file + first commit "SMD test OCR and report" | This file |

---

## 3. Key decisions (do not reverse without asking)

- **Modules** (Spring Modulith): `shared`, `rest`, `storage`, `sml`, `ocr`, `report`, `auth`, `dashboard`, `scam`.
  Layout per module: `package-info.java` + only the needed folders of `api/ web/ service/ domain/ infra/ config/`.
  Other modules may import only `api/`, and only if listed in `allowedDependencies`. `ModularityTests` enforces it.
- **Settings:** one `KEY=VALUE` file at `~/.safemate/smd.config` (or `SMD_CONFIG`). Spring and the shell read it;
  Docker mounts it read-only at `/config/smd.config` (root `compose.yml`, `deploy/qa/compose.yml`). `application.yml` has no secrets and no defaults for them.
  `shared/config/RequiredSettings` stops startup on a missing or empty key (Spring would otherwise bind the
  literal `${KEY}`). The key list is in CLAUDE.md §10 only. The root `.gitignore` blocks `*.config` and `.env*`.
- **Auth:** one role `ADMIN`; first admin created at startup from `SMD_ADMIN_*` only if missing; 5 failed
  logins → locked 15 min; one generic login error message; `SESSION` cookie HttpOnly + SameSite=Lax; CSRF on.
- **OCR flow:** save the image first, row PENDING → call SML outside a transaction → row SUCCESS/FAILED.
  SML error codes are kept; `SML_UNAVAILABLE` / `SMD_ERROR` only when there is no usable SML answer (§6).
- **Reports:** one DB function per report with a fixed signature; adding a report = a Flyway migration only.
  Paging lists belong in Global Report, not on feature pages.
- **Outbound HTTP:** only through `RestConnector`; only `sml` calls SML; tokens in memory only.
- **Never log:** passwords, tokens, base64, image bytes, extracted OCR text.

---

## 4. Current state (2026-12-07)

- Build order steps 1–12 in CLAUDE.md §12 are all ✅.
- `./gradlew test`: **163 tests, 0 failed, 4 skipped** (skipped = opt-in live SML tests, `SML_LIVE=1`).
- Live-tested: login, OCR upload through SML with token auth (uvicorn and Docker), Global Report paging.
- Migrations applied: `V1` (ocr), `V2` (auth), `V3` (report). **Next free number: V4.**
- First commit on `development`: "SMD test OCR and report" (smd/ + root `.gitignore`).
  `SML/` is a separate app with its own `SML/Claude.md` and its own `~/.safemate/sml.config`.
- 2026-12-08: Docker restructured: root `compose.yml` (dev), `deploy/qa/compose.yml` + `README.txt` (QA),
  `db/init/` (roles/databases), SML migrations under Flyway (`SML/db/migration`, service `sml-migrate`).

---

## 5. How to verify you did not break anything

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)      # Gradle needs JDK 21
(cd .. && docker compose up -d postgres)
./gradlew test                                        # must stay green, includes ModularityTests
./gradlew bootRun                                     # http://localhost:8080, log in with SMD_ADMIN_*
```
Before committing, check that your diff has no password, token or real username,
and that no `*.config` / `.env` file is staged.

---

## 6. Open items / ideas (not started; ask before doing)

- Dashboard and ML → Scam Model are empty states on purpose; their content is not designed yet.
- `bo_activity` grows with every request: add a retention job before production (e.g. keep 180 days).
- Behind a reverse proxy: set `server.forward-headers-strategy` (QA compose sets `native`).
- Out of scope unless the owner asks (§2): more roles, user management, password reset, Khmer, icons,
  scam model logic, dataset labeling.

---

## 7. How the owner likes to work

- Plain, simple English. Small steps. After each task: files changed, why, how to test.
- Ask before adding any dependency. Never edit an applied migration. Commit only when asked.
- Clean structure matters a lot: no new folder names, nothing in the wrong place.
- Secrets never in the repo, not even as a template or an example value.
