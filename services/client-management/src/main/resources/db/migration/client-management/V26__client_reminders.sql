-- Reminders. A note can carry a "remind me on" date, and an Agent marks a reminder done or snoozes it.
-- Birthdays, milestone ages and years with the bank are worked out from the client record, so only
-- what the Agent did about each one is stored. Both changes are additive.
ALTER TABLE client_note ADD COLUMN remind_on DATE;

CREATE INDEX ix_client_note_remind_on
    ON client_note (legal_entity_id, remind_on)
    WHERE deleted_at IS NULL AND remind_on IS NOT NULL;

CREATE TABLE client_reminder_state (
    legal_entity_id VARCHAR(64) NOT NULL,
    client_id UUID NOT NULL,
    reminder_key VARCHAR(80) NOT NULL,
    status VARCHAR(16) NOT NULL,
    snoozed_until DATE,
    acted_by VARCHAR(100) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_client_reminder_state PRIMARY KEY (legal_entity_id, client_id, reminder_key),
    CONSTRAINT fk_client_reminder_state_client FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id),
    CONSTRAINT ck_client_reminder_state_key CHECK (reminder_key ~ '^[A-Z_]{3,20}:[A-Za-z0-9-]{1,60}$'),
    CONSTRAINT ck_client_reminder_state_status CHECK (
        (status = 'DONE' AND snoozed_until IS NULL) OR (status = 'SNOOZED' AND snoozed_until IS NOT NULL)
    ),
    CONSTRAINT ck_client_reminder_state_actor CHECK (btrim(acted_by) <> '')
);
