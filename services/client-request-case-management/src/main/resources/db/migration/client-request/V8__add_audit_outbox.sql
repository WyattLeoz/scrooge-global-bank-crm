-- Additive delivery journal for publishing the existing case timeline to the
-- centralized audit pipeline. Existing timeline entries are backfilled; no
-- case data or prior migration is rewritten.
CREATE TABLE audit_outbox (
    event_id        UUID PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    case_id         UUID         NOT NULL,
    client_id       VARCHAR(100),
    action          VARCHAR(80)  NOT NULL,
    actor_id        VARCHAR(128) NOT NULL,
    occurred_at     TIMESTAMPTZ  NOT NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    attempt_count   INTEGER      NOT NULL DEFAULT 0,
    available_at    TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at    TIMESTAMPTZ,
    last_error      VARCHAR(120),
    CONSTRAINT fk_audit_outbox_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT ck_audit_outbox_status CHECK (status IN ('PENDING', 'DELIVERED')),
    CONSTRAINT ck_audit_outbox_attempt_count CHECK (attempt_count >= 0)
);

CREATE INDEX ix_audit_outbox_dispatch
    ON audit_outbox (status, available_at) WHERE status = 'PENDING';

INSERT INTO audit_outbox (
    event_id, idempotency_key, case_id, client_id, action, actor_id, occurred_at
)
SELECT event.id,
       'case-event:' || event.id,
       event.case_id,
       request_case.client_ref,
       'CASE_' || event.event_type,
       event.actor_id,
       event.occurred_at
FROM case_event event
JOIN request_case ON request_case.id = event.case_id
ON CONFLICT (event_id) DO NOTHING;
