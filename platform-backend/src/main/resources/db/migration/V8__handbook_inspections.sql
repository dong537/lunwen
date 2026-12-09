CREATE TABLE handbook_inspection (
    id uuid PRIMARY KEY,
    student_id bigint NOT NULL REFERENCES sys_user(id) ON DELETE RESTRICT,
    original_filename varchar(255) NOT NULL,
    file_size bigint NOT NULL CHECK (file_size > 0 AND file_size <= 52428800),
    original_sha256 varchar(64) NOT NULL CHECK (original_sha256 ~ '^[0-9a-f]{64}$'),
    original_available boolean NOT NULL DEFAULT false,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING','PROCESSING','SUCCESS','FAILED')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    upload_expires_at timestamptz NOT NULL,
    next_attempt_at timestamptz,
    started_at timestamptz,
    completed_at timestamptz,
    error_code varchar(64),
    error_message varchar(500),
    result_schema_version varchar(32),
    ruleset_version varchar(64),
    result jsonb,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT handbook_result_state CHECK (
      (status='SUCCESS' AND result IS NOT NULL AND result_schema_version IS NOT NULL AND ruleset_version IS NOT NULL AND completed_at IS NOT NULL)
      OR (status<>'SUCCESS' AND result IS NULL AND result_schema_version IS NULL AND ruleset_version IS NULL)),
    CONSTRAINT handbook_processing_source CHECK (status NOT IN ('PROCESSING','SUCCESS') OR (original_available AND started_at IS NOT NULL AND attempts>0))
);
CREATE INDEX idx_handbook_student_created ON handbook_inspection(student_id,created_at DESC,id DESC);
CREATE INDEX idx_handbook_pending ON handbook_inspection(status,next_attempt_at,started_at);
