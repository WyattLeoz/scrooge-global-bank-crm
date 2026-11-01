-- An agent's answer to "your meeting with this client ended: debrief?", so each meeting is asked about once. DEBRIEFED
-- when the agent read what was said into client memory, DISMISSED when they had nothing to add. Only the calendar event's
-- id is kept, never its title, attendees or times. The previous release ignores the table.
CREATE TABLE client_meeting_debrief (
    id          UUID PRIMARY KEY,
    agent_id    VARCHAR(128)  NOT NULL,
    event_id    VARCHAR(1024) NOT NULL,
    client_id   VARCHAR(100)  NOT NULL,
    outcome     VARCHAR(16)   NOT NULL,
    recorded_at TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_client_meeting_debrief UNIQUE (agent_id, event_id, client_id),
    CONSTRAINT ck_client_meeting_debrief_outcome CHECK (outcome IN ('DEBRIEFED', 'DISMISSED'))
);
