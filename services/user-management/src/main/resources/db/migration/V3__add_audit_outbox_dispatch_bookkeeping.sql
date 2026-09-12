-- Claim, failure and redrive bookkeeping for the audit delivery journal (UM-006).
--
-- ALTER only, no new table. The confirmed design fixes this service at exactly
-- seven service-owned tables and SchemaMigrationIT asserts that count, so the
-- dispatcher's state lives in columns on audit_outbox. V2 already created the
-- table with status, attempt_count, next_attempt_at and delivered_at; what was
-- missing is any record of WHO claimed a row and WHEN, without which a crashed
-- dispatcher's rows stay CLAIMED forever and are never retried.
--
-- Backward-compatible for one release: every added column is nullable or
-- defaulted, and each check below is already satisfied by the rows the previous
-- release was able to write.

ALTER TABLE audit_outbox
    ADD COLUMN claimed_at     TIMESTAMPTZ,
    ADD COLUMN claimed_by     VARCHAR(64),
    ADD COLUMN last_error     VARCHAR(500),
    ADD COLUMN failed_at      TIMESTAMPTZ,
    ADD COLUMN redrive_count  INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN content_digest VARCHAR(64);

-- The digest is stored rather than recomputed on read because `payload` is jsonb,
-- and jsonb is not byte-preserving: PostgreSQL reorders object keys and re-renders
-- separators, so a digest recomputed after a round trip would not match the one the
-- final store recorded. Storing it makes the fingerprint a property of the event as
-- recorded instead of a function of however the database normalised it.
--
-- Nullable rather than NOT NULL because a column cannot be added NOT NULL without a
-- default, and no honest default exists for a fingerprint. Nothing has written this
-- table yet, so no backfill is required; the entity always populates it.
COMMENT ON COLUMN audit_outbox.content_digest IS
    'Hex SHA-256 over the event content excluding the event ID. Lets the final audit store tell an identical retry from a conflicting replacement.';

COMMENT ON COLUMN audit_outbox.claimed_by IS
    'Dispatcher instance and batch token. An operational identifier only: never a user, session, token or correlation value.';
COMMENT ON COLUMN audit_outbox.last_error IS
    'Sanitised delivery failure code. Never a payload, credential, verification code or provider response body.';
COMMENT ON COLUMN audit_outbox.failed_at IS
    'When the attempt budget was exhausted or a conflicting final record was found. Cleared by an authenticated redrive.';
COMMENT ON COLUMN audit_outbox.redrive_count IS
    'How many authenticated redrives this event has had. The event ID never changes across a redrive.';

-- A CLAIMED row must say who claimed it and when, so that a crashed dispatcher's
-- rows are recognisably stale and get reclaimed rather than stranded. The paired
-- nullability keeps the two columns from drifting apart.
ALTER TABLE audit_outbox
    ADD CONSTRAINT ck_audit_outbox_claim_consistent CHECK (
        (claimed_at IS NULL) = (claimed_by IS NULL)
        AND (status <> 'CLAIMED' OR claimed_at IS NOT NULL));

-- delivered_at and failed_at are the terminal markers, one per terminal status.
-- A redrive clears failed_at as the row returns to PENDING, so these stay exact
-- rather than accumulating history.
ALTER TABLE audit_outbox
    ADD CONSTRAINT ck_audit_outbox_delivered_consistent CHECK (
        (status = 'DELIVERED') = (delivered_at IS NOT NULL)),
    ADD CONSTRAINT ck_audit_outbox_failed_consistent CHECK (
        (status = 'FAILED') = (failed_at IS NOT NULL)),
    ADD CONSTRAINT ck_audit_outbox_redrive_count CHECK (redrive_count >= 0);

-- Outcome is a closed three-value vocabulary, so the database holds it.
--
-- `action` deliberately gets NO check constraint. It is an open, growing
-- vocabulary: the workflows from UM-008 to UM-021 each add event types, and a
-- constraint would force one migration per new event for no safety that the Java
-- enum and VARCHAR(80) do not already provide. Outcome will not grow; action will.
ALTER TABLE audit_outbox
    ADD CONSTRAINT ck_audit_outbox_outcome CHECK (outcome IN ('SUCCEEDED', 'DENIED', 'FAILED'));

-- Stale-claim recovery needs its own index: ix_audit_outbox_dispatch from V2 is
-- partial on status IN ('PENDING','FAILED') and therefore cannot serve a scan for
-- CLAIMED rows left behind by a dead dispatcher.
CREATE INDEX ix_audit_outbox_stale_claim ON audit_outbox (claimed_at) WHERE status = 'CLAIMED';
