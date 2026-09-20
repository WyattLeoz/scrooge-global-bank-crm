-- Complete the service-owned User Management schema without changing V1.
-- Nullable session bindings support a rolling deployment; a later migration may
-- tighten them only after production rows have been backfilled from Cognito.

ALTER TABLE crm_user
    ADD COLUMN onboarding_completed_at TIMESTAMPTZ,
    ADD COLUMN credential_transition_id UUID,
    ADD COLUMN credential_transition_type VARCHAR(40),
    ADD COLUMN credential_transition_started_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_crm_user_credential_transition_consistent CHECK (
        (credential_transition_id IS NULL AND credential_transition_type IS NULL AND credential_transition_started_at IS NULL)
        OR (credential_transition_id IS NOT NULL AND credential_transition_type IS NOT NULL AND credential_transition_started_at IS NOT NULL)
    );

ALTER TABLE crm_session
    ADD COLUMN origin_jti VARCHAR(255),
    ADD COLUMN cognito_sub VARCHAR(255);

CREATE UNIQUE INDEX uq_crm_session_origin_jti ON crm_session (origin_jti) WHERE origin_jti IS NOT NULL;
CREATE INDEX ix_crm_session_authorization_lookup ON crm_session (cognito_sub, origin_jti) WHERE status = 'ACTIVE';

CREATE TABLE audit_outbox (
    id UUID NOT NULL,
    event_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    actor_user_id UUID,
    target_user_id UUID,
    action VARCHAR(80) NOT NULL,
    outcome VARCHAR(40) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    delivered_at TIMESTAMPTZ,
    CONSTRAINT pk_audit_outbox PRIMARY KEY (id),
    CONSTRAINT uq_audit_outbox_event_id UNIQUE (event_id),
    CONSTRAINT uq_audit_outbox_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_audit_outbox_actor FOREIGN KEY (actor_user_id) REFERENCES crm_user (id),
    CONSTRAINT fk_audit_outbox_target FOREIGN KEY (target_user_id) REFERENCES crm_user (id),
    CONSTRAINT ck_audit_outbox_status CHECK (status IN ('PENDING', 'CLAIMED', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_audit_outbox_attempt_count CHECK (attempt_count >= 0)
);
CREATE INDEX ix_audit_outbox_dispatch ON audit_outbox (status, next_attempt_at) WHERE status IN ('PENDING', 'FAILED');

CREATE TABLE identity_command_outbox (
    id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    user_id UUID NOT NULL,
    command_type VARCHAR(50) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT pk_identity_command_outbox PRIMARY KEY (id),
    CONSTRAINT uq_identity_command_outbox_idempotency UNIQUE (idempotency_key),
    CONSTRAINT fk_identity_command_outbox_user FOREIGN KEY (user_id) REFERENCES crm_user (id),
    CONSTRAINT ck_identity_command_outbox_status CHECK (status IN ('PENDING', 'CLAIMED', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_identity_command_outbox_attempt_count CHECK (attempt_count >= 0)
);
CREATE INDEX ix_identity_command_outbox_dispatch ON identity_command_outbox (status, next_attempt_at) WHERE status IN ('PENDING', 'FAILED');

CREATE TABLE email_change_request (
    id UUID NOT NULL,
    user_id UUID NOT NULL,
    initiated_by_user_id UUID NOT NULL,
    proposed_email VARCHAR(255) NOT NULL,
    proposed_email_normalized VARCHAR(255) NOT NULL,
    verification_code_hash VARCHAR(255) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_email_change_request PRIMARY KEY (id),
    CONSTRAINT fk_email_change_request_user FOREIGN KEY (user_id) REFERENCES crm_user (id),
    CONSTRAINT fk_email_change_request_actor FOREIGN KEY (initiated_by_user_id) REFERENCES crm_user (id),
    CONSTRAINT ck_email_change_request_status CHECK (status IN ('PENDING', 'APPLYING', 'COMPLETED', 'FAILED', 'EXPIRED'))
);
CREATE UNIQUE INDEX uq_email_change_request_pending_user ON email_change_request (user_id) WHERE status IN ('PENDING', 'APPLYING');
CREATE UNIQUE INDEX uq_email_change_request_pending_email ON email_change_request (proposed_email_normalized) WHERE status IN ('PENDING', 'APPLYING');

CREATE TABLE promotion_transition (
    id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    target_user_id UUID NOT NULL,
    initiated_by_user_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT pk_promotion_transition PRIMARY KEY (id),
    CONSTRAINT uq_promotion_transition_idempotency UNIQUE (idempotency_key),
    CONSTRAINT fk_promotion_transition_target FOREIGN KEY (target_user_id) REFERENCES crm_user (id),
    CONSTRAINT fk_promotion_transition_actor FOREIGN KEY (initiated_by_user_id) REFERENCES crm_user (id),
    CONSTRAINT ck_promotion_transition_status CHECK (status IN ('PENDING', 'BLOCKED', 'READY', 'COMPLETED', 'CANCELLED'))
);
CREATE INDEX ix_promotion_transition_status ON promotion_transition (status, updated_at);
