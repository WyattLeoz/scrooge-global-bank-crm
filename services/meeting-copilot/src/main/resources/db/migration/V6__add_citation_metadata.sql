-- Citation metadata for the agentic-retrieval redesign (Feature 5).
--
-- title/source_url are nullable additions: existing rows (and every stub/CRM/
-- bank source, which has no real per-record URL) simply leave them null. A
-- real deep link is only ever set by an adapter that actually has one
-- (Google Calendar's htmlLink, Gmail's permalink) - never fabricated.
--
-- message_context_citation records exactly which ContextItems a given
-- assistant reply cited, so sources render under that reply instead of a
-- permanent all-sources sidebar dump.

ALTER TABLE context_item
    ADD COLUMN title       VARCHAR(255),
    ADD COLUMN source_url  VARCHAR(500);

ALTER TABLE source_reference
    ADD COLUMN title       VARCHAR(255),
    ADD COLUMN source_url  VARCHAR(500);

CREATE TABLE message_context_citation (
    id               UUID        NOT NULL,
    message_id       UUID        NOT NULL,
    context_item_id  UUID        NOT NULL,

    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT pk_message_context_citation PRIMARY KEY (id),
    CONSTRAINT fk_message_context_citation_message FOREIGN KEY (message_id) REFERENCES conversation_message (id),
    CONSTRAINT fk_message_context_citation_context_item FOREIGN KEY (context_item_id) REFERENCES context_item (id),
    -- Defensive: the same item should never be recorded twice against one message.
    CONSTRAINT uq_message_context_citation_message_item UNIQUE (message_id, context_item_id)
);

CREATE INDEX ix_message_context_citation_message ON message_context_citation (message_id);
