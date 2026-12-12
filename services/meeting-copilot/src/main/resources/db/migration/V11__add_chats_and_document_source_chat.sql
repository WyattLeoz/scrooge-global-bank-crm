-- A meeting can have many chats (ChatGPT/Claude style). meeting_conversation stays the chat table, so every existing
-- message keeps pointing at the row it always did and nothing is moved or copied.
--
-- Roll-forward only: dropping the one-per-meeting constraint means a build that still reads "the" conversation of a
-- meeting (Optional findByMeetingId) breaks on any meeting that has gained a second chat. Do not run an older build
-- against a database that has this migration.
--
-- Version note: V11 is outside the ranges in docs/features/feature-05-worktree-plan.md ("V10+ is ask before taking");
-- it was taken with Kz's approval of the plan that introduced it.

-- 1. The old rule "one conversation per meeting" is exactly what is being removed. Dropping a UNIQUE constraint also
--    drops its index, and lookups by meeting still need one, so a plain index replaces it (newest chat first).
ALTER TABLE meeting_conversation DROP CONSTRAINT uq_meeting_conversation_meeting;
CREATE INDEX ix_meeting_conversation_meeting_last_message ON meeting_conversation (meeting_id, last_message_at DESC);

-- 2. Title, default flag and soft delete. All three are NOT NULL-with-default or nullable, so they are metadata-only
--    changes and code that does not know them keeps working for one release.
ALTER TABLE meeting_conversation ADD COLUMN title VARCHAR(80) NOT NULL DEFAULT 'Conversation';
ALTER TABLE meeting_conversation ADD COLUMN is_default BOOLEAN NOT NULL DEFAULT FALSE;
-- Nullable on purpose: NULL means "not deleted". Same soft-delete shape as connector.disconnected_at (V8); a deleted
-- chat is hidden from the Agent but retained, and documents saved from it keep pointing at it.
ALTER TABLE meeting_conversation ADD COLUMN deleted_at TIMESTAMPTZ;

-- 3. Every row that exists today was its meeting's one conversation. It becomes the meeting's default chat, titled
--    "Conversation" by the column default above. The legacy /conversation/messages endpoints keep working by mapping
--    to this chat.
UPDATE meeting_conversation SET is_default = TRUE;

-- 4. Replaces the dropped constraint's concurrency guard for the only case that still needs one: two requests that
--    both find no default chat and both create one. The loser fails instead of leaving a meeting with two defaults.
--    Partial, so a deleted default does not block a later one.
CREATE UNIQUE INDEX uq_meeting_conversation_default ON meeting_conversation (meeting_id) WHERE is_default AND deleted_at IS NULL;

-- 5. Which chat a saved document came from, so two "Meeting Brief v1" can be told apart. Nullable on purpose: documents
--    saved before this migration have no recorded chat and nothing can reconstruct it. The FK holds for deleted chats
--    too, because deletion is soft and the row stays.
ALTER TABLE generated_document ADD COLUMN source_chat_id UUID;
ALTER TABLE generated_document ADD CONSTRAINT fk_generated_document_source_chat
    FOREIGN KEY (source_chat_id) REFERENCES meeting_conversation (id);
CREATE INDEX ix_generated_document_source_chat ON generated_document (source_chat_id);
