-- Ordering, claim and failure bookkeeping for the identity-command outbox (UM-008).
--
-- ALTER only, no new table: the confirmed design fixes this service at exactly
-- seven service-owned tables and SchemaMigrationIT asserts that count. V2 created
-- the table with status, attempt_count, next_attempt_at and completed_at; what was
-- missing is each command's place in its user's commit order, any record of WHO
-- claimed a row and WHEN, and why a row failed or was superseded.
--
-- Backward-compatible for one release: user_sequence is NOT NULL without a default
-- only because the previous release wrote no identity commands at all - nothing
-- enqueued them before UM-008 - and every other added column is nullable or
-- defaulted, so each check below holds for every row that release could write.

-- Per-user commit order.
--
-- A command's created_at cannot order a user's commands: it is read before the
-- enqueuing transaction commits, so a transaction that started later can commit
-- first, and commands enqueued in one transaction share an instant. Instead the
-- enqueuing transaction locks the user row, increments this counter and stamps the
-- command with the result. The lock is held until commit, so no other transaction
-- can take the next place until this one has committed or rolled back: sequence
-- order is commit order, and a rolled-back allocation is undone with its command.
ALTER TABLE crm_user
    ADD COLUMN identity_command_sequence BIGINT NOT NULL DEFAULT 0;

COMMENT ON COLUMN crm_user.identity_command_sequence IS
    'Last place allocated in this user''s identity-command commit order. Advanced only under the user row lock.';

ALTER TABLE crm_user
    ADD CONSTRAINT ck_crm_user_identity_command_sequence CHECK (identity_command_sequence >= 0);

ALTER TABLE identity_command_outbox
    ADD COLUMN user_sequence BIGINT NOT NULL,
    ADD COLUMN claimed_at    TIMESTAMPTZ,
    ADD COLUMN claimed_by    VARCHAR(64),
    ADD COLUMN last_error    VARCHAR(100),
    ADD COLUMN failed_at     TIMESTAMPTZ;

COMMENT ON COLUMN identity_command_outbox.user_sequence IS
    'This command''s place in its user''s commit order, from crm_user.identity_command_sequence.';
COMMENT ON COLUMN identity_command_outbox.claimed_by IS
    'Dispatcher batch token. An operational identifier only: never a user, session or token value.';
COMMENT ON COLUMN identity_command_outbox.last_error IS
    'A fixed failure or supersession code. Never a provider message, email, token or temporary password.';
COMMENT ON COLUMN identity_command_outbox.failed_at IS
    'When a terminal provider answer ended the command. Transient failures never set it: they retry.';

-- One command per place in a user's order, so the order is total. The unique index
-- also serves the claim query's ordering predicate: a command waits while an older
-- PENDING or CLAIMED command for the same user exists.
ALTER TABLE identity_command_outbox
    ADD CONSTRAINT ck_identity_command_outbox_user_sequence CHECK (user_sequence >= 1),
    ADD CONSTRAINT uq_identity_command_outbox_user_sequence UNIQUE (user_id, user_sequence);

-- A CLAIMED row must say who claimed it and when, so a crashed dispatcher's rows
-- are recognisably stale and get retried rather than stranded.
ALTER TABLE identity_command_outbox
    ADD CONSTRAINT ck_identity_command_outbox_claim_consistent CHECK (
        (claimed_at IS NULL) = (claimed_by IS NULL)
        AND (status <> 'CLAIMED' OR claimed_at IS NOT NULL));

-- One terminal marker per terminal status. A superseded command is COMPLETED with
-- a last_error code and a completed_at, so it satisfies the first check too.
ALTER TABLE identity_command_outbox
    ADD CONSTRAINT ck_identity_command_outbox_completed_consistent CHECK (
        (status = 'COMPLETED') = (completed_at IS NOT NULL)),
    ADD CONSTRAINT ck_identity_command_outbox_failed_consistent CHECK (
        (status = 'FAILED') = (failed_at IS NOT NULL));

-- command_type deliberately has no check constraint: activating a verified email
-- change (UM-016) and removing a lost TOTP factor (UM-018) still add command types.

-- Stale-claim recovery: V2's ix_identity_command_outbox_dispatch is partial on
-- PENDING and FAILED, so it cannot serve a scan for CLAIMED rows.
CREATE INDEX ix_identity_command_outbox_stale_claim
    ON identity_command_outbox (claimed_at) WHERE status = 'CLAIMED';
