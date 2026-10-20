ALTER TABLE promotion_transition DROP CONSTRAINT ck_promotion_transition_status;
ALTER TABLE promotion_transition ADD CONSTRAINT ck_promotion_transition_status
    CHECK (status IN ('PENDING', 'BLOCKED', 'READY', 'TRANSFERRING', 'COMPLETING', 'CANCELLING', 'COMPLETED', 'CANCELLED'));
ALTER TABLE promotion_transition
    ADD COLUMN transfer_operation_id UUID UNIQUE,
    ADD COLUMN transfer_target_agent_id UUID REFERENCES crm_user (id),
    ADD COLUMN transfer_actor_id UUID REFERENCES crm_user (id),
    ADD COLUMN transfer_correlation_id VARCHAR(128),
    ADD COLUMN transferred_count INTEGER,
    ADD CONSTRAINT ck_promotion_transfer_intent CHECK (
        (transfer_operation_id IS NULL AND transfer_target_agent_id IS NULL AND transfer_actor_id IS NULL AND transfer_correlation_id IS NULL AND transferred_count IS NULL AND status <> 'TRANSFERRING')
        OR (transfer_operation_id IS NOT NULL AND transfer_target_agent_id IS NOT NULL AND transfer_actor_id IS NOT NULL AND transfer_correlation_id IS NOT NULL
            AND transfer_target_agent_id <> target_user_id
            AND ((status = 'TRANSFERRING' AND transferred_count IS NULL)
                 OR (status IN ('READY', 'COMPLETING', 'COMPLETED', 'CANCELLING', 'CANCELLED') AND transferred_count IS NOT NULL AND transferred_count > 0)))
    );
