-- The lake exporter reads only the rows changed since its last run, every 15 minutes. These indexes let it find them
-- without scanning each table. Additive: the previous release ignores them.
-- CONCURRENTLY doesn't block writes while an index is built. Flyway runs a migration of only such statements outside a
-- transaction, which is why this file holds nothing else. If a build fails, the invalid index must be dropped by hand
-- before the next run, because IF NOT EXISTS would skip it.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_request_case_updated_at ON request_case (updated_at);
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_case_event_occurred_at ON case_event (occurred_at);
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_attachment_reading_read_at ON attachment_reading (read_at);
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_reply_draft_use_drafted_at ON reply_draft_use (drafted_at);
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_reply_draft_use_sent_at ON reply_draft_use (sent_at);
