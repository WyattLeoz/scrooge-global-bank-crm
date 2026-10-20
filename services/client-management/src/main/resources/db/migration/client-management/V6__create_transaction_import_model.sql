-- Phase 1 Task 1.2: transaction storage, import state, business-event outbox, migration ledger.
--
-- Transactions are read-only for CRM users and are owned by the external core-banking source.
-- The CRM UUID `transaction_id` is a public, stable identifier; `(source_system, bank_transaction_id)`
-- is the import idempotency key. A transaction must resolve to exactly one client and one of that
-- client's accounts, proven by a composite foreign key against the account/client ownership key.
--
-- The physical table is `bank_transaction` so the SQL keyword `transaction` is never used as an
-- unquoted identifier.

CREATE TABLE bank_transaction (
    transaction_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    bank_transaction_id VARCHAR(200) NOT NULL,
    client_id UUID NOT NULL,
    account_id UUID NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    type VARCHAR(16) NOT NULL,
    -- Fixed-precision money; binary floating point is prohibited.
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(16) NOT NULL,
    source_updated_at TIMESTAMPTZ,
    imported_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_bank_transaction PRIMARY KEY (transaction_id),
    -- Source identity is unique and is the import idempotency key.
    CONSTRAINT uq_bank_transaction_source_identity UNIQUE (source_system, bank_transaction_id),
    -- Ownership: the (account_id, client_id) pair must exist on bank_account, proving that the
    -- transaction's account belongs to the transaction's client. The account FK is retained for
    -- soft-deleted accounts because bank_account rows are never hard-deleted.
    CONSTRAINT fk_bank_transaction_account_owner FOREIGN KEY (account_id, client_id)
        REFERENCES bank_account (account_id, client_id),
    -- Client and legal entity must be consistent with the client record.
    CONSTRAINT fk_bank_transaction_client_entity FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id),
    CONSTRAINT ck_bank_transaction_type CHECK (type IN ('DEPOSIT', 'WITHDRAWAL')),
    CONSTRAINT ck_bank_transaction_status CHECK (status IN ('COMPLETED', 'PENDING', 'FAILED')),
    CONSTRAINT ck_bank_transaction_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_bank_transaction_currency_iso4217 CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_bank_transaction_identity_not_blank CHECK (
        btrim(source_system) <> '' AND btrim(bank_transaction_id) <> ''
    ),
    CONSTRAINT ck_bank_transaction_timestamps CHECK (
        imported_at >= occurred_at
        AND (source_updated_at IS NULL OR source_updated_at >= occurred_at)
    )
);

CREATE INDEX ix_bank_transaction_client_occurred
    ON bank_transaction (client_id, occurred_at DESC, transaction_id);

CREATE INDEX ix_bank_transaction_account_occurred
    ON bank_transaction (account_id, occurred_at DESC, transaction_id);

CREATE INDEX ix_bank_transaction_entity_source
    ON bank_transaction (legal_entity_id, source_system);

COMMENT ON TABLE bank_transaction IS
    'Immutable imported bank transactions; source-owned content, CRM UUID primary key, no CRM writes.';
COMMENT ON COLUMN bank_transaction.transaction_id IS
    'CRM-generated public identifier, stable for the life of the record.';
COMMENT ON COLUMN bank_transaction.amount IS
    'Positive NUMERIC(19,4) decimal; a trigger validates it against bank_account.currency.';

-- Enforce at the database that the stored currency matches the owning account's currency, and
-- that the association (client/account) of an existing bank transaction never changes. Application
-- validation duplicates these rules; the trigger is the authoritative backstop for direct inserts.
CREATE FUNCTION validate_transaction_currency() RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    account_currency VARCHAR(3);
BEGIN
    SELECT currency INTO account_currency
    FROM bank_account
    WHERE account_id = NEW.account_id AND client_id = NEW.client_id;

    IF account_currency IS NULL THEN
        RAISE EXCEPTION 'transaction account % does not belong to client %',
            NEW.account_id, NEW.client_id USING ERRCODE = '23503';
    END IF;

    IF NEW.currency <> account_currency THEN
        RAISE EXCEPTION 'transaction currency % does not match account currency %',
            NEW.currency, account_currency USING ERRCODE = '23514';
    END IF;

    RETURN NEW;
END;
$$;

CREATE FUNCTION reject_transaction_association_change() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.transaction_id <> OLD.transaction_id
        OR NEW.source_system <> OLD.source_system
        OR NEW.bank_transaction_id <> OLD.bank_transaction_id
        OR NEW.client_id <> OLD.client_id
        OR NEW.account_id <> OLD.account_id
        OR NEW.legal_entity_id <> OLD.legal_entity_id THEN
        RAISE EXCEPTION 'transaction identity and association are immutable'
            USING ERRCODE = '23000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION reject_transaction_delete() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'transaction rows are never hard-deleted' USING ERRCODE = '23000';
END;
$$;

CREATE TRIGGER bank_transaction_validate_currency
    BEFORE INSERT OR UPDATE ON bank_transaction
    FOR EACH ROW EXECUTE FUNCTION validate_transaction_currency();

CREATE TRIGGER bank_transaction_association_immutable
    BEFORE UPDATE ON bank_transaction
    FOR EACH ROW EXECUTE FUNCTION reject_transaction_association_change();

CREATE TRIGGER bank_transaction_no_hard_delete
    BEFORE DELETE ON bank_transaction
    FOR EACH ROW EXECUTE FUNCTION reject_transaction_delete();

-- Import checkpoint: the committed opaque source cursor, uniquely identified per source within a
-- legal-entity deployment.
CREATE TABLE import_checkpoint (
    checkpoint_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    committed_cursor VARCHAR(512),
    last_run_id UUID,
    updated_at TIMESTAMPTZ NOT NULL,
    record_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_import_checkpoint PRIMARY KEY (checkpoint_id),
    CONSTRAINT uq_import_checkpoint_source_entity UNIQUE (source_system, legal_entity_id),
    CONSTRAINT ck_import_checkpoint_record_version CHECK (record_version >= 0),
    CONSTRAINT ck_import_checkpoint_identity_not_blank CHECK (
        btrim(source_system) <> '' AND btrim(legal_entity_id) <> ''
    )
);

COMMENT ON TABLE import_checkpoint IS
    'Committed opaque source cursor per (source system, legal-entity deployment); one active run advances it.';

-- Import run: lifecycle and counts for a single import execution.
CREATE TABLE import_run (
    run_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    cursor_before VARCHAR(512),
    cursor_after VARCHAR(512),
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    status VARCHAR(32) NOT NULL,
    processed_count INTEGER NOT NULL DEFAULT 0,
    accepted_count INTEGER NOT NULL DEFAULT 0,
    rejected_count INTEGER NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_import_run PRIMARY KEY (run_id),
    CONSTRAINT ck_import_run_status CHECK (
        status IN ('RUNNING', 'SUCCEEDED', 'PARTIALLY_SUCCESSFUL', 'FAILED')
    ),
    CONSTRAINT ck_import_run_counts CHECK (
        processed_count >= 0 AND accepted_count >= 0 AND rejected_count >= 0
        AND processed_count >= accepted_count + rejected_count
    ),
    CONSTRAINT ck_import_run_identity_not_blank CHECK (
        btrim(source_system) <> '' AND btrim(legal_entity_id) <> ''
    )
);

CREATE INDEX ix_import_run_entity_source_started
    ON import_run (legal_entity_id, source_system, started_at DESC);

-- Retention index for the 30-day operational cleanup; audit records are excluded by design.
CREATE INDEX ix_import_run_expiry
    ON import_run (expires_at);

COMMENT ON TABLE import_run IS
    'Operational import-run history retained for 30 days via expires_at, then purged. Never an audit record.';

-- Import rejection: sanitized evidence for a record that could not be accepted.
CREATE TABLE import_rejection (
    rejection_id UUID NOT NULL,
    run_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    source_record_key VARCHAR(200),
    reason_code VARCHAR(64) NOT NULL,
    reason_detail VARCHAR(500),
    -- Sanitized, redacted payload; credentials and unnecessary personal/financial data removed.
    redacted_payload TEXT,
    occurred_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_import_rejection PRIMARY KEY (rejection_id),
    CONSTRAINT fk_import_rejection_run FOREIGN KEY (run_id) REFERENCES import_run (run_id)
        ON DELETE CASCADE,
    CONSTRAINT ck_import_rejection_identity_not_blank CHECK (
        btrim(source_system) <> '' AND btrim(legal_entity_id) <> ''
        AND btrim(reason_code) <> ''
    )
);

CREATE INDEX ix_import_rejection_run
    ON import_rejection (run_id);

CREATE INDEX ix_import_rejection_expiry
    ON import_rejection (expires_at);

COMMENT ON TABLE import_rejection IS
    'Sanitized record-rejection evidence retained for 30 days via expires_at; contains no raw payload secrets.';

-- Business-event outbox: metadata-only TransactionsImported events, delivered independently of audit.
CREATE TABLE business_event_outbox (
    event_id UUID NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    aggregate_type VARCHAR(64) NOT NULL,
    aggregate_id UUID NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    -- Metadata-only JSON payload; contains no transaction amounts or raw source payloads.
    payload JSONB NOT NULL,
    deduplication_key VARCHAR(200) NOT NULL,
    delivery_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_business_event_outbox PRIMARY KEY (event_id),
    CONSTRAINT uq_business_event_outbox_deduplication_key UNIQUE (deduplication_key),
    CONSTRAINT ck_business_event_outbox_delivery_state CHECK (
        delivery_state IN ('PENDING', 'IN_PROGRESS', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_business_event_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_business_event_outbox_identity_not_blank CHECK (
        btrim(event_type) <> '' AND btrim(aggregate_type) <> '' AND btrim(legal_entity_id) <> ''
        AND btrim(deduplication_key) <> ''
    ),
    CONSTRAINT ck_business_event_outbox_timestamps CHECK (
        available_at >= created_at
        AND (last_attempt_at IS NULL OR last_attempt_at >= created_at)
        AND ((delivery_state = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_state <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE INDEX ix_business_event_outbox_pending
    ON business_event_outbox (delivery_state, available_at)
    WHERE delivery_state IN ('PENDING', 'FAILED');

COMMENT ON TABLE business_event_outbox IS
    'Metadata-only business events (TransactionsImported); separate from and never a substitute for security audit.';

-- Migration ledger: one row per migrated source account, with a content digest, so the Phase 6
-- account cutover is idempotent and conflicting source data fails visibly instead of overwriting.
CREATE TABLE account_migration_ledger (
    ledger_id UUID NOT NULL,
    source_system VARCHAR(64) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    source_account_id UUID NOT NULL,
    target_account_id UUID NOT NULL,
    content_digest VARCHAR(64) NOT NULL,
    migrated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_account_migration_ledger PRIMARY KEY (ledger_id),
    CONSTRAINT uq_account_migration_ledger_source UNIQUE (source_system, source_account_id),
    CONSTRAINT fk_account_migration_ledger_target FOREIGN KEY (target_account_id)
        REFERENCES bank_account (account_id),
    CONSTRAINT ck_account_migration_ledger_digest CHECK (content_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_account_migration_ledger_identity_not_blank CHECK (
        btrim(source_system) <> '' AND btrim(legal_entity_id) <> ''
    )
);

CREATE INDEX ix_account_migration_ledger_entity
    ON account_migration_ledger (legal_entity_id, source_system);

COMMENT ON TABLE account_migration_ledger IS
    'Identifier-preserving account migration evidence with content digests; reruns are idempotent.';
