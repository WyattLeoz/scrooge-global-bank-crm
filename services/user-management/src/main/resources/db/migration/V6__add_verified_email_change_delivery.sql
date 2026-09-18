-- Durable request delivery for verified login-email changes (UM-016a).
--
-- Existing crm_user addresses become retained reservation-ledger entries before
-- any request may claim a pending address. The primary key serialises all
-- current, former and pending claims of one normalised address.

ALTER TABLE email_change_request
    ADD COLUMN failed_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN previous_email VARCHAR(255),
    ADD CONSTRAINT ck_email_change_request_failed_attempts CHECK (failed_attempts BETWEEN 0 AND 5);

ALTER TABLE crm_email_reservation
    ADD COLUMN pending_request_id UUID,
    ADD CONSTRAINT fk_crm_email_reservation_pending_request
        FOREIGN KEY (pending_request_id) REFERENCES email_change_request (id);

INSERT INTO crm_email_reservation (email_normalized, user_id, reserved_at)
SELECT email_normalized, id, created_at
FROM crm_user
ON CONFLICT (email_normalized) DO NOTHING;

-- This outbox intentionally carries only a request reference. The dispatcher
-- re-reads state and derives the code at send time, so neither addresses nor
-- secrets are retained in a delivery queue.
CREATE TABLE notification_outbox (
    id UUID NOT NULL,
    notification_type VARCHAR(50) NOT NULL,
    email_change_request_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    claimed_at TIMESTAMPTZ,
    claimed_by VARCHAR(64),
    last_error VARCHAR(100),
    failed_at TIMESTAMPTZ,
    CONSTRAINT pk_notification_outbox PRIMARY KEY (id),
    CONSTRAINT uq_notification_outbox_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_notification_outbox_request
        FOREIGN KEY (email_change_request_id) REFERENCES email_change_request (id),
    CONSTRAINT ck_notification_outbox_status
        CHECK (status IN ('PENDING', 'CLAIMED', 'DELIVERED', 'SUPERSEDED', 'FAILED')),
    CONSTRAINT ck_notification_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_notification_outbox_claim_consistent CHECK (
        (claimed_at IS NULL) = (claimed_by IS NULL)
        AND (status <> 'CLAIMED' OR claimed_at IS NOT NULL)),
    CONSTRAINT ck_notification_outbox_completed_consistent CHECK (
        (status IN ('DELIVERED', 'SUPERSEDED')) = (completed_at IS NOT NULL)),
    CONSTRAINT ck_notification_outbox_failed_consistent CHECK (
        (status = 'FAILED') = (failed_at IS NOT NULL))
);

CREATE INDEX ix_notification_outbox_dispatch
    ON notification_outbox (status, next_attempt_at)
    WHERE status = 'PENDING';
CREATE INDEX ix_notification_outbox_stale_claim
    ON notification_outbox (claimed_at)
    WHERE status = 'CLAIMED';
