-- Retain the complete encrypted wire request across timeout, process restart, redrive and key rotation.
-- Text preserves the original representation; plaintext payloads are never stored here.
CREATE TABLE shared_audit_envelope (
    event_id UUID PRIMARY KEY REFERENCES domain_event(event_id),
    request_body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
