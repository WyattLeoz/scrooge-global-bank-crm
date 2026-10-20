-- Phase 3 Task 3.2: durable local audit capture for successful transaction read operations.
--
-- Transaction reads are audited with the same local-outbox pattern already used for account
-- mutations and denial evidence: the intent is committed to Client Management's own database
-- before the protected operation returns, and an independent dispatcher delivers it to the
-- User Management-owned shared audit store. The record stores only actor, action, outcome,
-- identifiers, correlation ID, legal-entity deployment identity, reason category, and instant.
-- Amounts, descriptions, secrets, and raw source payloads are never stored here.

CREATE TABLE transaction_read_audit_outbox (
    event_id UUID NOT NULL,
    -- Idempotency key for the delivery attempt; unique so a replayed insert cannot duplicate.
    operation_id VARCHAR(128) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    -- Null when an authorization-dependency failure or unresolved-detail denial happens before the
    -- owning client can be resolved; at least one resource identifier is always present.
    client_id UUID,
    -- Null for client-scoped collection reads that must not invent an account identifier.
    account_id UUID,
    -- Null for collection reads that must not invent a transaction identifier.
    transaction_id UUID,
    legal_entity_id VARCHAR(64) NOT NULL,
    action VARCHAR(40) NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    -- Reason category for a denied or dependency-failed read; null for a successful read.
    reason_category VARCHAR(40),
    occurred_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0,
    delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    next_attempt_at TIMESTAMPTZ,
    last_error_category VARCHAR(40),
    failed_at TIMESTAMPTZ,
    redrive_count INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT pk_transaction_read_audit_outbox PRIMARY KEY (event_id),
    CONSTRAINT uq_transaction_read_audit_outbox_operation UNIQUE (operation_id),
    CONSTRAINT ck_transaction_read_audit_outbox_action CHECK (
        action IN ('TRANSACTIONS_LISTED', 'TRANSACTION_READ')
    ),
    CONSTRAINT ck_transaction_read_audit_outbox_outcome CHECK (
        outcome IN ('SUCCEEDED', 'DENIED', 'FAILED')
    ),
    CONSTRAINT ck_transaction_read_audit_outbox_delivery_status CHECK (
        delivery_status IN ('PENDING', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_transaction_read_audit_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_transaction_read_audit_outbox_redrive_count CHECK (redrive_count >= 0),
    CONSTRAINT ck_transaction_read_audit_outbox_identity_not_blank CHECK (
        btrim(operation_id) <> ''
        AND btrim(correlation_id) <> ''
        AND btrim(actor_id) <> ''
        AND btrim(legal_entity_id) <> ''
        AND btrim(action) <> ''
        AND btrim(outcome) <> ''
    ),
    CONSTRAINT ck_transaction_read_audit_outbox_resource CHECK (
        client_id IS NOT NULL OR account_id IS NOT NULL OR transaction_id IS NOT NULL
    ),
    CONSTRAINT ck_transaction_read_audit_outbox_delivery_state CHECK (
        (delivery_status = 'DELIVERED' AND delivered_at IS NOT NULL)
        OR (delivery_status <> 'DELIVERED' AND delivered_at IS NULL)
    )
);

CREATE INDEX ix_transaction_read_audit_outbox_pending
    ON transaction_read_audit_outbox (next_attempt_at, occurred_at)
    WHERE delivery_status = 'PENDING';

CREATE INDEX ix_transaction_read_audit_outbox_client
    ON transaction_read_audit_outbox (client_id, occurred_at DESC);

COMMENT ON TABLE transaction_read_audit_outbox IS
    'Append-only transaction read audit intent; delivered through the existing User Management audit path.';
COMMENT ON COLUMN transaction_read_audit_outbox.transaction_id IS
    'Identifies the read transaction for detail reads; a collection read records no transaction id.';
