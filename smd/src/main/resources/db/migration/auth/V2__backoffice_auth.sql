-- =====================================================================
-- Back office (SMD) authentication, sessions and activity tracking.
--
-- These tables hold BACK OFFICE staff only. SafeMate app end users live in a
-- separate table owned by the user-facing service; they are never stored here,
-- and a back office account can never log in to the app (or the reverse).
-- =====================================================================

-- ---------------------------------------------------------------------
-- Back office users
-- ---------------------------------------------------------------------
CREATE TABLE bo_user (
    id                  BIGSERIAL    PRIMARY KEY,
    username            VARCHAR(50)  NOT NULL,
    -- One-way hash with algorithm prefix, e.g. {bcrypt}$2a$12$...  Never a reversible value.
    password_hash       VARCHAR(100) NOT NULL,
    display_name        VARCHAR(100) NOT NULL,
    role                VARCHAR(20)  NOT NULL CHECK (role IN ('ADMIN')),
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    -- Brute-force protection: reset on success; lock for a while after too many failures.
    failed_login_count  INT          NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until        TIMESTAMPTZ,
    last_login_at       TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- Usernames are unique ignoring case ("SMAdmin" = "smadmin").
CREATE UNIQUE INDEX ux_bo_user_username ON bo_user (lower(username));

-- ---------------------------------------------------------------------
-- Login sessions (one row per successful login). Kept after the session ends,
-- so it is the history of who was logged in, from where, and for how long.
-- The id is SMD's own UUID, NOT the session cookie value (that is a secret).
-- ---------------------------------------------------------------------
CREATE TABLE bo_session (
    id           UUID         PRIMARY KEY,
    user_id      BIGINT       NOT NULL REFERENCES bo_user (id),
    ip_address   VARCHAR(45)  NOT NULL,           -- IPv4 or IPv6
    user_agent   VARCHAR(512),
    login_at     TIMESTAMPTZ  NOT NULL,
    last_seen_at TIMESTAMPTZ  NOT NULL,           -- updated on every request
    ended_at     TIMESTAMPTZ,
    end_reason   VARCHAR(20)  CHECK (end_reason IN ('LOGOUT', 'EXPIRED', 'REVOKED')),
    CONSTRAINT ck_bo_session_end CHECK ((ended_at IS NULL) = (end_reason IS NULL))
);
CREATE INDEX ix_bo_session_user ON bo_session (user_id, login_at DESC);
-- Fast lookup of open sessions for the expiry job and "who is online".
CREATE INDEX ix_bo_session_open ON bo_session (last_seen_at) WHERE ended_at IS NULL;

-- ---------------------------------------------------------------------
-- Activity: one row per request made inside a login session.
-- Path only (no query string, no body): never user content.
-- High volume: plan a retention job (e.g. delete rows older than 180 days).
-- ---------------------------------------------------------------------
CREATE TABLE bo_activity (
    id          BIGSERIAL    PRIMARY KEY,
    session_id  UUID         NOT NULL REFERENCES bo_session (id),
    user_id     BIGINT       NOT NULL REFERENCES bo_user (id),
    method      VARCHAR(10)  NOT NULL,
    path        VARCHAR(255) NOT NULL,
    status_code INT          NOT NULL,
    duration_ms INT          NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_bo_activity_session ON bo_activity (session_id, created_at);
CREATE INDEX ix_bo_activity_user    ON bo_activity (user_id, created_at DESC);
CREATE INDEX ix_bo_activity_created ON bo_activity (created_at DESC);

-- ---------------------------------------------------------------------
-- Security events: logins (ok and failed), logouts, expiries, lockouts.
-- username = what was typed, so failed attempts on unknown names are visible too.
-- ---------------------------------------------------------------------
CREATE TABLE bo_auth_event (
    id          BIGSERIAL    PRIMARY KEY,
    event_type  VARCHAR(30)  NOT NULL CHECK (event_type IN
                    ('LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_EXPIRED', 'ACCOUNT_LOCKED')),
    user_id     BIGINT       REFERENCES bo_user (id),
    username    VARCHAR(100),
    session_id  UUID         REFERENCES bo_session (id),
    ip_address  VARCHAR(45),
    user_agent  VARCHAR(512),
    detail      VARCHAR(50),                      -- e.g. BAD_CREDENTIALS, LOCKED, DISABLED
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_bo_auth_event_created ON bo_auth_event (created_at DESC);
CREATE INDEX ix_bo_auth_event_user    ON bo_auth_event (user_id, created_at DESC);

-- ---------------------------------------------------------------------
-- Spring Session JDBC store (official schema, spring-session-jdbc 4.2
-- schema-postgresql.sql). Holds the LIVE sessions only; rows are deleted when a
-- session ends. History lives in bo_session above.
-- ---------------------------------------------------------------------
CREATE TABLE spring_session (
    primary_id            CHAR(36)     NOT NULL,
    session_id            CHAR(36)     NOT NULL,
    creation_time         BIGINT       NOT NULL,
    last_access_time      BIGINT       NOT NULL,
    max_inactive_interval INT          NOT NULL,
    expiry_time           BIGINT       NOT NULL,
    principal_name        VARCHAR(100),
    CONSTRAINT spring_session_pk PRIMARY KEY (primary_id)
);
CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36)     NOT NULL,
    attribute_name     VARCHAR(200) NOT NULL,
    attribute_bytes    BYTEA        NOT NULL,
    CONSTRAINT spring_session_attributes_pk PRIMARY KEY (session_primary_id, attribute_name),
    CONSTRAINT spring_session_attributes_fk FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id) ON DELETE CASCADE
);
