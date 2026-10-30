-- Google Calendar gets its own OAuth connection, separate from Gmail.

-- A handshake is spent only by the callback it was started for, so a Gmail state cannot complete a
-- Calendar connection or the reverse.
ALTER TABLE mailbox_oauth_state
    ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'GMAIL',
    ADD CONSTRAINT ck_mailbox_oauth_state_purpose CHECK (purpose IN ('GMAIL', 'CALENDAR'));

-- The Calendar refresh token is sealed in credential_enc, like a Fireflies key.
ALTER TABLE meeting_source_connection
    DROP CONSTRAINT ck_meeting_source_connection_provider,
    ADD CONSTRAINT ck_meeting_source_connection_provider CHECK (provider IN ('FIREFLIES', 'GOOGLE_CALENDAR')),
    -- NEEDS_REAUTH: Google no longer accepts the refresh token; the agent must reconnect.
    ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'CONNECTED',
    ADD CONSTRAINT ck_meeting_source_connection_status CHECK (status IN ('CONNECTED', 'NEEDS_REAUTH')),
    -- Set each time the source is used to look up a meeting. Shown to the agent as "Synced ...".
    ADD COLUMN last_used_at TIMESTAMPTZ;
