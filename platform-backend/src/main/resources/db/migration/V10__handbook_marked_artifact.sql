ALTER TABLE handbook_inspection
    ADD COLUMN marked_artifact_attempt integer,
    ADD COLUMN marked_artifact_size bigint,
    ADD COLUMN marked_artifact_sha256 varchar(64);

ALTER TABLE handbook_inspection
    ADD CONSTRAINT handbook_marked_artifact_evidence CHECK (
      (marked_artifact_attempt IS NULL AND marked_artifact_size IS NULL AND marked_artifact_sha256 IS NULL)
      OR (marked_artifact_attempt IS NOT NULL AND marked_artifact_size IS NOT NULL
          AND marked_artifact_sha256 IS NOT NULL
          AND marked_artifact_attempt BETWEEN 1 AND 3
          AND marked_artifact_attempt = attempts
          AND marked_artifact_size BETWEEN 1 AND 52428800
          AND marked_artifact_sha256 ~ '^[0-9a-f]{64}$')
    ),
    ADD CONSTRAINT handbook_marked_artifact_success CHECK (
      status = 'SUCCESS' OR marked_artifact_attempt IS NULL
    );
