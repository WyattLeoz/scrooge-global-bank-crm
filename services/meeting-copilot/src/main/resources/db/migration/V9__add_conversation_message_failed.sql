-- Marks the fixed "prepare manually" notice that a failed chat turn leaves behind (invariant 5), so it is never
-- offered as a draft, promoted into a document, or replayed to the model as though it were an answer.
--
-- Backward compatible across one release: a NOT NULL column with a default is a metadata-only change in
-- PostgreSQL, and code that does not know the column simply gets FALSE.
ALTER TABLE conversation_message ADD COLUMN failed BOOLEAN NOT NULL DEFAULT FALSE;

-- The notice text is fixed in code, so rows written before this column existed can be recognised exactly.
UPDATE conversation_message
   SET failed = TRUE
 WHERE role = 'ASSISTANT'
   AND content = 'Couldn''t generate a reply - prepare this turn manually.';
