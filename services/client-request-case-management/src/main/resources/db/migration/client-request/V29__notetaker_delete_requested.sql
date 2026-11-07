-- When the transcript's deletion was first asked of the notetaker. From then on the transcript is no longer offered, even
-- while the notetaker has not confirmed the deletion, and the sweep keeps trying until it does. Additive and nullable:
-- the previous release neither reads nor writes it, and existing rows stay null, which reads as "not asked yet".
ALTER TABLE client_meeting_notetaker ADD COLUMN delete_requested_at TIMESTAMPTZ;
