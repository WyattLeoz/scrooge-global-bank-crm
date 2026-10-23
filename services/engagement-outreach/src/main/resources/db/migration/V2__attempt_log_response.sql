-- The response returned when an attempt was logged, so a retry with the same Idempotency-Key
-- gets exactly the same body back (spec §9 step 3). One row per attempt logged through the API;
-- seeded attempts have none. Never updated.
CREATE TABLE attempt_log_response (
    attempt_id  UUID PRIMARY KEY REFERENCES contact_attempt,
    response    JSONB       NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL
);
