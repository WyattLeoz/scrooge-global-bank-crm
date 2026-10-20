CREATE TABLE account_migration_outbox_ledger (
    ledger_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    source_row_type VARCHAR(20) NOT NULL,
    source_row_id UUID NOT NULL,
    target_row_id UUID NOT NULL,
    content_digest VARCHAR(64) NOT NULL,
    migrated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_account_migration_outbox_ledger PRIMARY KEY (ledger_id),
    CONSTRAINT uq_account_migration_outbox_ledger_source
        UNIQUE (source_system, source_row_type, source_row_id),
    CONSTRAINT ck_account_migration_outbox_ledger_type
        CHECK (source_row_type IN ('AUDIT', 'RESERVATION', 'NOTIFICATION')),
    CONSTRAINT ck_account_migration_outbox_ledger_digest
        CHECK (content_digest ~ '^[0-9a-f]{64}$')
);

CREATE INDEX ix_account_migration_outbox_ledger_entity
    ON account_migration_outbox_ledger (legal_entity_id, source_system, source_row_type);

COMMENT ON TABLE account_migration_outbox_ledger IS
    'Digest evidence for migrated account audit, reservation, and notification source rows';
