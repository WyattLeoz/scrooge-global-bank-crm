ALTER TABLE client ALTER COLUMN verification_status TYPE VARCHAR(32);

ALTER TABLE client DROP CONSTRAINT ck_client_verification;
ALTER TABLE client ADD CONSTRAINT ck_client_verification CHECK (
    verification_status IN ('UNVERIFIED', 'PENDING_SUBMISSION', 'PROCESSING', 'MANUAL_REVIEW_REQUIRED', 'APPROVED')
);

ALTER TABLE client DROP CONSTRAINT ck_client_verification_metadata;
ALTER TABLE client ADD CONSTRAINT ck_client_verification_metadata CHECK (
    (verification_status <> 'APPROVED' AND verified_by IS NULL AND verified_at IS NULL AND verified_profile_version IS NULL)
    OR
    (verification_status = 'APPROVED' AND verified_by IS NOT NULL AND verified_at IS NOT NULL AND verified_profile_version IS NOT NULL)
);

ALTER TABLE client DROP CONSTRAINT ck_client_lifecycle_verification;
ALTER TABLE client ADD CONSTRAINT ck_client_lifecycle_verification CHECK (
    lifecycle = 'DELETED'
    OR (lifecycle = 'INACTIVE' AND verification_status <> 'APPROVED')
    OR (lifecycle = 'ACTIVE' AND verification_status = 'APPROVED')
);

ALTER TABLE client ADD CONSTRAINT uq_client_client_id UNIQUE (client_id);

CREATE TABLE client_verification_token (
    id UUID PRIMARY KEY,
    client_id UUID NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_token_client FOREIGN KEY (client_id) REFERENCES client(client_id) ON DELETE CASCADE
);
CREATE INDEX idx_client_verification_token_hash ON client_verification_token(token_hash);
CREATE INDEX idx_client_verification_token_client_id ON client_verification_token(client_id);

CREATE TABLE client_document (
    id UUID PRIMARY KEY,
    client_id UUID NOT NULL,
    document_type VARCHAR(32) NOT NULL,
    filename VARCHAR(255) NOT NULL,
    mime_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    stored_s3_key VARCHAR(500) NOT NULL,
    status VARCHAR(32) NOT NULL,
    extraction_json JSONB,
    check_results_json JSONB,
    uploaded_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_document_client FOREIGN KEY (client_id) REFERENCES client(client_id) ON DELETE CASCADE
);
CREATE INDEX idx_client_document_client_id ON client_document(client_id);
