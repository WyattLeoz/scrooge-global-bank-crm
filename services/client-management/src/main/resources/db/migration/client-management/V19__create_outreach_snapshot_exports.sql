-- Application-owned immutable export payloads and permanent compact idempotency receipts.
-- No foreign keys to live clients: captures survive reassignment/deletion independently.
CREATE TABLE outreach_snapshot_receipt (
    snapshot_id UUID PRIMARY KEY,
    legal_entity_id VARCHAR(64) NOT NULL,
    caller_id VARCHAR(128) NOT NULL,
    idempotency_key UUID NOT NULL,
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    captured_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    total_clients INTEGER NOT NULL CHECK (total_clients >= 0),
    UNIQUE (legal_entity_id, caller_id, idempotency_key),
    CHECK (expires_at = captured_at + interval '24 hours')
);
CREATE TABLE outreach_snapshot_client (
    snapshot_id UUID NOT NULL REFERENCES outreach_snapshot_receipt(snapshot_id),
    client_id UUID NOT NULL,
    page_cursor UUID NOT NULL UNIQUE,
    payload JSONB NOT NULL,
    PRIMARY KEY (snapshot_id, client_id)
);
CREATE INDEX ix_outreach_snapshot_expiry ON outreach_snapshot_receipt(expires_at);
COMMENT ON TABLE outreach_snapshot_receipt IS
    'Permanent compact receipt: never TTL/prune with payloads; expired keys must remain 410.';
COMMENT ON TABLE outreach_snapshot_client IS
    'Minimal immutable client facts. Only these rows expire; cleanup must retain receipts.';
