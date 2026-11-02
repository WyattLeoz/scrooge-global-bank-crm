-- Duplicate-file and retry checks look up a legal entity's runs by file content. Additive: the previous
-- release ignores it. CONCURRENTLY doesn't block imports while the index is built; Flyway runs a migration
-- of only such statements outside a transaction, which is why this file holds nothing else. If the build
-- fails, the invalid index must be dropped by hand before the next run, because IF NOT EXISTS would skip it.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_import_run_file ON import_run (legal_entity_id, source_system, file_sha256);
