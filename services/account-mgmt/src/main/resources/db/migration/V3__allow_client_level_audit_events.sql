-- Client account-list reads affect a client collection rather than one account.
-- A nullable account ID allows those reads to be audited without inventing an account identifier.
ALTER TABLE audit_outbox ALTER COLUMN account_id DROP NOT NULL;
