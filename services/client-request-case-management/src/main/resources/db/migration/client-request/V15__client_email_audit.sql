-- An agent can email one of their clients from outside any case (a reminder's birthday or check-in
-- email). Its audit event has no case, so the case reference becomes optional. Existing rows and the
-- previous release, which always writes a case, are unaffected.
ALTER TABLE audit_outbox ALTER COLUMN case_id DROP NOT NULL;
