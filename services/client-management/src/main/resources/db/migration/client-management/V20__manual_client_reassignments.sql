CREATE TABLE client_reassignment_receipt (
    legal_entity_id VARCHAR(100) NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    actor_id UUID NOT NULL,
    request_payload TEXT NOT NULL,
    transferred_count INTEGER NOT NULL CHECK (transferred_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (legal_entity_id, request_key)
);
