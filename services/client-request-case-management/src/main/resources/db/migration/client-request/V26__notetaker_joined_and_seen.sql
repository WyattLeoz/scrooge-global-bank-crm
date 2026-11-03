-- When a notetaker bot first got into its call, and when the notetaker last answered about it, so a bot that drops out
-- before the meeting ends (its host died, or it was removed) is shown to the agent with a note to upload the call's
-- transcript instead. Additive and nullable: the previous release neither reads nor writes them, and existing rows stay
-- null, which reads as "never got in".
ALTER TABLE client_meeting_notetaker ADD COLUMN joined_at TIMESTAMPTZ;
ALTER TABLE client_meeting_notetaker ADD COLUMN seen_at TIMESTAMPTZ;
