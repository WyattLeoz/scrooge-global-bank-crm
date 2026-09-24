CREATE TABLE client (
    record_id UUID NOT NULL,
    client_id UUID NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    owning_agent_id VARCHAR(100) NOT NULL,
    first_name VARCHAR(50) NOT NULL,
    last_name VARCHAR(50) NOT NULL,
    date_of_birth DATE NOT NULL,
    gender VARCHAR(20) NOT NULL,
    email_normalized VARCHAR(254) NOT NULL,
    phone_canonical VARCHAR(16) NOT NULL,
    address VARCHAR(100) NOT NULL,
    city VARCHAR(50) NOT NULL,
    state VARCHAR(50) NOT NULL,
    country VARCHAR(50) NOT NULL,
    postal_code VARCHAR(10) NOT NULL,
    lifecycle VARCHAR(16) NOT NULL,
    verification_status VARCHAR(16) NOT NULL,
    verified_by VARCHAR(100),
    verified_at TIMESTAMPTZ,
    verified_profile_version BIGINT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    record_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_client PRIMARY KEY (record_id),
    CONSTRAINT uq_client_entity_client_id UNIQUE (legal_entity_id, client_id),
    CONSTRAINT uq_client_entity_email UNIQUE (legal_entity_id, email_normalized),
    CONSTRAINT uq_client_entity_phone UNIQUE (legal_entity_id, phone_canonical),
    CONSTRAINT ck_client_gender CHECK (gender IN ('MALE', 'FEMALE', 'NON_BINARY', 'PREFER_NOT_TO_SAY')),
    CONSTRAINT ck_client_lifecycle CHECK (lifecycle IN ('INACTIVE', 'ACTIVE', 'DELETED')),
    CONSTRAINT ck_client_verification CHECK (verification_status IN ('UNVERIFIED', 'APPROVED')),
    CONSTRAINT ck_client_identity_not_blank CHECK (
        btrim(legal_entity_id) <> '' AND btrim(owning_agent_id) <> ''
    ),
    CONSTRAINT ck_client_field_lengths CHECK (
        char_length(first_name) BETWEEN 2 AND 50
        AND char_length(last_name) BETWEEN 2 AND 50
        AND char_length(address) BETWEEN 5 AND 100
        AND char_length(city) BETWEEN 2 AND 50
        AND char_length(state) BETWEEN 2 AND 50
        AND char_length(country) BETWEEN 2 AND 50
        AND char_length(postal_code) BETWEEN 4 AND 10
    ),
    CONSTRAINT ck_client_email_normalized CHECK (
        email_normalized = lower(email_normalized)
        AND email_normalized LIKE '%_@_%._%'
    ),
    CONSTRAINT ck_client_verification_metadata CHECK (
        (verification_status = 'UNVERIFIED' AND verified_by IS NULL AND verified_at IS NULL AND verified_profile_version IS NULL)
        OR
        (verification_status = 'APPROVED' AND verified_by IS NOT NULL AND verified_at IS NOT NULL AND verified_profile_version IS NOT NULL)
    ),
    CONSTRAINT ck_client_deletion_time CHECK (
        (lifecycle = 'DELETED' AND deleted_at IS NOT NULL)
        OR
        (lifecycle <> 'DELETED' AND deleted_at IS NULL)
    ),
    CONSTRAINT ck_client_lifecycle_verification CHECK (
        lifecycle = 'DELETED'
        OR (lifecycle = 'INACTIVE' AND verification_status = 'UNVERIFIED')
        OR (lifecycle = 'ACTIVE' AND verification_status = 'APPROVED')
    ),
    CONSTRAINT ck_client_phone_canonical CHECK (phone_canonical ~ '^[+][0-9]{10,15}$'),
    CONSTRAINT ck_client_region_sg CHECK (
        country = 'Singapore' AND state = 'Singapore' AND postal_code ~ '^[0-9]{6}$'
    ),
    CONSTRAINT ck_client_timestamps CHECK (updated_at >= created_at)
);

CREATE INDEX ix_client_owner_lifecycle
    ON client (legal_entity_id, owning_agent_id, lifecycle, created_at DESC);

CREATE INDEX ix_client_owner_verification
    ON client (legal_entity_id, owning_agent_id, verification_status)
    WHERE lifecycle <> 'DELETED';

COMMENT ON COLUMN client.deleted_at IS
    'Null until soft deletion; retained records are not automatically purged.';
