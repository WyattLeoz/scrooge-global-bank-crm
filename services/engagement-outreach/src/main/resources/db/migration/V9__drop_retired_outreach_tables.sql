-- Contract step after V8. The previous release reads and writes only contact_attempt,
-- scheduled_callback, client_closure, the outbox and the idempotency tables, and always sets
-- legal_entity_id. Nothing reads the copy of Client Management's clients, campaigns, engagement
-- states, check-in workflows, sync runs, seed receipts or job runs any more, so they go.

-- Rows the release before V8 wrote during that rollout have no legal entity yet. It only wrote
-- for clients in its copy, which still has their entity.
UPDATE contact_attempt a SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = a.client_id AND a.legal_entity_id IS NULL;

UPDATE scheduled_callback cb SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = cb.client_id AND cb.legal_entity_id IS NULL;

UPDATE client_closure cl SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = cl.client_id AND cl.legal_entity_id IS NULL;

ALTER TABLE contact_attempt    ALTER COLUMN legal_entity_id SET NOT NULL;
ALTER TABLE scheduled_callback ALTER COLUMN legal_entity_id SET NOT NULL;
ALTER TABLE client_closure     ALTER COLUMN legal_entity_id SET NOT NULL;

-- The retired development seed's history ("[DEV] Synthetic outreach history") and the callbacks
-- it booked. Only shared dev ran that seed; elsewhere this matches nothing.
DELETE FROM scheduled_callback
WHERE source_attempt_id IN (SELECT attempt_id FROM contact_attempt WHERE source = 'DEMO_SEED')
   OR resolved_by_attempt_id IN (SELECT attempt_id FROM contact_attempt WHERE source = 'DEMO_SEED');
DELETE FROM attempt_log_response
WHERE attempt_id IN (SELECT attempt_id FROM contact_attempt WHERE source = 'DEMO_SEED');
DELETE FROM contact_attempt WHERE source = 'DEMO_SEED';

-- Campaign and priority columns that only campaigns filled. Their checks go with them.
ALTER TABLE contact_attempt
    DROP COLUMN campaign_id,
    DROP COLUMN priority_score_at_contact,
    DROP COLUMN priority_tier_at_contact;
ALTER TABLE scheduled_callback DROP COLUMN campaign_id;

-- No CASCADE: a table outside this list that still depended on one of these would stop the drop.
DROP TABLE
    outreach_workflow_dispatch, outreach_workflow_run, outreach_workflow_version, outreach_workflow,
    campaign_membership, campaign,
    engagement_transition, engagement_state, channel_suppression,
    snapshot_sync_anomaly, snapshot_sync_client, snapshot_sync_page, snapshot_publication, snapshot_sync_run,
    client_profile_snapshot,
    development_seed_receipt, scheduled_job_run;
