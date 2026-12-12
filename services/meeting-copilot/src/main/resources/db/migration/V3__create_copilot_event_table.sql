-- Event log for Feature 5's own workflow (invariant 5): generation,
-- regeneration, review, approval, export and processing failures.
--
-- A plain, synchronously-written, append-only log - not an outbox with a
-- dispatcher. Nothing in the confirmed MVP scope forwards these events to an
-- external store, so there is no cross-process delivery problem to solve
-- here the way user-management's audit_outbox solves one for DynamoDB.
-- Phase 8 revisits this if the team decides these events must reach a
-- shared sink.

CREATE TABLE copilot_event (
    id             UUID         NOT NULL,

    -- Opaque reference to the acting CrmUser (user-management). Nullable: a
    -- system-initiated event (e.g. a scheduled retry) may have no actor.
    actor_id       UUID,
    meeting_id     UUID         NOT NULL,
    client_id      UUID         NOT NULL,

    action         VARCHAR(40)  NOT NULL,
    outcome        VARCHAR(20)  NOT NULL,
    -- Free-form detail, e.g. a connector failure reason. Never a secret - see
    -- AGENTS.md Logging and audit section.
    detail         TEXT,

    occurred_at    TIMESTAMPTZ  NOT NULL,
    -- Server-generated per request, mirroring user-management's CorrelationId
    -- (128-char cap, minted locally, never caller-supplied).
    correlation_id VARCHAR(128) NOT NULL,

    CONSTRAINT pk_copilot_event PRIMARY KEY (id),
    CONSTRAINT fk_copilot_event_meeting FOREIGN KEY (meeting_id) REFERENCES meeting (id),
    CONSTRAINT ck_copilot_event_outcome CHECK (outcome IN ('SUCCEEDED', 'DENIED', 'FAILED'))
    -- Deliberately no ck_copilot_event_action: this vocabulary grows as
    -- generation, review and connector features land in later phases, and a
    -- constraint would force a migration for each one (mirrors
    -- user-management's audit_outbox action column).
);

CREATE INDEX ix_copilot_event_meeting ON copilot_event (meeting_id, occurred_at);
