-- A token that has never reached the CRM has no session row to terminate.
-- Preserve a per-user authentication boundary across account-wide revocations.
ALTER TABLE crm_user ADD COLUMN authentication_not_before TIMESTAMPTZ;
