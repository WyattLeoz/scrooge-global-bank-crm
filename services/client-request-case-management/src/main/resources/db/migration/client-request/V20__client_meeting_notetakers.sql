-- A notetaker bot an agent sent into a Google Meet call with one of their clients, after confirming the client agreed.
-- Kept: who confirmed and when, the calendar event's id, the bot's id in the self-hosted notetaker (Vexa), its status,
-- and when its transcript was deleted there. Never the meeting link, title, attendees or anything said. One bot per
-- agent and calendar event; sending again after a failure reuses the row. The previous release ignores the table.
CREATE TABLE client_meeting_notetaker (
    id                   UUID PRIMARY KEY,
    agent_id             VARCHAR(128)  NOT NULL,
    event_id             VARCHAR(1024) NOT NULL,
    client_id            VARCHAR(100)  NOT NULL,
    bot_id               VARCHAR(64)   NOT NULL,
    status               VARCHAR(16)   NOT NULL,
    consent_confirmed_by VARCHAR(128)  NOT NULL,
    consent_confirmed_at TIMESTAMPTZ   NOT NULL,
    sent_at              TIMESTAMPTZ   NOT NULL,
    ended_at             TIMESTAMPTZ,
    purged_at            TIMESTAMPTZ,
    CONSTRAINT uq_client_meeting_notetaker UNIQUE (agent_id, event_id),
    CONSTRAINT ck_client_meeting_notetaker_status
        CHECK (status IN ('JOINING', 'WAITING', 'IN_CALL', 'ENDED', 'FAILED', 'STOPPED'))
);

-- The sweep that deletes transcripts reads only the rows not yet purged.
CREATE INDEX ix_client_meeting_notetaker_unpurged ON client_meeting_notetaker (sent_at) WHERE purged_at IS NULL;
