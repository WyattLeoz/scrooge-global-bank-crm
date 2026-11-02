-- One NRIC/FIN per legal entity. Like email and phone, soft-deleted clients keep theirs, so it is not
-- reused. Additive: the previous release never writes nric_hmac. CONCURRENTLY doesn't block client writes
-- while the index is built; Flyway runs a migration of only such statements outside a transaction, which
-- is why this file holds nothing else. If the build fails, the invalid index must be dropped by hand
-- before the next run, because IF NOT EXISTS would skip it.
CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS uq_client_entity_nric ON client (legal_entity_id, nric_hmac) WHERE nric_hmac IS NOT NULL;
