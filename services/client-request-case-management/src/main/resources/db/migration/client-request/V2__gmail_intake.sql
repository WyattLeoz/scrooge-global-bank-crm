-- Gmail intake: an agent's own mailbox is read, each client email becomes a case, the case is
-- classified automatically, and the agent works a per-category document checklist and replies in-app.

-- Three categories only. Account applications are no longer a request type; any existing ones are
-- kept as general enquiries rather than deleted.
ALTER TABLE request_case DROP CONSTRAINT ck_request_case_category;
UPDATE request_case SET category = 'GENERAL_ENQUIRY' WHERE category = 'ACCOUNT_APPLICATION';
ALTER TABLE request_case ADD CONSTRAINT ck_request_case_category CHECK (category IN
    ('PERSONAL_DETAILS_CHANGE', 'TRANSACTION_DISPUTE', 'GENERAL_ENQUIRY'));

ALTER TABLE request_case
    ADD COLUMN source              VARCHAR(20)  NOT NULL DEFAULT 'MANUAL',
    -- Null for manual cases. The client's address the request came from; replies go here.
    ADD COLUMN client_email        VARCHAR(320),
    ADD COLUMN subject             VARCHAR(500),
    -- Gmail's thread id: a later message in the same thread is added to this case, not a new one.
    ADD COLUMN source_thread_id    VARCHAR(100),
    ADD COLUMN received_at         TIMESTAMPTZ,
    -- Who chose the category: a model id, KEYWORD_RULES, or AGENT once an agent overrides it.
    ADD COLUMN classified_by       VARCHAR(200),
    ADD COLUMN classification_confidence NUMERIC(3, 2),
    ADD COLUMN classification_reason     VARCHAR(500),
    -- True when the category came from the keyword fallback or a low-confidence answer.
    ADD COLUMN category_needs_review     BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_request_case_source CHECK (source IN ('MANUAL', 'GMAIL'));

-- Finds the open case for a thread. Not unique: once a case is closed, a later email in the same
-- thread opens a new case.
CREATE INDEX ix_request_case_agent_thread
    ON request_case (assigned_agent_id, source_thread_id) WHERE source_thread_id IS NOT NULL;

-- Every email on the case, in either direction. Bodies are plain text only.
CREATE TABLE case_message (
    id                 UUID PRIMARY KEY,
    case_id            UUID         NOT NULL,
    direction          VARCHAR(10)  NOT NULL,
    -- Gmail's own id; unique, so a message is never imported twice even if fetches overlap.
    gmail_message_id   VARCHAR(100) NOT NULL,
    -- The RFC 5322 Message-ID header, needed to thread a reply. Null if the sender left it out.
    rfc_message_id     VARCHAR(1000),
    from_address       VARCHAR(320) NOT NULL,
    to_address         VARCHAR(1000),
    subject            VARCHAR(500),
    body_text          TEXT         NOT NULL,
    occurred_at        TIMESTAMPTZ  NOT NULL,
    -- The agent who sent an outbound message; null for inbound.
    sent_by            VARCHAR(100),
    CONSTRAINT fk_case_message_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT uq_case_message_gmail UNIQUE (gmail_message_id),
    CONSTRAINT ck_case_message_direction CHECK (direction IN ('INBOUND', 'OUTBOUND'))
);

CREATE INDEX ix_case_message_case_occurred ON case_message (case_id, occurred_at);

-- Attachment metadata only. The file stays in Gmail and is streamed on request, so no document
-- store is needed and nothing is copied out of the agent's mailbox.
CREATE TABLE case_attachment (
    id                  UUID PRIMARY KEY,
    case_id             UUID          NOT NULL,
    gmail_message_id    VARCHAR(100)  NOT NULL,
    gmail_attachment_id VARCHAR(2000) NOT NULL,
    filename            VARCHAR(500)  NOT NULL,
    mime_type           VARCHAR(200)  NOT NULL,
    size_bytes          BIGINT        NOT NULL,
    received_at         TIMESTAMPTZ   NOT NULL,
    CONSTRAINT fk_case_attachment_case FOREIGN KEY (case_id) REFERENCES request_case (id)
);

CREATE INDEX ix_case_attachment_case ON case_attachment (case_id);

-- The documents and details a case needs before it can be approved, created from the category.
CREATE TABLE case_requirement (
    id            UUID PRIMARY KEY,
    case_id       UUID         NOT NULL,
    code          VARCHAR(50)  NOT NULL,
    position      INT          NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    -- The attachment the agent matched to this requirement, if any.
    attachment_id UUID,
    note          VARCHAR(1000),
    updated_by    VARCHAR(100),
    updated_at    TIMESTAMPTZ,
    CONSTRAINT fk_case_requirement_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT fk_case_requirement_attachment FOREIGN KEY (attachment_id) REFERENCES case_attachment (id),
    CONSTRAINT uq_case_requirement_code UNIQUE (case_id, code),
    CONSTRAINT ck_case_requirement_status CHECK (status IN ('PENDING', 'RECEIVED', 'NOT_APPLICABLE'))
);

-- An agent's own Gmail connection. The refresh token is AES-256-GCM sealed; key_id names the key.
CREATE TABLE mailbox_connection (
    id                UUID PRIMARY KEY,
    agent_id          VARCHAR(100) NOT NULL,
    email_address     VARCHAR(320),
    refresh_token_enc TEXT         NOT NULL,
    key_id            VARCHAR(64)  NOT NULL,
    granted_scopes    TEXT         NOT NULL,
    -- CONNECTED, or NEEDS_REAUTH once Google refuses the refresh token.
    status            VARCHAR(20)  NOT NULL,
    connected_at      TIMESTAMPTZ  NOT NULL,
    last_fetched_at   TIMESTAMPTZ,
    disconnected_at   TIMESTAMPTZ,
    CONSTRAINT ck_mailbox_connection_status CHECK (status IN ('CONNECTED', 'NEEDS_REAUTH'))
);

CREATE UNIQUE INDEX uq_mailbox_connection_live ON mailbox_connection (agent_id) WHERE disconnected_at IS NULL;

-- One OAuth handshake. Only hashes of the state and the browser-binding cookie are stored, and the
-- PKCE verifier is sealed, so reading this table cannot complete or replay a handshake.
CREATE TABLE mailbox_oauth_state (
    id                UUID PRIMARY KEY,
    state_hash        VARCHAR(64)  NOT NULL,
    agent_id          VARCHAR(100) NOT NULL,
    binding_hash      VARCHAR(64)  NOT NULL,
    code_verifier_enc TEXT         NOT NULL,
    key_id            VARCHAR(64)  NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    expires_at        TIMESTAMPTZ  NOT NULL,
    consumed_at       TIMESTAMPTZ,
    CONSTRAINT uq_mailbox_oauth_state_hash UNIQUE (state_hash)
);

-- What an agent wants fetched. Turned into a Gmail search query on each fetch; nothing is written
-- to the agent's Gmail settings.
CREATE TABLE mailbox_preference (
    agent_id                    VARCHAR(100) PRIMARY KEY,
    lookback_days               INT          NOT NULL,
    label                       VARCHAR(225),
    skip_promotions_and_social  BOOLEAN      NOT NULL,
    attachments_only            BOOLEAN      NOT NULL,
    keywords                    VARCHAR(500),
    updated_at                  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_mailbox_preference_lookback CHECK (lookback_days BETWEEN 1 AND 90)
);
