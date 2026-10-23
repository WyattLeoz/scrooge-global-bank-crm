-- Each time an agent used Draft reply and, once they sent a reply, how much of the draft they changed.
-- The draft's text is kept only so the change can be measured; the lake's login is never granted it.
CREATE TABLE reply_draft_use (
    id               UUID         PRIMARY KEY,
    case_id          UUID         NOT NULL,
    agent_id         VARCHAR(100) NOT NULL,
    -- model: the AI wrote it; template: the standard reply did.
    generated_by     VARCHAR(20)  NOT NULL,
    model            VARCHAR(200),
    -- Why the standard reply was used instead of the AI; null when the AI wrote it.
    fallback         VARCHAR(40),
    warning_count    INTEGER      NOT NULL,
    draft_text       TEXT         NOT NULL,
    drafted_at       TIMESTAMPTZ  NOT NULL,
    -- Set when the agent sends a reply on the case after this draft, their most recent one.
    reply_message_id UUID,
    sent_at          TIMESTAMPTZ,
    -- How much of the draft the sent reply changed, by words: 0 sent as written, 100 nothing kept.
    changed_percent  INTEGER,
    CONSTRAINT fk_reply_draft_use_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT ck_reply_draft_use_generated_by CHECK (generated_by IN ('model', 'template')),
    CONSTRAINT ck_reply_draft_use_fallback CHECK (fallback IS NULL OR fallback IN
        ('records-unavailable', 'model-off', 'model-failed', 'claimed-outcome')),
    CONSTRAINT ck_reply_draft_use_changed CHECK (changed_percent IS NULL OR changed_percent BETWEEN 0 AND 100)
);

-- Finds the agent's latest unsent draft on a case when they send a reply.
CREATE INDEX ix_reply_draft_use_case_agent ON reply_draft_use (case_id, agent_id, drafted_at);
