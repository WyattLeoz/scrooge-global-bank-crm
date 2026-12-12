-- Per-user connectors (Feature 5, connectors track: V8-V9 per the worktree plan).
--
-- Replaces one shared refresh token in the environment with a credential per Agent and provider, created
-- through an OAuth handshake the Agent performs themselves. Two tables: the stored credential, and the
-- one-time handshake that creates it.

CREATE TABLE connector_credential (
    id                 UUID         NOT NULL,

    -- Opaque reference to the owning CrmUser (user-management): the access token's subject.
    agent_id           UUID         NOT NULL,
    provider           VARCHAR(30)  NOT NULL,

    -- AES-256-GCM ciphertext of the provider refresh token (base64 of nonce || ciphertext || tag).
    -- The plaintext is never stored, never returned by any API and never logged. key_id says which
    -- key encrypted it, so a key can be rotated without a flag day.
    refresh_token_enc  TEXT         NOT NULL,
    key_id             VARCHAR(64)  NOT NULL,

    -- Scopes the provider actually granted (it can grant less than was asked), space separated.
    granted_scopes     TEXT         NOT NULL,
    -- CONNECTED, or NEEDS_REAUTH once the provider refused the refresh token (revoked / expired): the
    -- Agent is then asked to reconnect and the source is reported unavailable rather than empty.
    status             VARCHAR(20)  NOT NULL,

    -- Nullable: the "connected as" label shown to the Agent. Fetched best-effort at connect time and
    -- not every provider gives one cheaply, so its absence is normal.
    account_label      VARCHAR(255),

    connected_at       TIMESTAMPTZ  NOT NULL,
    -- Nullable: not used yet.
    last_used_at       TIMESTAMPTZ,
    -- Soft delete (AGENTS.md): set on disconnect. Nullable: null means live.
    disconnected_at    TIMESTAMPTZ,

    CONSTRAINT pk_connector_credential PRIMARY KEY (id),
    CONSTRAINT ck_connector_credential_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR', 'GOOGLE_DRIVE', 'ZOOM')),
    CONSTRAINT ck_connector_credential_status CHECK (status IN ('CONNECTED', 'NEEDS_REAUTH'))
);

-- One live credential per Agent and provider, held by the database so two concurrent callbacks cannot
-- both create one (a unique index beats an application check under concurrency).
CREATE UNIQUE INDEX uq_connector_credential_live ON connector_credential (agent_id, provider) WHERE disconnected_at IS NULL;

CREATE TABLE connector_oauth_state (
    id                 UUID         NOT NULL,

    -- SHA-256 (hex) of the random 256-bit state value. The value itself is only ever in the Agent's
    -- browser URL for the length of the handshake, so a read of this table cannot replay a handshake.
    state_hash         VARCHAR(64)  NOT NULL,
    agent_id           UUID         NOT NULL,
    provider           VARCHAR(30)  NOT NULL,

    -- SHA-256 (hex) of the random value set in an HttpOnly cookie when the handshake began: the
    -- callback must arrive in the same browser that started it.
    binding_hash       VARCHAR(64)  NOT NULL,

    -- PKCE: the code verifier, encrypted (same scheme and key as the refresh tokens).
    code_verifier_enc  TEXT         NOT NULL,
    key_id             VARCHAR(64)  NOT NULL,

    created_at         TIMESTAMPTZ  NOT NULL,
    expires_at         TIMESTAMPTZ  NOT NULL,
    -- Nullable: null means not yet used. Set by one atomic UPDATE ... WHERE consumed_at IS NULL, so a
    -- state can complete a handshake exactly once however many times the callback is replayed.
    consumed_at        TIMESTAMPTZ,

    CONSTRAINT pk_connector_oauth_state PRIMARY KEY (id),
    CONSTRAINT uq_connector_oauth_state_hash UNIQUE (state_hash),
    CONSTRAINT ck_connector_oauth_state_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR', 'GOOGLE_DRIVE', 'ZOOM')),
    CONSTRAINT ck_connector_oauth_state_window CHECK (expires_at > created_at)
);

CREATE INDEX ix_connector_oauth_state_expires ON connector_oauth_state (expires_at);

-- Connecting or disconnecting a source concerns an Agent's account, not a meeting or a client, so the
-- audit log has to be able to record it. Existing rows keep both values; dropping NOT NULL is backward
-- compatible across one release.
ALTER TABLE copilot_event ALTER COLUMN meeting_id DROP NOT NULL;
ALTER TABLE copilot_event ALTER COLUMN client_id DROP NOT NULL;
