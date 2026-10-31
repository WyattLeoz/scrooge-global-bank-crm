-- Agents' notes about a client, and the short facts they pin to keep in view. Notes belong to the
-- client, not to the Agent who wrote them, so they move with the client on reassignment.
CREATE TABLE client_note (
    note_id UUID PRIMARY KEY,
    legal_entity_id VARCHAR(64) NOT NULL,
    client_id UUID NOT NULL,
    author_id VARCHAR(100) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    kind VARCHAR(16),
    pinned BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    record_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_client_note_client FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id),
    CONSTRAINT ck_client_note_body CHECK (btrim(body) <> ''),
    CONSTRAINT ck_client_note_pinned_length CHECK (NOT pinned OR char_length(body) <= 160),
    CONSTRAINT ck_client_note_kind CHECK (kind IS NULL OR kind IN ('PERSONAL', 'FAMILY', 'PREFERENCE', 'FOLLOW_UP')),
    CONSTRAINT ck_client_note_author CHECK (btrim(author_id) <> ''),
    CONSTRAINT ck_client_note_timestamps CHECK (updated_at >= created_at)
);

CREATE INDEX ix_client_note_client
    ON client_note (legal_entity_id, client_id, created_at DESC)
    WHERE deleted_at IS NULL;

-- Note changes are audited like profile changes. Widening the allowed actions keeps the previous
-- release's writes valid.
ALTER TABLE audit_event DROP CONSTRAINT ck_audit_event_action;
ALTER TABLE audit_event ADD CONSTRAINT ck_audit_event_action CHECK (
    action IN ('CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY', 'NOTE_ADDED', 'NOTE_UPDATED', 'NOTE_DELETED')
);
