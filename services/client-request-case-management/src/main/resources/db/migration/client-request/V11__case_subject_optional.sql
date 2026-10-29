-- Contract, step 1 of 2: cases are assigned by assigned_user_id alone, and this release neither reads nor writes
-- assigned_agent_id, the agent's Cognito subject. It may now be empty. The previous release still writes it and
-- finds a case by its user id first, so it reads these rows correctly. A later release drops the column once this
-- one is no longer a rollback target.
ALTER TABLE request_case ALTER COLUMN assigned_agent_id DROP NOT NULL;
