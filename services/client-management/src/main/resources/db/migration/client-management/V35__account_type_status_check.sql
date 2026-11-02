-- Account type and status are fixed lists, matching AccountType and AccountStatus in the application:
--   account_type   Savings, Checking or Business
--   account_status Active, Inactive or Pending
--
-- NOT VALID, so existing rows are not scanned and the migration takes only a brief lock. New inserts and
-- updates are checked from now on. Every writer already keeps to these values: the previous release's
-- frontend offers only them, and the demo seed writes Savings/Checking with Active/Pending.
--
-- A row written outside the lists before this (none is expected) stays readable, but any UPDATE of it,
-- soft deletion included, fails until its value is corrected. A later release checks dev data with
--   SELECT account_type, account_status, count(*) FROM bank_account GROUP BY 1, 2;
-- and then runs VALIDATE CONSTRAINT on both.

ALTER TABLE bank_account
    ADD CONSTRAINT ck_bank_account_type CHECK (account_type IN ('Savings', 'Checking', 'Business')) NOT VALID,
    ADD CONSTRAINT ck_bank_account_status CHECK (account_status IN ('Active', 'Inactive', 'Pending')) NOT VALID;
