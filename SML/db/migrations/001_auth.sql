-- 001_auth: authentication + authorization + sessions (Claude.md §12).
-- Run by scripts/db_setup.sh as a superuser in one transaction; objects are owned by sml_owner.

SET ROLE sml_owner;

CREATE TABLE schema_migrations (
    version     text        PRIMARY KEY,
    applied_at  timestamptz NOT NULL DEFAULT now()
);

-- ---------- authorization: role → permissions ----------

CREATE TABLE roles (
    id          smallint    GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        text        NOT NULL UNIQUE CHECK (name ~ '^[a-z][a-z_]{1,30}$'),
    description text        NOT NULL DEFAULT '',
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE permissions (
    id          smallint    GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        text        NOT NULL UNIQUE CHECK (code ~ '^[a-z_]+:[a-z_]+$'),  -- e.g. ocr:run
    description text        NOT NULL DEFAULT ''
);

CREATE TABLE role_permissions (
    role_id       smallint NOT NULL REFERENCES roles (id) ON DELETE CASCADE,
    permission_id smallint NOT NULL REFERENCES permissions (id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

-- ---------- authentication: users ----------

CREATE TABLE users (
    id                  uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    username            text        NOT NULL CHECK (length(username) BETWEEN 3 AND 254),
    -- scrypt$<n>$<r>$<p>$<salt b64>$<hash b64>  (one-way; plain password is never stored)
    password_hash       text        NOT NULL CHECK (password_hash LIKE 'scrypt$%'),
    role_id             smallint    NOT NULL REFERENCES roles (id),
    is_active           boolean     NOT NULL DEFAULT true,
    failed_login_count  integer     NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until        timestamptz,
    last_login_at       timestamptz,
    password_changed_at timestamptz NOT NULL DEFAULT now(),
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
-- Usernames are case-insensitive: SMAML@svc.co == smaml@svc.co
CREATE UNIQUE INDEX users_username_lower_uq ON users (lower(username));

-- ---------- sessions: one row per issued token ----------

CREATE TABLE sessions (
    id                   uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id              uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- SHA-256 of the bearer token. The token itself is only ever in the client's hands.
    token_hash           bytea       NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_at           timestamptz NOT NULL DEFAULT now(),
    -- Moved to now() by every authenticated request. Idle longer than
    -- idle_timeout_seconds → expired (checked with the database clock).
    last_activity_at     timestamptz NOT NULL DEFAULT now(),
    idle_timeout_seconds integer     NOT NULL DEFAULT 300 CHECK (idle_timeout_seconds > 0),
    request_count        bigint      NOT NULL DEFAULT 0,
    revoked_at           timestamptz,
    revoke_reason        text CHECK (revoke_reason IN ('logout', 'idle_timeout', 'user_disabled', 'password_reset')),
    client_ip            inet,
    user_agent           text CHECK (length(user_agent) <= 256),
    CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);
CREATE INDEX sessions_user_active_idx ON sessions (user_id) WHERE revoked_at IS NULL;
CREATE INDEX sessions_last_activity_idx ON sessions (last_activity_at) WHERE revoked_at IS NULL;

-- ---------- audit trail (no passwords, no tokens, no request content) ----------

CREATE TABLE auth_events (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    event_type  text        NOT NULL CHECK (event_type IN (
                    'login_success', 'login_failed', 'login_locked',
                    'logout', 'session_expired', 'access_denied')),
    user_id     uuid        REFERENCES users (id) ON DELETE SET NULL,
    session_id  uuid        REFERENCES sessions (id) ON DELETE SET NULL,
    ref_id      text,                                  -- matches the API response / logs
    client_ip   inet,
    detail      text CHECK (length(detail) <= 64)      -- short code: bad_password, unknown_user, ocr:run…
);
CREATE INDEX auth_events_occurred_idx ON auth_events (occurred_at);
CREATE INDEX auth_events_user_idx ON auth_events (user_id, occurred_at);

-- ---------- seed: one role, one permission ----------

INSERT INTO roles (name, description) VALUES ('service', 'Backend service account (Spring Boot)');
INSERT INTO permissions (code, description) VALUES ('ocr:run', 'POST /api/v1/ocr');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.name = 'service' AND p.code = 'ocr:run';

-- ---------- privileges for the API role ----------

GRANT USAGE ON SCHEMA public TO sml_app;
GRANT SELECT ON schema_migrations, roles, permissions, role_permissions TO sml_app;
GRANT SELECT, INSERT, UPDATE ON users, sessions TO sml_app;
GRANT SELECT, INSERT ON auth_events TO sml_app;

INSERT INTO schema_migrations (version) VALUES ('001');

RESET ROLE;
