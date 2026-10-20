ALTER TABLE import_audit_outbox
    ADD COLUMN sanitized_payload JSONB;

ALTER TABLE import_audit_outbox DROP CONSTRAINT ck_import_audit_outbox_action;
ALTER TABLE import_audit_outbox ADD CONSTRAINT ck_import_audit_outbox_action CHECK (
    action IN (
        'TRANSACTION_IMPORT_STARTED',
        'TRANSACTION_IMPORT_COMPLETED',
        'TRANSACTION_IMPORT_RUN',
        'TRANSACTION_IMPORT_CURSOR_RESET'
    )
);

COMMENT ON COLUMN import_audit_outbox.sanitized_payload IS
    'Bounded metadata-only JSON evidence; never contains credentials, raw source records, or financial data.';
