-- The contract step after V21. No release reads the sealed Fireflies keys any more, so they are deleted, live or
-- disconnected, and meeting_source_connection holds Google Calendar connections only. FIREFLIES stays allowed for
-- case_meeting_note: notes added from Fireflies are kept.
-- account_email stays: it holds the Calendar's Google address. Fireflies alone filled account_name; this release no longer
-- maps it but the previous one does, so a later release drops it.
DELETE FROM meeting_source_connection WHERE provider = 'FIREFLIES';

ALTER TABLE meeting_source_connection
    DROP CONSTRAINT ck_meeting_source_connection_provider,
    ADD CONSTRAINT ck_meeting_source_connection_provider CHECK (provider IN ('GOOGLE_CALENDAR'));
