CREATE TABLE client_lifecycle_reservation (
    reservation_id UUID NOT NULL,
    client_id UUID NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    requesting_actor_id VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    status VARCHAR(16) NOT NULL,
    lease_duration_seconds INTEGER NOT NULL,
    release_reason VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    record_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_client_lifecycle_reservation PRIMARY KEY (reservation_id),
    CONSTRAINT uq_reservation_entity_idempotency UNIQUE (legal_entity_id, idempotency_key),
    CONSTRAINT ck_reservation_status CHECK (status IN ('ACQUIRED', 'COMMITTED', 'RELEASED', 'EXPIRED')),
    CONSTRAINT ck_reservation_lease_duration CHECK (lease_duration_seconds BETWEEN 5 AND 60),
    CONSTRAINT ck_reservation_identity_not_blank CHECK (
        btrim(legal_entity_id) <> '' AND btrim(requesting_actor_id) <> '' AND btrim(idempotency_key) <> ''
    )
);

CREATE INDEX idx_reservation_client_status_expires
    ON client_lifecycle_reservation (client_id, status, expires_at);

CREATE INDEX idx_reservation_entity_client
    ON client_lifecycle_reservation (legal_entity_id, client_id);
