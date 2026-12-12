-- Review workflow support for generated_document (Feature 5, Phase 6).
--
-- Backward compatible: edited_at is nullable and the new unique constraint
-- only rejects a future duplicate (pack_id, kind, version) triple, which
-- generatePack/regenerate already avoid by construction.

ALTER TABLE generated_document
    -- Null until the first agent edit. DocumentReviewPolicy reads this to
    -- decide whether a regeneration may quietly replace the current version
    -- or must land as NEEDS_REVIEW instead, so an edit is never silently
    -- overwritten.
    ADD COLUMN edited_at TIMESTAMPTZ;

ALTER TABLE generated_document
    ADD CONSTRAINT uq_generated_document_pack_kind_version UNIQUE (pack_id, kind, version);
