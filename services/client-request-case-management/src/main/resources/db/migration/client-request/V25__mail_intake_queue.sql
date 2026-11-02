-- Expand: Gmail intake moves to the background (the case-intake queue). Fetch, which runs as the agent, keeps a copy of
-- the agent's client contacts and their User Management id, so the 5-minute sync and the worker can match senders and
-- assign cases without the agent's token. Each Gmail message found is recorded once when queued, so a sync never queues
-- it twice and a delivery that was lost is queued again. Everything is new or nullable; the previous release neither
-- reads nor writes it, and its Fetch keeps working as before.
ALTER TABLE mailbox_connection
    ADD COLUMN user_id              UUID,
    ADD COLUMN clients_refreshed_at TIMESTAMPTZ;

CREATE TABLE mailbox_client_contact (
    id          UUID         PRIMARY KEY,
    agent_id    VARCHAR(100) NOT NULL,
    client_id   VARCHAR(100) NOT NULL,
    client_name VARCHAR(300),
    email       VARCHAR(320) NOT NULL,
    CONSTRAINT uq_mailbox_client_contact UNIQUE (agent_id, client_id)
);

CREATE TABLE mail_intake_item (
    gmail_message_id VARCHAR(100) PRIMARY KEY,
    agent_id         VARCHAR(100) NOT NULL,
    enqueued_at      TIMESTAMPTZ  NOT NULL,
    enqueue_count    INTEGER      NOT NULL DEFAULT 1,
    finished_at      TIMESTAMPTZ,
    outcome          VARCHAR(40)
);
