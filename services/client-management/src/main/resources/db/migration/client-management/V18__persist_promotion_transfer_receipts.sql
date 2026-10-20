CREATE TABLE promotion_transfer_receipt (
    legal_entity_id VARCHAR(64) NOT NULL,
    operation_id UUID NOT NULL,
    transition_id UUID NOT NULL,
    source_agent_id VARCHAR(100) NOT NULL,
    target_agent_id VARCHAR(100) NOT NULL,
    transferred_count INTEGER NOT NULL,
    refusal VARCHAR(32),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (legal_entity_id, operation_id),
    FOREIGN KEY (legal_entity_id, source_agent_id, transition_id)
        REFERENCES agent_promotion_transition (legal_entity_id, agent_user_id, id),
    CHECK (source_agent_id <> target_agent_id),
    CHECK ((transferred_count > 0 AND refusal IS NULL)
        OR (transferred_count = 0 AND refusal IS NOT NULL AND refusal IN ('INELIGIBLE_TARGET', 'CONFLICT')))
);
CREATE UNIQUE INDEX uq_promotion_successful_transfer ON promotion_transfer_receipt (legal_entity_id, transition_id)
    WHERE refusal IS NULL;
