-- Outreach stops depending on its copy of Client Management's client facts: rows carry their own
-- legal entity, and nothing references client_profile_snapshot any more. Expand only. The
-- previous release still reads and writes the snapshot, campaign and engagement tables during a
-- rollout, so no table or column is dropped here; a later release removes them.

ALTER TABLE contact_attempt    ADD COLUMN legal_entity_id VARCHAR(64);
ALTER TABLE scheduled_callback ADD COLUMN legal_entity_id VARCHAR(64);
ALTER TABLE client_closure     ADD COLUMN legal_entity_id VARCHAR(64);

-- Every existing row has a snapshot (the foreign keys below guaranteed it), so this sets them all.
-- Rows the previous release writes after this point stay NULL; the application reads NULL as its
-- configured legal entity, and the contracting release backfills them before NOT NULL.
UPDATE contact_attempt a SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = a.client_id AND a.legal_entity_id IS NULL;

UPDATE scheduled_callback cb SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = cb.client_id AND cb.legal_entity_id IS NULL;

UPDATE client_closure cl SET legal_entity_id = s.legal_entity_id
FROM client_profile_snapshot s
WHERE s.client_id = cl.client_id AND cl.legal_entity_id IS NULL;

-- Client Management decides who may act on a client, per request; a client no longer has to be
-- copied here before its history can be recorded.
ALTER TABLE engagement_state           DROP CONSTRAINT engagement_state_client_id_fkey;
ALTER TABLE engagement_transition      DROP CONSTRAINT engagement_transition_client_id_fkey;
ALTER TABLE client_closure             DROP CONSTRAINT client_closure_client_id_fkey;
ALTER TABLE channel_suppression        DROP CONSTRAINT channel_suppression_client_id_fkey;
ALTER TABLE campaign_membership        DROP CONSTRAINT campaign_membership_client_id_fkey;
ALTER TABLE contact_attempt            DROP CONSTRAINT contact_attempt_client_id_fkey;
ALTER TABLE scheduled_callback         DROP CONSTRAINT scheduled_callback_client_id_fkey;
ALTER TABLE outreach_workflow_run      DROP CONSTRAINT outreach_workflow_run_client_id_fkey;
ALTER TABLE outreach_workflow_dispatch DROP CONSTRAINT outreach_workflow_dispatch_client_id_fkey;
