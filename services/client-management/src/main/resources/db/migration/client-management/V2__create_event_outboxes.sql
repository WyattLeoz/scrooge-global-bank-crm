CREATE TABLE audit_event (
    event_id UUID NOT NULL,
    correlation_id VARCHAR(100) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(100) NOT NULL,
    client_id UUID NOT NULL,
    action VARCHAR(16) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    encryption_key_id VARCHAR(200) NOT NULL,
    encrypted_change_data BYTEA NOT NULL,
    CONSTRAINT pk_audit_event PRIMARY KEY (event_id),
    CONSTRAINT ck_audit_event_identity CHECK (
        btrim(correlation_id) <> '' AND btrim(legal_entity_id) <> '' AND btrim(actor_id) <> ''
    ),
    CONSTRAINT ck_audit_event_action CHECK (action IN ('CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY')),
    CONSTRAINT ck_audit_event_outcome CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILED')),
    CONSTRAINT ck_audit_event_encrypted_data CHECK (
        btrim(encryption_key_id) <> '' AND octet_length(encrypted_change_data) > 0
    )
);

CREATE TABLE audit_outbox (
    event_id UUID NOT NULL,
    deduplication_key VARCHAR(200) NOT NULL,
    delivery_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_audit_outbox PRIMARY KEY (event_id),
    CONSTRAINT fk_audit_outbox_event FOREIGN KEY (event_id) REFERENCES audit_event (event_id),
    CONSTRAINT uq_audit_outbox_deduplication_key UNIQUE (deduplication_key),
    CONSTRAINT ck_audit_outbox_deduplication_key CHECK (btrim(deduplication_key) <> ''),
    CONSTRAINT ck_audit_outbox_delivery_state CHECK (
        delivery_state IN ('PENDING', 'IN_PROGRESS', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_audit_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_audit_outbox_timestamps CHECK (
        available_at >= created_at
        AND (last_attempt_at IS NULL OR last_attempt_at >= created_at)
        AND ((delivery_state = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_state <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE TABLE email_event (
    event_id UUID NOT NULL,
    correlation_id VARCHAR(100) NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(100) NOT NULL,
    client_id UUID NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_email_event PRIMARY KEY (event_id),
    CONSTRAINT ck_email_event_identity CHECK (
        btrim(correlation_id) <> '' AND btrim(legal_entity_id) <> '' AND btrim(actor_id) <> ''
    ),
    CONSTRAINT ck_email_event_type CHECK (
        event_type IN ('CLIENT_CREATED', 'VERIFICATION_CHANGED', 'PROFILE_UPDATED', 'CLIENT_DELETED')
    )
);

CREATE TABLE email_recipient (
    recipient_id UUID NOT NULL,
    email_event_id UUID NOT NULL,
    address_fingerprint CHAR(64) NOT NULL,
    encryption_key_id VARCHAR(200) NOT NULL,
    encrypted_address BYTEA NOT NULL,
    CONSTRAINT pk_email_recipient PRIMARY KEY (recipient_id),
    CONSTRAINT fk_email_recipient_event FOREIGN KEY (email_event_id) REFERENCES email_event (event_id),
    CONSTRAINT uq_email_recipient_event_fingerprint UNIQUE (email_event_id, address_fingerprint),
    CONSTRAINT ck_email_recipient_fingerprint CHECK (address_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_email_recipient_encrypted_address CHECK (
        btrim(encryption_key_id) <> '' AND octet_length(encrypted_address) > 0
    )
);

CREATE TABLE email_outbox (
    event_id UUID NOT NULL,
    deduplication_key VARCHAR(200) NOT NULL,
    delivery_state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    last_attempt_at TIMESTAMPTZ,
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_email_outbox PRIMARY KEY (event_id),
    CONSTRAINT fk_email_outbox_event FOREIGN KEY (event_id) REFERENCES email_event (event_id),
    CONSTRAINT uq_email_outbox_deduplication_key UNIQUE (deduplication_key),
    CONSTRAINT ck_email_outbox_deduplication_key CHECK (btrim(deduplication_key) <> ''),
    CONSTRAINT ck_email_outbox_delivery_state CHECK (
        delivery_state IN ('PENDING', 'IN_PROGRESS', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_email_outbox_attempt_count CHECK (attempt_count >= 0),
    CONSTRAINT ck_email_outbox_timestamps CHECK (
        available_at >= created_at
        AND (last_attempt_at IS NULL OR last_attempt_at >= created_at)
        AND ((delivery_state = 'DELIVERED' AND delivered_at IS NOT NULL)
            OR (delivery_state <> 'DELIVERED' AND delivered_at IS NULL))
    )
);

CREATE INDEX ix_audit_outbox_pending
    ON audit_outbox (delivery_state, available_at)
    WHERE delivery_state IN ('PENDING', 'FAILED');

CREATE INDEX ix_email_outbox_pending
    ON email_outbox (delivery_state, available_at)
    WHERE delivery_state IN ('PENDING', 'FAILED');

CREATE FUNCTION reject_append_only_change() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = '23000';
END;
$$;

CREATE TRIGGER audit_event_append_only
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION reject_append_only_change();

CREATE TRIGGER email_event_append_only
    BEFORE UPDATE OR DELETE ON email_event
    FOR EACH ROW EXECUTE FUNCTION reject_append_only_change();

CREATE TRIGGER email_recipient_append_only
    BEFORE UPDATE OR DELETE ON email_recipient
    FOR EACH ROW EXECUTE FUNCTION reject_append_only_change();

COMMENT ON TABLE audit_event IS
    'Append-only local audit intent; encrypted change data is delivered to the shared audit store.';
COMMENT ON TABLE email_event IS
    'Append-only local notification intent; message delivery is handled asynchronously.';
COMMENT ON COLUMN email_recipient.address_fingerprint IS
    'Lowercase keyed 256-bit fingerprint for per-event recipient deduplication; not a deliverable address.';
