-- Historical creation/cancellation times were not recorded before this migration.
-- Existing rows use migration time; these values must not be treated as original event times.
ALTER TABLE agent_assignment_guard
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD CONSTRAINT ck_assignment_guard_timestamps CHECK (updated_at >= created_at);

ALTER TABLE agent_promotion_transition
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD CONSTRAINT uq_promotion_transition_agent UNIQUE (legal_entity_id, agent_user_id, id);

UPDATE agent_promotion_transition SET cancelled_at = created_at WHERE cancelled;

ALTER TABLE agent_promotion_transition
    ADD CONSTRAINT ck_promotion_transition_timestamps CHECK (updated_at >= created_at),
    ADD CONSTRAINT ck_promotion_cancellation_time CHECK (
        (NOT cancelled AND cancelled_at IS NULL)
        OR (cancelled AND cancelled_at IS NOT NULL AND cancelled_at >= created_at AND cancelled_at <= updated_at)
    );

-- The guard is inserted with a null pointer, then the transition, then the pointer.
-- Default MATCH SIMPLE permits the null pointer while enforcing agent/entity binding.
ALTER TABLE agent_assignment_guard
    ADD CONSTRAINT fk_assignment_guard_active_transition
    FOREIGN KEY (legal_entity_id, agent_user_id, active_transition_id)
    REFERENCES agent_promotion_transition (legal_entity_id, agent_user_id, id);

COMMENT ON COLUMN agent_assignment_guard.active_transition_id IS
    'Durable assignment block; retained after promotion to Admin, cleared only by cancellation.';
COMMENT ON COLUMN agent_promotion_transition.cancelled_at IS
    'First cancellation time; pre-V17 cancellations use migration time. Retain to reject delayed retries.';
