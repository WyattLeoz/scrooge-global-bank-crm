-- Transactions arrive as bank files, each imported as its own run. A run records the file it read
-- (name, where it was found, size, SHA-256, the format its content was recognised as, and the count
-- its trailer declared) and, when one line made the file fail, that line. A rejected line keeps its
-- line number and the name of the column at fault, never a value.
--
-- Everything is additive. The new columns are nullable, so the previous release keeps inserting and
-- completing change-stream runs without them. The stage and status checks only widen: a file can
-- fail while being checked (VALIDATE), and a file identical to one already imported is SKIPPED.
-- The previous release cannot read a SKIPPED run back; that is accepted on dev (see the plan).

ALTER TABLE import_run
    ADD COLUMN file_name VARCHAR(255),
    ADD COLUMN file_object_key VARCHAR(1024),
    ADD COLUMN file_size_bytes BIGINT,
    ADD COLUMN file_sha256 VARCHAR(64),
    ADD COLUMN file_format VARCHAR(16),
    ADD COLUMN expected_record_count INTEGER,
    ADD COLUMN failed_line_number INTEGER;

ALTER TABLE import_run
    ADD CONSTRAINT ck_import_run_file_size CHECK (file_size_bytes IS NULL OR file_size_bytes >= 0),
    ADD CONSTRAINT ck_import_run_file_sha256 CHECK (file_sha256 IS NULL OR file_sha256 ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_import_run_expected_record_count CHECK (
        expected_record_count IS NULL OR expected_record_count >= 0
    ),
    ADD CONSTRAINT ck_import_run_failed_line_number CHECK (
        failed_line_number IS NULL OR failed_line_number >= 1
    );

ALTER TABLE import_run DROP CONSTRAINT ck_import_run_failure_stage;
ALTER TABLE import_run ADD CONSTRAINT ck_import_run_failure_stage CHECK (
    failure_stage IS NULL OR failure_stage IN ('FETCH', 'VALIDATE', 'SAVE')
);

ALTER TABLE import_run DROP CONSTRAINT ck_import_run_status;
ALTER TABLE import_run ADD CONSTRAINT ck_import_run_status CHECK (
    status IN ('RUNNING', 'SUCCEEDED', 'PARTIALLY_SUCCESSFUL', 'FAILED', 'SKIPPED')
);

-- The completion audit of a skipped file carries the same outcome (V10 named this check).
ALTER TABLE import_audit_outbox DROP CONSTRAINT ck_import_audit_outbox_outcome;
ALTER TABLE import_audit_outbox ADD CONSTRAINT ck_import_audit_outbox_outcome CHECK (
    outcome IN ('SUCCEEDED', 'PARTIALLY_SUCCESSFUL', 'FAILED', 'DENIED', 'SKIPPED')
);

ALTER TABLE import_rejection
    ADD COLUMN line_number INTEGER,
    ADD COLUMN field_name VARCHAR(64);

ALTER TABLE import_rejection
    ADD CONSTRAINT ck_import_rejection_line_number CHECK (line_number IS NULL OR line_number >= 1);

COMMENT ON COLUMN import_run.file_name IS
    'The bank file this run imported, as the bank named it; null for a change-stream run.';
COMMENT ON COLUMN import_run.file_sha256 IS
    'SHA-256 of the file content in lowercase hex, for duplicate and retry detection.';
COMMENT ON COLUMN import_rejection.field_name IS
    'The bank file column at fault; a column name only, never a value.';
