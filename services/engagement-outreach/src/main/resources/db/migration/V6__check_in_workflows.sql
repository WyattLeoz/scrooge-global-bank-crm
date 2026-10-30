-- Workflow execution extends the existing campaign aggregate; no automatic activation or seeding.
CREATE TABLE outreach_workflow (
    workflow_id UUID PRIMARY KEY,
    campaign_id UUID NOT NULL REFERENCES campaign,
    owner_id VARCHAR(100) NOT NULL,
    draft JSONB NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    published_version UUID,
    paused BOOLEAN NOT NULL DEFAULT TRUE,
    stopped BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE(campaign_id, owner_id)
);
CREATE TABLE outreach_workflow_version (
    version_id UUID PRIMARY KEY,
    workflow_id UUID NOT NULL REFERENCES outreach_workflow,
    definition JSONB NOT NULL,
    published_at TIMESTAMPTZ NOT NULL
);
ALTER TABLE outreach_workflow ADD FOREIGN KEY (published_version) REFERENCES outreach_workflow_version;
CREATE FUNCTION immutable_outreach_workflow_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Published workflow versions are immutable'; END $$;
CREATE TRIGGER immutable_outreach_workflow_version BEFORE UPDATE OR DELETE ON outreach_workflow_version
    FOR EACH ROW EXECUTE FUNCTION immutable_outreach_workflow_version();
CREATE TABLE outreach_workflow_run (
    run_id UUID PRIMARY KEY,
    workflow_id UUID NOT NULL REFERENCES outreach_workflow,
    version_id UUID NOT NULL REFERENCES outreach_workflow_version,
    campaign_id UUID NOT NULL REFERENCES campaign,
    client_id UUID NOT NULL REFERENCES client_profile_snapshot,
    occasion VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    UNIQUE(client_id, campaign_id, occasion)
);
CREATE INDEX ix_workflow_runs ON outreach_workflow_run(workflow_id);
-- Captured/accepted/unknown dispatches count for limits but are not successful contact attempts.
CREATE TABLE outreach_workflow_dispatch (
    run_id UUID PRIMARY KEY REFERENCES outreach_workflow_run,
    client_id UUID NOT NULL REFERENCES client_profile_snapshot,
    campaign_id UUID NOT NULL REFERENCES campaign,
    reserved_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_workflow_dispatch_client ON outreach_workflow_dispatch(client_id, reserved_at);
