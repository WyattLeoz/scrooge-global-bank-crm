CREATE TABLE agent_assignment_guard (
    legal_entity_id VARCHAR(64) NOT NULL,
    agent_user_id VARCHAR(100) NOT NULL,
    active_transition_id UUID,
    PRIMARY KEY (legal_entity_id, agent_user_id)
);
CREATE TABLE agent_promotion_transition (
    id UUID PRIMARY KEY,
    legal_entity_id VARCHAR(64) NOT NULL,
    agent_user_id VARCHAR(100) NOT NULL,
    cancelled BOOLEAN NOT NULL DEFAULT false,
    FOREIGN KEY (legal_entity_id, agent_user_id) REFERENCES agent_assignment_guard (legal_entity_id, agent_user_id)
);
CREATE INDEX ix_client_owner_active_handover ON client (legal_entity_id, owning_agent_id) WHERE lifecycle <> 'DELETED';
