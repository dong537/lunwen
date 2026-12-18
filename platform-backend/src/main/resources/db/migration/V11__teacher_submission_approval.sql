ALTER TABLE submission
    ADD COLUMN teacher_approved_at timestamptz,
    ADD COLUMN teacher_approved_by bigint,
    ADD CONSTRAINT fk_submission_teacher_approved_by
        FOREIGN KEY (teacher_approved_by) REFERENCES sys_user(id),
    ADD CONSTRAINT ck_submission_teacher_approval_pair CHECK (
        (teacher_approved_at IS NULL AND teacher_approved_by IS NULL)
        OR (teacher_approved_at IS NOT NULL AND teacher_approved_by IS NOT NULL)
    ),
    ADD CONSTRAINT ck_submission_teacher_approval_success CHECK (
        teacher_approved_at IS NULL OR status = 'SUCCESS'
    );
