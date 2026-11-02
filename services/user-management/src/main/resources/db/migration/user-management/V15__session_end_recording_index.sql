-- The recorder's sweep reads only live sessions whose end is not yet recorded. Partial, so it stays
-- as small as the set of sessions currently open. Additive: the previous release ignores it.
-- CONCURRENTLY doesn't block sign-ins while it is built; Flyway runs a migration of only such
-- statements outside a transaction, which is why this file holds nothing else. If the build
-- fails, the invalid index must be dropped by hand before the next run, because IF NOT EXISTS
-- would skip it.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_crm_session_end_unrecorded
    ON crm_session (last_activity_at)
    WHERE status = 'ACTIVE' AND end_recorded_at IS NULL;
