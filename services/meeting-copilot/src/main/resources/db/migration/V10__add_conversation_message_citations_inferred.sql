-- Marks a reply whose sources are "everything the copilot looked up" rather than "what the reply relied on".
-- The model is asked to tag the sources it uses; when it tags none, the reply keeps everything it looked up
-- (grounding is never hidden) and is flagged here so the screen can say "Sources consulted" instead of claiming
-- the reply relied on each item.
--
-- Backward compatible across one release: a NOT NULL column with a default is a metadata-only change in
-- PostgreSQL, and code that does not know the column simply gets FALSE.
--
-- Version note: V10 is outside the connectors range (V8-V9) in docs/features/feature-05-worktree-plan.md, which
-- says V10+ is "ask before taking"; it was taken with Kz's approval of the plan that introduced it.
ALTER TABLE conversation_message ADD COLUMN citations_inferred BOOLEAN NOT NULL DEFAULT FALSE;

-- Every reply written before tagging existed listed everything it looked up, so for those "consulted" is the
-- honest label. A failure notice has no sources and is left alone.
UPDATE conversation_message m
   SET citations_inferred = TRUE
 WHERE m.role = 'ASSISTANT'
   AND m.failed = FALSE
   AND EXISTS (SELECT 1 FROM message_context_citation c WHERE c.message_id = m.id);
