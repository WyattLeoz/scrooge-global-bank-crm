-- Meeting and context-snapshot tables (Feature 5).
--
-- This service owns this schema exclusively. Agent and client identity are
-- opaque UUID references to user-management and whichever service ends up
-- owning client records; no cross-service foreign key exists, since services
-- do not share a database.

CREATE TABLE meeting (
    id               UUID         NOT NULL,

    agent_id         UUID         NOT NULL,
    client_id        UUID         NOT NULL,

    title            VARCHAR(200) NOT NULL,
    scheduled_start  TIMESTAMPTZ  NOT NULL,
    scheduled_end    TIMESTAMPTZ  NOT NULL,

    -- Where the meeting record itself came from - the CRM, or an approved
    -- connected calendar. Separate from a context_item's source_kind, which
    -- tracks where each piece of gathered CONTEXT came from, not the
    -- meeting row.
    origin           VARCHAR(20)  NOT NULL,
    -- The calendar event ID when origin = CALENDAR. Null for a CRM-native
    -- meeting, which has no external identity to track.
    external_ref     VARCHAR(255),

    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_meeting PRIMARY KEY (id),
    CONSTRAINT ck_meeting_origin CHECK (origin IN ('CRM', 'CALENDAR')),
    CONSTRAINT ck_meeting_window CHECK (scheduled_end > scheduled_start)
);

-- Primary access pattern: an agent's upcoming meetings (GET /api/v1/meetings).
CREATE INDEX ix_meeting_agent_scheduled_start ON meeting (agent_id, scheduled_start);

CREATE TABLE meeting_context_snapshot (
    id           UUID        NOT NULL,
    meeting_id   UUID        NOT NULL,

    built_at     TIMESTAMPTZ NOT NULL,
    item_count   INTEGER     NOT NULL,
    -- Total content size selected into this snapshot, in characters. What
    -- ContextSelectionPolicy's budget cap (Phase 4) is measured against.
    budget_used  INTEGER     NOT NULL,

    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT pk_meeting_context_snapshot PRIMARY KEY (id),
    CONSTRAINT fk_meeting_context_snapshot_meeting FOREIGN KEY (meeting_id) REFERENCES meeting (id),
    CONSTRAINT ck_meeting_context_snapshot_item_count CHECK (item_count >= 0),
    CONSTRAINT ck_meeting_context_snapshot_budget_used CHECK (budget_used >= 0)
);

-- Serves "GET .../context-snapshots/latest": the newest snapshot for a meeting.
CREATE INDEX ix_meeting_context_snapshot_meeting_built_at
    ON meeting_context_snapshot (meeting_id, built_at DESC);

CREATE TABLE context_item (
    id            UUID         NOT NULL,
    snapshot_id   UUID         NOT NULL,

    source_kind   VARCHAR(30)  NOT NULL,
    -- Opaque pointer into the originating system: a CRM note ID, a Gmail
    -- thread ID, a calendar event ID, a transaction summary ID. Format is
    -- source_kind-specific and is never parsed by this table, only carried.
    source_ref    VARCHAR(255) NOT NULL,

    occurred_at   TIMESTAMPTZ  NOT NULL,
    content       TEXT         NOT NULL,
    -- SHA-256 hex digest of the normalized content, so ContextSelectionPolicy's
    -- dedupe rule (Phase 4) is also a database invariant, not only an
    -- application check - unique indexes beat application checks under
    -- concurrency (AGENTS.md Database section).
    content_hash  VARCHAR(64)  NOT NULL,
    -- Selection order within the snapshot: ContextSelectionPolicy's ranking
    -- output, preserved so the Agent's review can see what mattered most.
    ordinal       INTEGER      NOT NULL,

    CONSTRAINT pk_context_item PRIMARY KEY (id),
    CONSTRAINT fk_context_item_snapshot FOREIGN KEY (snapshot_id) REFERENCES meeting_context_snapshot (id),
    CONSTRAINT ck_context_item_source_kind CHECK (source_kind IN (
        'CRM_PROFILE', 'CRM_GOAL', 'CRM_NOTE', 'CRM_DOCUMENT_STATUS',
        'CRM_INTERACTION', 'BANK_TRANSACTION_SUMMARY',
        'GMAIL_THREAD', 'CALENDAR_EVENT', 'ZOOM_MEETING_NOTE')),
    -- The dedupe invariant as a database constraint, not only an application
    -- check: two items with the same content cannot both enter one snapshot.
    CONSTRAINT uq_context_item_snapshot_content_hash UNIQUE (snapshot_id, content_hash)
);

CREATE INDEX ix_context_item_snapshot_ordinal ON context_item (snapshot_id, ordinal);
