-- A prep workspace is opened for a client who has no scheduled meeting. It
-- still needs scheduled_start/scheduled_end (NOT NULL, ck_meeting_window), so
-- those hold placeholders - creation time and one hour later - that the UI
-- must not present as a real meeting time. This flag is what says so.
--
-- Added with a default so every existing row (all real meetings) stays false;
-- backward compatible across one release.
ALTER TABLE meeting ADD COLUMN prep_only BOOLEAN NOT NULL DEFAULT FALSE;

-- One prep workspace per agent and client, held by the database so two
-- concurrent "start prep" requests cannot both create one.
CREATE UNIQUE INDEX uq_meeting_prep_workspace ON meeting (agent_id, client_id) WHERE prep_only;
