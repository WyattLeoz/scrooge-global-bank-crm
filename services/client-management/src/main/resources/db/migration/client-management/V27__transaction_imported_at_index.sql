-- The lake exporter reads the transactions imported or updated since its last run, every 15 minutes. This index lets
-- it find them without scanning every transaction. Additive: the previous release ignores it.
-- CONCURRENTLY doesn't block imports while the index is built. Flyway runs a migration of only such statements outside
-- a transaction, which is why this file holds nothing else. If the build fails, the invalid index must be dropped by
-- hand before the next run, because IF NOT EXISTS would skip it.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_bank_transaction_imported_at ON bank_transaction (imported_at);
