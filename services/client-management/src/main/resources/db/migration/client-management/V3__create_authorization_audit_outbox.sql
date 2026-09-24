CREATE TABLE authorization_audit_event (
    event_id UUID NOT NULL,
    correlation_id VARCHAR(100) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    actor_reference VARCHAR(255) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    reason VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_authorization_audit_event PRIMARY KEY (event_id),
    CONSTRAINT ck_authorization_audit_event_identity CHECK (
        btrim(correlation_id) <> ''
        AND btrim(legal_entity_id) <> ''
        AND btrim(actor_reference) <> ''
        AND btrim(reason) <> ''
    ),
    CONSTRAINT ck_authorization_audit_event_outcome CHECK (outcome IN ('DENIED', 'FAILED'))
);

CREATE TABLE authorization_audit_outbox (
    event_id UUID NOT NULL,
    deduplication_key VARCHAR(200) NOT NULL,
    delivery_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_authorization_audit_outbox PRIMARY KEY (event_id),
    CONSTRAINT fk_authorization_audit_outbox_event FOREIGN KEY (event_id)
        REFERENCES authorization_audit_event (event_id),
    CONSTRAINT uq_authorization_audit_outbox_deduplication_key UNIQUE (deduplication_key),
    CONSTRAINT ck_authorization_audit_outbox_deduplication_key CHECK (btrim(deduplication_key) <> ''),
    CONSTRAINT ck_authorization_audit_outbox_delivery_state CHECK (
        delivery_state IN ('PENDING', 'IN_PROGRESS', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_authorization_audit_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_authorization_audit_outbox_timestamps CHECK (
        available_at >= created_at
        AND (last_attempt_at IS NULL OR last_attempt_at >= created_at)
        AND ((delivery_state = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_state <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE INDEX ix_authorization_audit_outbox_pending
    ON authorization_audit_outbox (delivery_state, available_at)
    WHERE delivery_state IN ('PENDING', 'FAILED');

CREATE TRIGGER authorization_audit_event_append_only
    BEFORE UPDATE OR DELETE ON authorization_audit_event
    FOR EACH ROW EXECUTE FUNCTION reject_append_only_change();

COMMENT ON TABLE authorization_audit_event IS
    'Minimal denied or failed current-state authorization checks; bearer and session tokens are never stored.';
