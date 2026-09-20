-- The audit event's content fingerprint (UM-006/UM-007).
--
-- Separate from V3 because it answers a different question. V3 records how delivery
-- is progressing; this records what the event *is*, so that the final audit store can
-- tell an identical retry from an attempt to replace an event ID with different
-- content. One migration per change keeps that provenance readable.
--
-- Stored rather than recomputed on read, because `payload` is jsonb and jsonb is not
-- byte-preserving: PostgreSQL reorders object keys and re-renders separators, verified
-- against postgres:17-alpine. A digest recomputed from a reloaded row therefore would
-- not match the one the final store recorded on first delivery, and a legitimate
-- redelivery would look like a conflicting replacement and be failed permanently.
-- Storing it makes the fingerprint a property of the event as recorded instead of a
-- function of however the database chose to normalise it.

ALTER TABLE audit_outbox
    ADD COLUMN content_digest VARCHAR(64);

-- Nullable rather than NOT NULL: a column cannot be added NOT NULL without a default,
-- and no honest default exists for a fingerprint. Backward-compatible for one release
-- as the conventions require. Nothing has written this table yet, so no backfill is
-- needed, and the entity always populates it. Tightening to NOT NULL belongs in a
-- later migration once a deployed release is known to have written every row.
COMMENT ON COLUMN audit_outbox.content_digest IS
    'Hex SHA-256 over the event content excluding the event ID. Lets the final audit store tell an identical retry from a conflicting replacement.';
