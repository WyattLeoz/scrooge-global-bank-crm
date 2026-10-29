-- Meeting notes: the checked, case-relevant facts of a Fireflies meeting with the client on a case.
-- No transcript is stored anywhere; summary and facts hold only what passed the code checks.

-- An agent has their own Fireflies API key, sealed with the same AES-256-GCM cipher as Gmail tokens.
CREATE TABLE meeting_source_connection (
    id              UUID PRIMARY KEY,
    agent_id        VARCHAR(100) NOT NULL,
    provider        VARCHAR(20)  NOT NULL,
    credential_enc  TEXT         NOT NULL,
    key_id          VARCHAR(64)  NOT NULL,
    -- The Fireflies account address and name, used to tell the agent from the client in a transcript.
    -- Null if Fireflies did not return them.
    account_email   VARCHAR(320),
    account_name    VARCHAR(200),
    connected_at    TIMESTAMPTZ  NOT NULL,
    disconnected_at TIMESTAMPTZ,
    CONSTRAINT ck_meeting_source_connection_provider CHECK (provider IN ('FIREFLIES'))
);

CREATE UNIQUE INDEX uq_meeting_source_connection_live
    ON meeting_source_connection (agent_id, provider) WHERE disconnected_at IS NULL;

CREATE TABLE case_meeting_note (
    id                  UUID PRIMARY KEY,
    case_id             UUID         NOT NULL,
    provider            VARCHAR(20)  NOT NULL,
    external_meeting_id VARCHAR(200) NOT NULL,
    -- Null when no Calendar event matched the meeting.
    calendar_event_id   VARCHAR(200),
    title               VARCHAR(500) NOT NULL,
    started_at          TIMESTAMPTZ  NOT NULL,
    -- Null when the provider did not say how long the meeting ran.
    duration_seconds    INTEGER,
    -- Null when the provider has no page for the recording.
    source_url          VARCHAR(1000),
    summary             TEXT         NOT NULL,
    -- Checked statements, amounts, commitments and follow-ups (see MeetingFacts).
    facts               JSONB        NOT NULL,
    model_id            VARCHAR(200) NOT NULL,
    added_by            VARCHAR(128) NOT NULL,
    added_at            TIMESTAMPTZ  NOT NULL,
    -- Soft delete: set when the agent removes the note.
    removed_at          TIMESTAMPTZ,
    CONSTRAINT fk_case_meeting_note_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT ck_case_meeting_note_provider CHECK (provider IN ('FIREFLIES'))
);

-- Adding the same meeting twice returns the existing note.
CREATE UNIQUE INDEX uq_case_meeting_note_live
    ON case_meeting_note (case_id, external_meeting_id) WHERE removed_at IS NULL;

CREATE INDEX ix_case_meeting_note_case ON case_meeting_note (case_id, started_at DESC);
