-- =====================================================================
-- Global Report: a catalog of reports. Each report is a row that says
-- which database function produces its data, its paging/sort settings,
-- which columns it shows and which filters it accepts.
-- Adding a report = a new migration with one function + catalog rows. No Java change.
--
-- REPORT FUNCTION CONTRACT (every rpt_report.procedure_name must follow it):
--
--   <name>(p_params jsonb,   -- validated filter values {"<param_key>": "<value>"}; missing key = no filter
--          p_sort   text,    -- one of the report's rpt_report_column.sort_key values (whitelisted in SMD)
--          p_dir    text,    -- 'asc' | 'desc'
--          p_limit  int,     -- page size
--          p_offset int)     -- (page - 1) * page size
--   RETURNS TABLE (total_count bigint,  -- rows matching the filters (same on every row: count(*) OVER ())
--                  row_data    jsonb)   -- one object per row: {"<column_key>": value, ...}
--
--   - Filtering, sorting and paging happen here, in the database. SMD never sorts or filters in the page.
--   - Read only: SMD calls it inside a READ ONLY transaction with a query timeout.
--   - Static SQL only (no EXECUTE / dynamic SQL): sort with CASE expressions, as below.
--   - Dates in p_params are 'YYYY-MM-DD', read in the session time zone (= SMD's JVM zone).
-- =====================================================================

CREATE TABLE rpt_report (
    id                BIGSERIAL    PRIMARY KEY,
    code              VARCHAR(50)  NOT NULL UNIQUE CHECK (code ~ '^[a-z0-9][a-z0-9-]*$'),   -- URL: /reports/<code>
    name              VARCHAR(100) NOT NULL,
    description       VARCHAR(500),
    category          VARCHAR(50)  NOT NULL DEFAULT 'General',      -- groups the report picker
    -- Function that returns the data (contract above). Plain lower-case name, no schema, no quotes.
    procedure_name    VARCHAR(63)  NOT NULL CHECK (procedure_name ~ '^[a-z_][a-z0-9_]*$'),
    -- Settings
    default_page_size INT          NOT NULL DEFAULT 20 CHECK (default_page_size BETWEEN 1 AND 500),
    max_page_size     INT          NOT NULL DEFAULT 100 CHECK (max_page_size BETWEEN 1 AND 500),
    default_sort_key  VARCHAR(50)  NOT NULL,                         -- must be a sort_key of one of its columns
    default_sort_dir  VARCHAR(4)   NOT NULL DEFAULT 'desc' CHECK (default_sort_dir IN ('asc', 'desc')),
    required_role     VARCHAR(20)  NOT NULL DEFAULT 'ADMIN',         -- bo_user.role allowed to open it
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    sort_order        INT          NOT NULL DEFAULT 0,               -- position in the picker
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_rpt_report_page CHECK (default_page_size <= max_page_size)
);

-- Columns shown in the table, in order.
CREATE TABLE rpt_report_column (
    id           BIGSERIAL    PRIMARY KEY,
    report_id    BIGINT       NOT NULL REFERENCES rpt_report (id) ON DELETE CASCADE,
    column_key   VARCHAR(50)  NOT NULL,             -- key in row_data
    label        VARCHAR(100) NOT NULL,
    data_type    VARCHAR(20)  NOT NULL CHECK (data_type IN
                     ('TEXT', 'NUMBER', 'DATETIME', 'DATE', 'BYTES', 'DURATION_MS', 'PILL')),
    -- NULL = not sortable. Otherwise the value sent as p_sort (may differ from column_key).
    sort_key     VARCHAR(50),
    -- PILL only: key in row_data holding the colour: safe | warn | danger | neutral.
    tone_key     VARCHAR(50),
    -- Optional link to an SMD page, {key} = row_data value. Must start with a single '/'.
    link_pattern VARCHAR(200)  CHECK (link_pattern ~ '^/[^/]'),
    position     INT          NOT NULL,
    CONSTRAINT ux_rpt_report_column UNIQUE (report_id, column_key),
    CONSTRAINT ck_rpt_report_column_tone CHECK (data_type = 'PILL' OR tone_key IS NULL)
);

-- Filters shown in the filter form, in order. Values are validated in SMD before they reach the function.
CREATE TABLE rpt_report_param (
    id            BIGSERIAL    PRIMARY KEY,
    report_id     BIGINT       NOT NULL REFERENCES rpt_report (id) ON DELETE CASCADE,
    param_key     VARCHAR(50)  NOT NULL CHECK (param_key ~ '^[a-z][a-z0-9_]*$'),   -- key in p_params
    label         VARCHAR(100) NOT NULL,
    param_type    VARCHAR(20)  NOT NULL CHECK (param_type IN ('TEXT', 'SELECT', 'DATE')),
    -- SELECT only: allowed values, [{"value": "SUCCESS", "label": "Success"}, ...]
    options       JSONB,
    placeholder   VARCHAR(100),
    max_length    INT          NOT NULL DEFAULT 100 CHECK (max_length BETWEEN 1 AND 500),   -- TEXT only
    default_value VARCHAR(100),
    position      INT          NOT NULL,
    CONSTRAINT ux_rpt_report_param UNIQUE (report_id, param_key),
    CONSTRAINT ck_rpt_report_param_options CHECK (
        (param_type = 'SELECT' AND jsonb_typeof(options) = 'array') OR (param_type <> 'SELECT' AND options IS NULL))
);

-- ---------------------------------------------------------------------
-- Report 1: OCR uploads (was "Recent uploads" on the ML › OCR page)
-- ---------------------------------------------------------------------
CREATE FUNCTION rpt_ocr_uploads(p_params jsonb, p_sort text, p_dir text, p_limit int, p_offset int)
RETURNS TABLE (total_count bigint, row_data jsonb)
LANGUAGE sql STABLE
AS $$
WITH f AS (
    SELECT u.id, u.created_at, u.original_name, u.status, u.error_code, u.source, u.size_bytes, u.duration_ms,
           CASE WHEN u.status = 'SUCCESS' AND jsonb_typeof(u.response_json -> 'data' -> 'messages') = 'array'
                THEN jsonb_array_length(u.response_json -> 'data' -> 'messages') END AS message_count
      FROM ocr_upload u
     WHERE (p_params ->> 'status' IS NULL OR u.status = p_params ->> 'status')
       AND (p_params ->> 'source' IS NULL OR u.source = p_params ->> 'source')
       AND (p_params ->> 'error_code' IS NULL OR u.error_code = upper(p_params ->> 'error_code'))
       AND (p_params ->> 'q' IS NULL OR u.original_name ILIKE
                '%' || replace(replace(replace(p_params ->> 'q', '\', '\\'), '%', '\%'), '_', '\_') || '%')
       AND (p_params ->> 'from' IS NULL OR u.created_at >= (p_params ->> 'from')::date)
       AND (p_params ->> 'to' IS NULL OR u.created_at < (p_params ->> 'to')::date + 1)
)
SELECT count(*) OVER (),
       jsonb_build_object(
           'id', f.id,
           'created_at', f.created_at,
           'original_name', f.original_name,
           'result', CASE f.status WHEN 'SUCCESS' THEN 'Success' WHEN 'PENDING' THEN 'Pending'
                                   ELSE coalesce(f.error_code, 'Failed') END,
           'result_tone', CASE f.status WHEN 'SUCCESS' THEN 'safe' WHEN 'PENDING' THEN 'warn' ELSE 'danger' END,
           'source', f.source,
           'size_bytes', f.size_bytes,
           'message_count', f.message_count,
           'duration_ms', f.duration_ms)
  FROM f
 ORDER BY
       CASE WHEN p_dir = 'asc'  AND p_sort = 'id'            THEN f.id            END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'id'            THEN f.id            END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'created_at'    THEN f.created_at    END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'created_at'    THEN f.created_at    END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'original_name' THEN lower(f.original_name) END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'original_name' THEN lower(f.original_name) END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'status'        THEN f.status        END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'status'        THEN f.status        END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'source'        THEN f.source        END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'source'        THEN f.source        END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'size_bytes'    THEN f.size_bytes    END ASC,
       CASE WHEN p_dir = 'desc' AND p_sort = 'size_bytes'    THEN f.size_bytes    END DESC,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'message_count' THEN f.message_count END ASC NULLS LAST,
       CASE WHEN p_dir = 'desc' AND p_sort = 'message_count' THEN f.message_count END DESC NULLS LAST,
       CASE WHEN p_dir = 'asc'  AND p_sort = 'duration_ms'   THEN f.duration_ms   END ASC NULLS LAST,
       CASE WHEN p_dir = 'desc' AND p_sort = 'duration_ms'   THEN f.duration_ms   END DESC NULLS LAST,
       f.id DESC                                    -- stable order between pages
 LIMIT p_limit OFFSET p_offset
$$;

INSERT INTO rpt_report (code, name, description, category, procedure_name,
                        default_page_size, max_page_size, default_sort_key, default_sort_dir, sort_order)
VALUES ('ocr-uploads', 'OCR uploads',
        'Every image uploaded on ML › OCR, with the SML result. Open a row to see the full result.',
        'ML', 'rpt_ocr_uploads', 20, 100, 'created_at', 'desc', 10);

INSERT INTO rpt_report_column (report_id, column_key, label, data_type, sort_key, tone_key, link_pattern, position)
SELECT r.id, c.column_key, c.label, c.data_type, c.sort_key, c.tone_key, c.link_pattern, c.position
  FROM rpt_report r,
       (VALUES ('id',            '#',        'NUMBER',      'id',            NULL,          NULL,           1),
               ('created_at',    'Time',     'DATETIME',    'created_at',    NULL,          NULL,           2),
               ('original_name', 'File',     'TEXT',        'original_name', NULL,          '/ml/ocr/{id}', 3),
               ('result',        'Result',   'PILL',        'status',        'result_tone', NULL,           4),
               ('source',        'Source',   'TEXT',        'source',        NULL,          NULL,           5),
               ('size_bytes',    'Size',     'BYTES',       'size_bytes',    NULL,          NULL,           6),
               ('message_count', 'Messages', 'NUMBER',      'message_count', NULL,          NULL,           7),
               ('duration_ms',   'Duration', 'DURATION_MS', 'duration_ms',   NULL,          NULL,           8))
           AS c (column_key, label, data_type, sort_key, tone_key, link_pattern, position)
 WHERE r.code = 'ocr-uploads';

INSERT INTO rpt_report_param (report_id, param_key, label, param_type, options, placeholder, max_length, position)
SELECT r.id, p.param_key, p.label, p.param_type, p.options::jsonb, p.placeholder, p.max_length, p.position
  FROM rpt_report r,
       (VALUES ('q',          'File name',  'TEXT',   NULL, 'Contains…', 100, 1),
               ('status',     'Status',     'SELECT',
                '[{"value":"SUCCESS","label":"Success"},{"value":"FAILED","label":"Failed"},{"value":"PENDING","label":"Pending"}]',
                NULL, 100, 2),
               ('error_code', 'Error code', 'TEXT',   NULL, 'e.g. IMG_TOO_SMALL', 50, 3),
               ('source',     'Source',     'SELECT',
                '[{"value":"web","label":"web"},{"value":"mobile","label":"mobile"}]', NULL, 100, 4),
               ('from',       'From',       'DATE',   NULL, NULL, 100, 5),
               ('to',         'To',         'DATE',   NULL, NULL, 100, 6))
           AS p (param_key, label, param_type, options, placeholder, max_length, position)
 WHERE r.code = 'ocr-uploads';
