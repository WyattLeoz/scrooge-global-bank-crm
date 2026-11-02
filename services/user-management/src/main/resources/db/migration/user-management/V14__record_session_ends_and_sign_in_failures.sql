-- Session ends and failed sign-ins become audit records. Additive only: the previous release
-- maps none of these columns, so it reads and writes crm_session and audit_outbox unchanged, and
-- a row it inserts simply has NULL in each.

-- When the browser last reported that the page holding this session went away. Cleared by the
-- next request on the session, so a reload is not a close.
ALTER TABLE crm_session ADD COLUMN page_hidden_at TIMESTAMPTZ;

-- When SESSION_ENDED was recorded for this session. Set once, in the recorder's transaction.
ALTER TABLE crm_session ADD COLUMN end_recorded_at TIMESTAMPTZ;

-- LOGIN_FAILED and SESSION_ENDED say why in a reason code, as the other services' events do.
ALTER TABLE audit_outbox ADD COLUMN reason_code VARCHAR(80);

-- Sessions already over need no end record now: without this, the first sweep would date
-- thousands of old ends at once. 30 minutes and 8 hours are the confirmed session deadlines
-- (crm.session in application.yml), and both are inclusive, as SessionPolicy.evaluate has them.
UPDATE crm_session
SET end_recorded_at = now()
WHERE end_recorded_at IS NULL
  AND (status <> 'ACTIVE'
       OR last_activity_at <= now() - INTERVAL '30 minutes'
       OR authenticated_at <= now() - INTERVAL '8 hours');
