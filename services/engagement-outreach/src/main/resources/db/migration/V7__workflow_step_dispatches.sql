-- Preserve all legacy reservations and allow one durable reservation per visual email step.
ALTER TABLE outreach_workflow_dispatch ADD COLUMN step_id VARCHAR(40) NOT NULL DEFAULT 'legacy-email';
ALTER TABLE outreach_workflow_dispatch DROP CONSTRAINT outreach_workflow_dispatch_pkey;
ALTER TABLE outreach_workflow_dispatch ADD PRIMARY KEY (run_id, step_id);
