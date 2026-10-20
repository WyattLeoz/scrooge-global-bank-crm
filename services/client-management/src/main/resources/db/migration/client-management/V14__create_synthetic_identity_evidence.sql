CREATE TABLE synthetic_identity_evidence (
    attempt_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    evidence_id UUID NOT NULL UNIQUE,
    legal_entity_id VARCHAR(64) NOT NULL,
    client_id UUID NOT NULL,
    profile_version BIGINT NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    reason_code VARCHAR(40) NOT NULL,
    actor_id VARCHAR(100) NOT NULL,
    checked_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_synthetic_identity_client FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id),
    CONSTRAINT ck_synthetic_identity_outcome CHECK (outcome IN ('MATCHED', 'MISMATCHED')),
    CONSTRAINT ck_synthetic_identity_version CHECK (profile_version >= 0)
);

CREATE INDEX ix_synthetic_identity_latest
    ON synthetic_identity_evidence (legal_entity_id, client_id, attempt_id DESC);
