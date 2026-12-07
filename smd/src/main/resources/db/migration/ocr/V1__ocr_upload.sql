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
