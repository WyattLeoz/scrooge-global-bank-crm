-- Contract, step 2 of 2: drop the agent's Cognito subject from cases; the User Management user id is required.
-- The previous release (V11) neither reads nor writes assigned_agent_id and always writes assigned_user_id.
--
-- Deployed databases have no case without a user id (the seed task linked them all; dev had 0 left). A local
-- database may, from the X-Agent-Id header sign-in before V11: give those the id that sign-in now gets,
-- UUID.nameUUIDFromBytes("local-agent:" + header), a version 3 UUID, so the same header still reaches them.
UPDATE request_case
SET assigned_user_id = overlay(overlay(md5('local-agent:' || assigned_agent_id) PLACING '3' FROM 13 FOR 1)
        PLACING substr('89ab', (('x' || substr(md5('local-agent:' || assigned_agent_id), 17, 1))::bit(4)::int & 3) + 1, 1)
        FROM 17 FOR 1)::uuid
WHERE assigned_user_id IS NULL AND assigned_agent_id IS NOT NULL;

ALTER TABLE request_case ALTER COLUMN assigned_user_id SET NOT NULL;

-- Dropping the column drops its two indexes; the Gmail thread lookup gets the user id version of the second.
ALTER TABLE request_case DROP COLUMN assigned_agent_id;
CREATE INDEX ix_request_case_user_thread
    ON request_case (assigned_user_id, source_thread_id) WHERE source_thread_id IS NOT NULL;
