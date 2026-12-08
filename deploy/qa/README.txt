SafeMate-Services — QA server runbook
======================================

Stack (deploy/qa/compose.yml, compose project "safemate"):
  postgres     Postgres 17. Databases: sma (SMD), sml (SML). No host port.
  sml-migrate  one-shot Flyway: applies SML/db/migration to sml, then exits 0.
  sml          SML OCR API (CPU). No host port; SMD calls http://sml:8000.
  smd          SMD back office. Published on 127.0.0.1:8080 only; `tailscale serve` adds HTTPS.
  SMA          not deployed: SMA has no code yet (placeholder service).

Everything runs as the server user `deploy` (UID:GID 1000:1000). All commands below: as `deploy`,
from the repo root (~/SafeMate-Services). Shortcut used below:

  alias dcqa='docker compose -f deploy/qa/compose.yml'

Memory limits (3.8 GB RAM + 2 GB swap): postgres 512m, sml 1500m, smd 1200m (heap 768m) = 3212m.


1. FIRST INSTALL
----------------
1.1 Code
    git clone <repo url> ~/SafeMate-Services && cd ~/SafeMate-Services && git checkout development

1.2 Config files (keys: smd/smd.config.example, SML/sml.config.example)
    mkdir -p ~/.safemate && chmod 700 ~/.safemate
    cp smd/smd.config.example ~/.safemate/smd.config
    cp SML/sml.config.example ~/.safemate/sml.config
    chmod 600 ~/.safemate/*.config
    Fill in every <...> value. DB_URL, SML_BASE_URL, SMD_STORAGE_ROOT, SMD_COOKIE_SECURE, SML_DB_HOST,
    ANAKSOR_HOME and OCR_DEVICE are overridden by the compose file: their values in the file don't matter here.

1.3 Secret files (database passwords). One line each, no spaces.
    mkdir -p ~/.safemate/secrets && chmod 700 ~/.safemate/secrets
    cd ~/.safemate/secrets
      postgres_password        Postgres admin (user postgres). Only for you / backups. Generate it.
      smd_db_password          MUST EQUAL DB_PASSWORD      in ~/.safemate/smd.config  (role sma)
      sml_db_password          MUST EQUAL SML_DB_PASSWORD  in ~/.safemate/sml.config  (role sml_app)
      sml_owner_db_password    role sml_owner, used only by sml-migrate. Generate it.
      qa_writer_password       role qa_writer, the QA team's test-data login (section 8). Generate it.
    Generate:  openssl rand -base64 33 | tr -d '/+=\n' > postgres_password   (same for sml_owner_db_password,
               qa_writer_password)
    Copy:      grep '^DB_PASSWORD=' ~/.safemate/smd.config | cut -d= -f2- | tr -d '\n' > smd_db_password
               grep '^SML_DB_PASSWORD=' ~/.safemate/sml.config | cut -d= -f2- | tr -d '\n' > sml_db_password
    chmod 600 ~/.safemate/secrets/*
    cd ~/SafeMate-Services

    IMPORTANT: db/init/ reads these files ONLY when the Postgres volume is empty (first start).
    Changing a file later changes nothing in the database. To change a password later:
      dcqa exec postgres psql -U postgres -c "ALTER ROLE sma PASSWORD '<new>'"   (or sml_app / sml_owner)
      then update the secret file AND the matching key in smd.config / sml.config, then: dcqa up -d

1.4 OCR weights (not in git, not in the image)
    mkdir -p ~/safemate/models/ocr
    copy the anaksor weights there (same layout as SML/models/ocr on a dev machine), chmod 600 the files.

1.5 Start
    dcqa up -d --build --wait
    dcqa ps                       postgres/sml/smd "healthy", sml-migrate "Exited (0)"
    dcqa exec -T postgres bash /docker-entrypoint-initdb.d/02-qa-writer.sh
                                  once now that Flyway created its history tables (section 8)

1.6 SML service account (once; SMD logs in to SML with it). Uses SML_USERNAME / SML_PASSWORD from sml.config:
    dcqa run --rm --no-deps sml python scripts/create_user.py
    (password changed later: edit both config files, then add --reset-password, then dcqa restart smd)

1.7 Check
    curl -I http://127.0.0.1:8080/login          → HTTP/1.1 200
    dcqa exec sml python -c "import urllib.request;print(urllib.request.urlopen('http://127.0.0.1:8000/health').read())"
    Log in at the tailscale URL with SMD_ADMIN_USERNAME / SMD_ADMIN_PASSWORD, upload an image on ML > OCR.

1.8 HTTPS
    sudo tailscale serve --bg 8080     (SMD already sets the Secure cookie and trusts X-Forwarded-*)

NOTE: an older QA setup (smd/qa.sh, project "safemate-qa", volumes safemate-qa_pgdata / safemate-qa_storage)
is NOT reused: this stack uses new volumes (safemate_pgdata, safemate_smd-uploads). If that old stack ran on
the server and its data matters, dump it first (section 3) and restore into the new stack (section 4).


2. UPDATE (new code)
--------------------
    cd ~/SafeMate-Services
    ~/backup-safemate.sh                   always first (section 3): migrations cannot be rolled back
    git pull
    dcqa up -d --build --wait
    dcqa ps ; dcqa logs --tail 50 sml-migrate smd
SMD runs its Flyway migrations when it starts; sml-migrate runs SML's before sml starts.
If a migration fails, the service does not start (sml-migrate exits non-zero / smd restarts): see section 5.


3. BACKUP (daily)
-----------------
Each database with pg_dump (custom format), plus the uploads volume. Files in ~/backups, kept 14 days.

    mkdir -p ~/backups && chmod 700 ~/backups

  ~/backup-safemate.sh:
    #!/usr/bin/env bash
    set -euo pipefail
    cd ~/SafeMate-Services
    D=~/backups/$(date +%F); mkdir -p "$D"; umask 077
    for db in sma sml; do
      docker compose -f deploy/qa/compose.yml exec -T postgres pg_dump -U postgres -Fc "$db" > "$D/$db.dump"
    done
    docker run --rm -v safemate_smd-uploads:/data:ro -v "$D":/backup alpine \
      tar czf /backup/smd-uploads.tar.gz -C /data .
    find ~/backups -mindepth 1 -maxdepth 1 -type d -mtime +14 -exec rm -rf {} +

    chmod 700 ~/backup-safemate.sh
    crontab -e   →   30 2 * * * $HOME/backup-safemate.sh >> $HOME/backups/backup.log 2>&1

Dumps contain users, sessions and OCR results: keep them private (chmod 600), copy them off the server.
Disk is 18 GB: check `du -sh ~/backups` now and then.


4. RESTORE
----------
Restore one database (example: sma, from 2026-12-08). Stops the app using it first.
    dcqa stop smd
    dcqa exec -T postgres psql -U postgres -c "DROP DATABASE sma WITH (FORCE)" -c "CREATE DATABASE sma OWNER sma" \
                                          -c "REVOKE ALL ON DATABASE sma FROM PUBLIC"
    dcqa exec -T postgres pg_restore -U postgres -d sma --no-owner --role=sma --exit-on-error < ~/backups/2026-12-08/sma.dump
    dcqa up -d --wait

  Database sml: same, with `dcqa stop sml smd`, OWNER sml_owner, `--role=sml_owner`, and after CREATE DATABASE also:
      -c "REVOKE ALL ON DATABASE sml FROM PUBLIC" -c "GRANT CONNECT ON DATABASE sml TO sml_app"

  Uploads:
    dcqa stop smd
    docker run --rm -v safemate_smd-uploads:/data -v ~/backups/2026-12-08:/backup:ro alpine \
      sh -c 'rm -rf /data/* && tar xzf /backup/smd-uploads.tar.gz -C /data && chown -R 1000:1000 /data'
    dcqa up -d --wait

  After any database restore: re-run the qa_writer grants (section 8).

  Everything from zero (new server / lost volume): first install (section 1, without 1.6), then restore
  both databases and the uploads as above. Restore the database dumps BEFORE the first `up` of sml/smd, or
  drop and re-create the databases as shown.


5. ROLLBACK
-----------
Migrations do NOT roll back. Flyway only moves forward; old code on a newer schema may not work.
So: test every migration on dev (docker compose up on your Mac, against a copy of the data) before QA.

  Code only, no new migration in the update:
    git log --oneline -5 ; git checkout <previous commit> ; dcqa up -d --build --wait
  The update had a migration:
    a) preferred: fix forward with a NEW migration (V<n+1>__fix.sql), git pull, dcqa up -d --build
    b) or restore the backup taken before the update (section 4) and check out the previous commit.
  Never edit or delete an already-applied migration file: Flyway's checksum check then stops the service.


6. DISK CLEANUP (server disk is 18 GB)
--------------------------------------
    df -h / ; docker system df
    docker image prune -f              old untagged images left by rebuilds
    docker builder prune -f            build cache (next build is slower)
    docker builder prune -af           all build cache
Never `docker volume prune` or `dcqa down -v`: that deletes the database and the uploads.


7. EVERYDAY
-----------
    dcqa ps | dcqa logs -f --tail 100 smd | docker stats --no-stream
    dcqa restart smd
    dcqa down                          stops everything, keeps data
    dcqa exec postgres psql -U postgres -d sma        (or -d sml)


8. TEAM DB ACCESS
-----------------
Role qa_writer: the QA team edits test data in sma and sml. Password: ~/.safemate/secrets/qa_writer_password
(chmod 600; never paste it in chat, tickets or the command line). Script: db/init/02-qa-writer.sh (idempotent).

  May:      CONNECT to sma and sml; SELECT, INSERT, UPDATE, DELETE on every table; USAGE, SELECT on every
            sequence (inserts with serial/identity IDs work). Tables/sequences that Flyway creates later
            (owners sma and sml_owner) get the same rights automatically (default privileges).
            flyway_schema_history: SELECT only.
  May not:  CREATE / ALTER / DROP / TRUNCATE anything, temp tables, write flyway_schema_history.
            Not superuser, no CREATEDB, no CREATEROLE.

  Connect (Postgres has no host port):
    dcqa exec postgres psql -h 127.0.0.1 -U qa_writer -d sma        (or -d sml; asks for the password)

  Re-run the script (as admin, safe at any time) after:
    - the first `dcqa up` of a new install (Flyway creates flyway_schema_history after db/init has run,
      and default privileges would otherwise give qa_writer write access to it)
    - a database restore (section 4)
    - changing the password: write the new one to the secret file first, then `dcqa up -d` (re-mounts it)
        dcqa exec -T postgres bash /docker-entrypoint-initdb.d/02-qa-writer.sh

  Check:   dcqa exec postgres psql -U postgres -d sma -c '\dp flyway_schema_history'
           → qa_writer=r only.
  Remove:  dcqa exec postgres psql -U postgres -d sma -c 'DROP OWNED BY qa_writer'   (same for -d sml), then
           dcqa exec postgres psql -U postgres -c 'DROP ROLE qa_writer'; delete the secret line in compose.yml.


RULES
-----
- No .env files. Settings: ~/.safemate/*.config; DB passwords: ~/.safemate/secrets/*; both chmod 600.
- Never edit an already-applied migration (smd/src/main/resources/db/migration, SML/db/migration).
  A schema change is always a new V<n>__<what>.sql file.
- Each app's role owns only its own database (sma → sma, sml_owner → sml; sml_app has table rights only).
- People never use the app roles: the QA team uses qa_writer (section 8), data only, no DDL.
