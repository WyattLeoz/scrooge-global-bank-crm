-- An agent's cases are now found by their User Management id (V9), as the subject index V1 made did for the subject.
-- Additive: the previous release still filters by assigned_agent_id and keeps its index.
CREATE INDEX ix_request_case_user_status ON request_case (assigned_user_id, status);
