ALTER TABLE audit_outbox RENAME COLUMN actor_subject TO actor_id;

ALTER TABLE audit_outbox
  ADD COLUMN delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  ADD COLUMN next_attempt_at TIMESTAMPTZ,
  ADD COLUMN last_error_category VARCHAR(40),
  ADD COLUMN failed_at TIMESTAMPTZ,
  ADD COLUMN redrive_count INTEGER NOT NULL DEFAULT 0;

UPDATE audit_outbox
SET delivery_status = CASE WHEN delivered_at IS NULL THEN 'PENDING' ELSE 'DELIVERED' END,
    next_attempt_at = occurred_at;

ALTER TABLE audit_outbox ALTER COLUMN next_attempt_at SET NOT NULL;

ALTER TABLE audit_outbox
  ADD CONSTRAINT ck_audit_outbox_delivery_status
    CHECK (delivery_status IN ('PENDING', 'DELIVERED', 'FAILED')),
  ADD CONSTRAINT ck_audit_outbox_attempts CHECK (attempts >= 0),
  ADD CONSTRAINT ck_audit_outbox_redrive_count CHECK (redrive_count >= 0),
  ADD CONSTRAINT ck_audit_outbox_delivery_state CHECK (
    (delivery_status = 'PENDING' AND delivered_at IS NULL AND failed_at IS NULL)
    OR (delivery_status = 'DELIVERED' AND delivered_at IS NOT NULL AND failed_at IS NULL)
    OR (delivery_status = 'FAILED' AND delivered_at IS NULL AND failed_at IS NOT NULL)
  );

DROP INDEX ix_audit_outbox_pending;
CREATE INDEX ix_audit_outbox_pending
  ON audit_outbox(next_attempt_at, occurred_at)
  WHERE delivery_status = 'PENDING';
