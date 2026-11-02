-- Case meeting notes now come from the AI notetaker. FIREFLIES stays allowed: notes added from Fireflies are kept, and the
-- previous release can still add them. The previous release reads a NOTETAKER note like any other. Saved Fireflies keys in
-- meeting_source_connection are no longer read; a later release deletes them and narrows that table's provider check.
ALTER TABLE case_meeting_note
    DROP CONSTRAINT ck_case_meeting_note_provider,
    ADD CONSTRAINT ck_case_meeting_note_provider CHECK (provider IN ('FIREFLIES', 'NOTETAKER'));
