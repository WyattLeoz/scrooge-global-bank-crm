-- Meeting conversation tables (Feature 5 chatbot conversion).
--
-- Replaces the fixed two-document "Smart Meeting Pack" generation run with
-- an ongoing per-meeting chat. generated_document, source_reference and
-- copilot_event (V1-V4) are unchanged and reused unmodified: a chat reply
-- promoted to a document still lands there exactly as a pack document used
-- to. Spine Flyway range per the worktree plan is V1-V5; this is the last
-- slot in that range.

CREATE TABLE meeting_conversation (
    id               UUID        NOT NULL,
    meeting_id       UUID        NOT NULL,

    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_message_at  TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_meeting_conversation PRIMARY KEY (id),
    CONSTRAINT fk_meeting_conversation_meeting FOREIGN KEY (meeting_id) REFERENCES meeting (id),
    -- One conversation per meeting - a chatbot for a meeting, not many.
    CONSTRAINT uq_meeting_conversation_meeting UNIQUE (meeting_id)
);

CREATE TABLE conversation_message (
    id               UUID         NOT NULL,
    conversation_id  UUID         NOT NULL,

    role             VARCHAR(20)  NOT NULL,
    content          TEXT         NOT NULL,
    -- Turn order within the conversation - what ContextItem.ordinal is to a
    -- snapshot. Read back in order to rebuild history sent to the model.
    ordinal          INTEGER      NOT NULL,

    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_conversation_message PRIMARY KEY (id),
    CONSTRAINT fk_conversation_message_conversation FOREIGN KEY (conversation_id) REFERENCES meeting_conversation (id),
    CONSTRAINT ck_conversation_message_role CHECK (role IN ('AGENT', 'ASSISTANT')),
    -- Put in the database rather than left as an application invariant: two
    -- turns can never claim the same position in one conversation.
    CONSTRAINT uq_conversation_message_conversation_ordinal UNIQUE (conversation_id, ordinal)
);

CREATE INDEX ix_conversation_message_conversation_ordinal ON conversation_message (conversation_id, ordinal);
