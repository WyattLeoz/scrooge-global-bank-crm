-- A client retry must return the original email-change request rather than
-- reissuing its verification code. The derived audit key is non-sensitive and
-- bounded, unlike the caller-supplied header from which it is derived.
ALTER TABLE email_change_request
    ADD COLUMN initiation_idempotency_key VARCHAR(128);

CREATE UNIQUE INDEX uq_email_change_request_user_initiation_idempotency_key
    ON email_change_request (user_id, initiation_idempotency_key)
    WHERE initiation_idempotency_key IS NOT NULL;
