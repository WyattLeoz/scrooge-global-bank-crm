-- Phase 4 Task 4.2/4.3: durable local audit intent for import lifecycle and cursor maintenance.
--
-- The import run record (V6) holds operational counts and is retained for 30 days. This outbox holds
-- only the security audit intent for an import outcome and for a cursor reset/rewind operation. It
-- is delivered through the existing User Management audit identity, independently of the
-- transaction-read and account audit outboxes, and it is never purged by import retention cleanup.
--
-- Only sanitized fields are stored; this table declares no credential, financial, or raw-payload
-- column.

CREATE TABLE import_audit_outbox (
    event_id UUID NOT NULL,
    operation_id VARCHAR(128) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    run_id UUID,
    action VARCHAR(40) NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    reason_category VARCHAR(40),
    occurred_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0,
    delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    next_attempt_at TIMESTAMPTZ,
    last_error_category VARCHAR(40),
    failed_at TIMESTAMPTZ,
    redrive_count INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT pk_import_audit_outbox PRIMARY KEY (event_id),
    CONSTRAINT uq_import_audit_outbox_operation UNIQUE (operation_id),
    -- The action vocabulary is the two approved import audit actions only.
    CONSTRAINT ck_import_audit_outbox_action CHECK (
        action IN ('TRANSACTION_IMPORT_RUN', 'TRANSACTION_IMPORT_CURSOR_RESET')
    ),
    CONSTRAINT ck_import_audit_outbox_outcome CHECK (
        outcome IN ('SUCCEEDED', 'PARTIALLY_SUCCESSFUL', 'FAILED', 'DENIED')
    ),
    CONSTRAINT ck_import_audit_outbox_delivery_status CHECK (
        delivery_status IN ('PENDING', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_import_audit_outbox_attempts CHECK (attempts >= 0 AND redrive_count >= 0),
    CONSTRAINT ck_import_audit_outbox_identity_not_blank CHECK (
        btrim(operation_id) <> '' AND btrim(correlation_id) <> '' AND btrim(actor_id) <> ''
        AND btrim(action) <> '' AND btrim(outcome) <> ''
    ),
    CONSTRAINT ck_import_audit_outbox_timestamps CHECK (
        (next_attempt_at IS NULL OR next_attempt_at >= occurred_at)
        AND (delivered_at IS NULL OR delivered_at >= occurred_at)
        AND (failed_at IS NULL OR failed_at >= occurred_at)
        AND ((delivery_status = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_status <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE INDEX ix_import_audit_outbox_pending
    ON import_audit_outbox (delivery_status, next_attempt_at)
    WHERE delivery_status IN ('PENDING', 'FAILED');

COMMENT ON TABLE import_audit_outbox IS
    'Security audit intent for import lifecycle and cursor maintenance; immutable, never purged by import retention.';
COMMENT ON COLUMN import_audit_outbox.run_id IS
    'Import run correlation for a run-outcome event; null for a cursor reset performed outside a run.';
