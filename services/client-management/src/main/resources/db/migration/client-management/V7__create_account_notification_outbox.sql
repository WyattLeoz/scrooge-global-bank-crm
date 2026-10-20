-- Phase 1 follow-up: account notification intent.
--
-- Task 1.1 requires each account mutation to persist audit *and notification* intent in the same
-- database transaction. Account audit intent is already recorded in `account_audit_outbox` (V5).
-- This migration adds the matching account-scoped notification outbox so an account-created or
-- account-deleted notification is committed atomically with the account row.
--
-- The event carries intent only (no recipient address). Phase 2 maps these intents onto Client
-- Management's existing email/notification delivery path without duplicating delivery, so no
-- client PII is copied here.

CREATE TABLE account_notification_outbox (
    event_id UUID NOT NULL,
    operation_id VARCHAR(128) NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    client_id UUID NOT NULL,
    account_id UUID NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    deduplication_key VARCHAR(200) NOT NULL,
    delivery_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_account_notification_outbox PRIMARY KEY (event_id),
    CONSTRAINT uq_account_notification_outbox_deduplication_key UNIQUE (deduplication_key),
    CONSTRAINT ck_account_notification_outbox_event_type CHECK (
        event_type IN ('ACCOUNT_CREATED', 'ACCOUNT_DELETED')
    ),
    CONSTRAINT ck_account_notification_outbox_delivery_state CHECK (
        delivery_state IN ('PENDING', 'IN_PROGRESS', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_account_notification_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_account_notification_outbox_identity_not_blank CHECK (
        btrim(operation_id) <> ''
        AND btrim(correlation_id) <> ''
        AND btrim(deduplication_key) <> ''
    ),
    CONSTRAINT ck_account_notification_outbox_timestamps CHECK (
        available_at >= created_at
        AND (last_attempt_at IS NULL OR last_attempt_at >= created_at)
        AND ((delivery_state = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_state <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE INDEX ix_account_notification_outbox_pending
    ON account_notification_outbox (delivery_state, available_at)
    WHERE delivery_state IN ('PENDING', 'FAILED');

CREATE INDEX ix_account_notification_outbox_account
    ON account_notification_outbox (account_id, occurred_at DESC);

COMMENT ON TABLE account_notification_outbox IS
    'Append-only account notification intent committed in the same transaction as the account row; carries no PII.';
