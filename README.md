# SafeMate-Services

Backend services of SafeMate (scam detection thesis project).

| Folder | Service | Runs in Docker |
|---|---|---|
| `smd/` | **SMD**: Spring Boot back office (`smd/CLAUDE.md`) | yes, port 8080 |
| `SML/` | **SML**: ML API, OCR (FastAPI, `SML/Claude.md`) | yes, internal port 8000 |
| `db/init/` | One-time Postgres roles + databases (`sma`, `sml`), only on an empty volume | — |
| `deploy/qa/` | QA server stack + runbook (`deploy/qa/README.txt`) | — |

SMA (SafeMate API, Spring Boot) is planned but has no code yet, so it is not deployed.

## Dev (this machine)

```bash
# once: ~/.safemate/smd.config, ~/.safemate/sml.config (templates: smd/smd.config.example,
#       SML/sml.config.example) and ~/.safemate/secrets/* (deploy/qa/README.txt §1.3), all chmod 600
docker compose up -d --build        # postgres 127.0.0.1:5432 · sml 127.0.0.1:8000 · smd http://127.0.0.1:8080
docker compose up -d postgres sml   # only DB + SML, then `cd smd && ./gradlew bootRun`
```

No `.env` files: settings are mounted read-only from `~/.safemate/`; DB passwords come from `~/.safemate/secrets/`.

## Rules

- **Never edit an already-applied migration** (`smd/src/main/resources/db/migration/`, `SML/db/migration/`).
  A schema change is always a new `V<n>__<what>.sql` file. Migrations do not roll back: test on dev first.
- Never commit `*.config`, `.env*`, secrets, model weights or database dumps.
