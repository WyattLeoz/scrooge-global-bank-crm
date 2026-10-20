ALTER TABLE promotion_transition DROP CONSTRAINT ck_promotion_transition_status;
ALTER TABLE promotion_transition ADD CONSTRAINT ck_promotion_transition_status
    CHECK (status IN ('PENDING', 'BLOCKED', 'READY', 'COMPLETING', 'CANCELLING', 'COMPLETED', 'CANCELLED'));
CREATE INDEX ix_promotion_transition_target_created ON promotion_transition (target_user_id, created_at DESC);
