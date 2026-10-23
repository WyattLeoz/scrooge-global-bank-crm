-- Engagement & Outreach schema, verbatim from docs/features/engagement-outreach/spec.md §5.
-- Nothing is hard-deleted. All instants are TIMESTAMPTZ (UTC).

-- Read-model of the client fields the rules need. Synced from Client + Account
-- Management (§11.3); written directly by the demo seed. Deliberately excludes NRIC,
-- email, phone, address and gender.
CREATE TABLE client_profile_snapshot (
    client_id              UUID PRIMARY KEY,
    legal_entity_id        VARCHAR(64)  NOT NULL,
    owning_agent_id        VARCHAR(100) NOT NULL,
    display_name           VARCHAR(101) NOT NULL,
    date_of_birth          DATE         NOT NULL,
    relationship_start     DATE         NOT NULL,          -- client.created_at, SGT date
    client_lifecycle       VARCHAR(16)  NOT NULL CHECK (client_lifecycle IN ('INACTIVE','ACTIVE','DELETED')),
    verification_status    VARCHAR(16)  NOT NULL CHECK (verification_status IN ('UNVERIFIED','APPROVED','REJECTED')),
    account_types          VARCHAR(20)[] NOT NULL DEFAULT '{}',   -- Savings | Checking | Business
    active_account_count   INT          NOT NULL DEFAULT 0,
    total_initial_deposit  NUMERIC(19,4) NOT NULL DEFAULT 0,      -- SGD; NOT a balance
    source                 VARCHAR(10)  NOT NULL CHECK (source IN ('SYNC','DEMO_SEED')),
    synced_at              TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_snapshot_agent ON client_profile_snapshot (legal_entity_id, owning_agent_id);

-- Cached output of EngagementCalculator. Also the per-client row lock for writes (§9).
CREATE TABLE engagement_state (
    client_id                      UUID PRIMARY KEY REFERENCES client_profile_snapshot,
    state                          VARCHAR(12) NOT NULL CHECK (state IN ('ACTIVE','QUIET','DORMANT','UNREACHABLE','CLOSED')),
    state_since                    TIMESTAMPTZ NOT NULL,
    last_activity_at               TIMESTAMPTZ NOT NULL,
    last_successful_contact_at     TIMESTAMPTZ,
    last_attempt_at                TIMESTAMPTZ,
    failed_attempts_since_dormant  INT NOT NULL DEFAULT 0,
    cooldown_until                 TIMESTAMPTZ,
    computed_at                    TIMESTAMPTZ NOT NULL,
    record_version                 BIGINT NOT NULL DEFAULT 0
);

CREATE TABLE engagement_transition (
    transition_id      UUID PRIMARY KEY,
    client_id          UUID NOT NULL REFERENCES client_profile_snapshot,
    from_state         VARCHAR(12) NOT NULL,
    to_state           VARCHAR(12) NOT NULL,
    reason_code        VARCHAR(40) NOT NULL,   -- INACTIVITY_6M, INACTIVITY_12M, FAILED_CALLS_WHILE_DORMANT,
                                               -- CONTACT_REACHED, INBOUND_CONTACT, DO_NOT_CONTACT,
                                               -- CLIENT_DELETED, ADMIN_CLOSED, ADMIN_REOPENED
    reason_text        VARCHAR(200) NOT NULL,
    triggered_by       VARCHAR(100) NOT NULL,  -- CRM user id, or 'system:evaluator' / 'system:sync'
    source_attempt_id  UUID,
    occurred_at        TIMESTAMPTZ NOT NULL    -- when the change was observed, never back-dated
);
CREATE INDEX ix_transition_client ON engagement_transition (client_id, occurred_at DESC);

-- The only non-derived input to engagement state besides attempts.
CREATE TABLE client_closure (
    closure_id         UUID PRIMARY KEY,
    client_id          UUID NOT NULL REFERENCES client_profile_snapshot,
    reason             VARCHAR(20) NOT NULL CHECK (reason IN ('DECEASED','ACCOUNT_CLOSED','DO_NOT_CONTACT','CLIENT_DELETED')),
    closed_by          VARCHAR(100) NOT NULL,
    closed_at          TIMESTAMPTZ NOT NULL,
    source_attempt_id  UUID,
    reopened_by        VARCHAR(100),
    reopened_at        TIMESTAMPTZ,
    reopen_reason      VARCHAR(500),
    CONSTRAINT ck_closure_reopen CHECK ((reopened_at IS NULL) = (reopened_by IS NULL)
                                    AND (reopened_at IS NULL) = (reopen_reason IS NULL))
);
CREATE UNIQUE INDEX uq_closure_open ON client_closure (client_id) WHERE reopened_at IS NULL;

CREATE TABLE channel_suppression (
    client_id   UUID NOT NULL REFERENCES client_profile_snapshot,
    channel     VARCHAR(6)  NOT NULL CHECK (channel IN ('PHONE','SMS','EMAIL')),
    source      VARCHAR(16) NOT NULL CHECK (source IN ('DNC_REGISTRY','CLIENT_REQUEST')),
    created_at  TIMESTAMPTZ NOT NULL,
    expires_at  TIMESTAMPTZ,
    PRIMARY KEY (client_id, channel, source)
);

CREATE TABLE campaign (
    campaign_id       UUID PRIMARY KEY,
    legal_entity_id   VARCHAR(64)  NOT NULL,
    name              VARCHAR(120) NOT NULL,
    description       VARCHAR(500),
    kind              VARCHAR(10)  NOT NULL CHECK (kind IN ('SALES','LIFECYCLE')),
    product           VARCHAR(30)  CHECK (product IN ('FIXED_DEPOSIT','SAVINGS_ACCOUNT','CHECKING_ACCOUNT','BUSINESS_ACCOUNT')),
    status            VARCHAR(8)   NOT NULL CHECK (status IN ('DRAFT','ACTIVE','PAUSED','ENDED')),
    start_date        DATE NOT NULL,
    end_date          DATE,                                   -- NULL = always on (LIFECYCLE only)
    attempt_cap       SMALLINT NOT NULL CHECK (attempt_cap BETWEEN 1 AND 10),
    criteria          JSONB NOT NULL,                         -- §8.1
    product_fit       JSONB NOT NULL DEFAULT '[]',            -- §8.3
    control_share     NUMERIC(3,2) NOT NULL DEFAULT 0 CHECK (control_share BETWEEN 0 AND 0.5),
    created_by        VARCHAR(100) NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    record_version    BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_campaign_product CHECK ((kind = 'SALES') = (product IS NOT NULL)),
    CONSTRAINT ck_campaign_dates   CHECK (end_date IS NULL OR end_date >= start_date),
    CONSTRAINT ck_campaign_end     CHECK (kind = 'LIFECYCLE' OR end_date IS NOT NULL)
);

-- Materialised result of rules + criteria + score for (campaign, client).
-- Rows exist for every client that has ever been evaluated against an ACTIVE campaign.
CREATE TABLE campaign_membership (
    campaign_id        UUID NOT NULL REFERENCES campaign,
    client_id          UUID NOT NULL REFERENCES client_profile_snapshot,
    owning_agent_id    VARCHAR(100) NOT NULL,                 -- denormalised for queue queries
    status             VARCHAR(14) NOT NULL CHECK (status IN ('ELIGIBLE','CALLBACK_HELD','LIMITED','CAPPED',
                                                              'CONVERTED','DECLINED','SUPPRESSED','INELIGIBLE','CONTROL')),
    status_reason      VARCHAR(200),
    available_from     TIMESTAMPTZ,                           -- for LIMITED / CALLBACK_HELD
    priority_score     SMALLINT CHECK (priority_score BETWEEN 0 AND 100),
    priority_tier      VARCHAR(6) CHECK (priority_tier IN ('HIGH','MEDIUM','LOW')),
    reasons            JSONB NOT NULL DEFAULT '[]',           -- [{code, text, points}] top 3
    outbound_attempts  SMALLINT NOT NULL DEFAULT 0,
    first_eligible_at  TIMESTAMPTZ,
    evaluated_at       TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (campaign_id, client_id)
);
CREATE INDEX ix_membership_queue ON campaign_membership (owning_agent_id, campaign_id, status, priority_score DESC);
CREATE INDEX ix_membership_client ON campaign_membership (client_id);

CREATE TABLE contact_attempt (
    attempt_id                 UUID PRIMARY KEY,
    client_id                  UUID NOT NULL REFERENCES client_profile_snapshot,
    agent_id                   VARCHAR(100) NOT NULL,
    campaign_id                UUID REFERENCES campaign,
    direction                  VARCHAR(8)  NOT NULL CHECK (direction IN ('OUTBOUND','INBOUND')),
    channel                    VARCHAR(6)  NOT NULL CHECK (channel IN ('PHONE','SMS','EMAIL','BRANCH')),
    purpose                    VARCHAR(12) NOT NULL CHECK (purpose IN ('CAMPAIGN','RELATIONSHIP','SERVICE')),
    outcome                    VARCHAR(20) NOT NULL CHECK (outcome IN ('CONNECTED','NO_ANSWER','CALLBACK_REQUESTED',
                                                                       'NOT_INTERESTED','INTERESTED','CONVERTED','DO_NOT_CONTACT')),
    duration_sec               INT CHECK (duration_sec BETWEEN 0 AND 14400),   -- reporting only, never a rule input
    notes                      VARCHAR(2000),
    callback_at                TIMESTAMPTZ,
    occurred_at                TIMESTAMPTZ NOT NULL,
    recorded_at                TIMESTAMPTZ NOT NULL,
    recorded_by                VARCHAR(100) NOT NULL,
    priority_score_at_contact  SMALLINT,
    priority_tier_at_contact   VARCHAR(6),
    rule_override_codes        VARCHAR(40)[] NOT NULL DEFAULT '{}',
    idempotency_key            VARCHAR(100) NOT NULL,
    source                     VARCHAR(10) NOT NULL CHECK (source IN ('AGENT','DEMO_SEED')),
    CONSTRAINT uq_attempt_idempotency UNIQUE (recorded_by, idempotency_key),
    CONSTRAINT ck_attempt_callback    CHECK ((outcome = 'CALLBACK_REQUESTED') = (callback_at IS NOT NULL)),
    CONSTRAINT ck_attempt_branch      CHECK (NOT (channel = 'BRANCH' AND outcome = 'NO_ANSWER')),
    CONSTRAINT ck_attempt_inbound     CHECK (NOT (direction = 'INBOUND' AND outcome = 'NO_ANSWER')),
    CONSTRAINT ck_attempt_campaign    CHECK ((purpose = 'CAMPAIGN') <= (campaign_id IS NOT NULL)),
    CONSTRAINT ck_attempt_service     CHECK (NOT (purpose = 'SERVICE' AND campaign_id IS NOT NULL)),
    CONSTRAINT ck_attempt_not_future  CHECK (occurred_at <= recorded_at + INTERVAL '5 minutes')
);
CREATE INDEX ix_attempt_client   ON contact_attempt (client_id, occurred_at DESC);
CREATE INDEX ix_attempt_campaign ON contact_attempt (campaign_id, client_id, occurred_at);
CREATE INDEX ix_attempt_agent    ON contact_attempt (agent_id, occurred_at DESC);
CREATE INDEX ix_attempt_recorder ON contact_attempt (recorded_by, recorded_at DESC);   -- rate limit (§24)

CREATE TABLE scheduled_callback (
    callback_id             UUID PRIMARY KEY,
    client_id               UUID NOT NULL REFERENCES client_profile_snapshot,
    agent_id                VARCHAR(100) NOT NULL,
    campaign_id             UUID REFERENCES campaign,
    due_at                  TIMESTAMPTZ NOT NULL,
    source_attempt_id       UUID NOT NULL UNIQUE REFERENCES contact_attempt,
    status                  VARCHAR(10) NOT NULL CHECK (status IN ('OPEN','DONE','CANCELLED')),
    resolved_by_attempt_id  UUID REFERENCES contact_attempt,
    resolved_at             TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_callback_one_open ON scheduled_callback (client_id) WHERE status = 'OPEN';
CREATE INDEX ix_callback_agent_due ON scheduled_callback (agent_id, due_at) WHERE status = 'OPEN';

-- Heartbeat and progress record for scheduled jobs: failure detection and resumable runs (§23).
CREATE TABLE scheduled_job_run (
    run_id            UUID PRIMARY KEY,
    job_name          VARCHAR(40) NOT NULL CHECK (job_name IN ('NIGHTLY_EVALUATION','SNAPSHOT_SYNC_INCREMENTAL','SNAPSHOT_SYNC_FULL')),
    started_at        TIMESTAMPTZ NOT NULL,
    heartbeat_at      TIMESTAMPTZ NOT NULL,
    finished_at       TIMESTAMPTZ,
    status            VARCHAR(10) NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','FAILED','ABANDONED')),
    last_client_id    UUID,              -- resume point; batches are processed in client_id order
    processed_count   INT NOT NULL DEFAULT 0,
    watermark         TIMESTAMPTZ,       -- snapshot sync: updatedSince used for the next run
    error_summary     VARCHAR(500)
);
CREATE INDEX ix_job_run_latest ON scheduled_job_run (job_name, started_at DESC);

-- Domain-event outbox with per-subscriber delivery (§12.1). Same delivery bookkeeping as
-- account-mgmt V5, split so each subscriber retries independently.
CREATE TABLE domain_event (
    event_id        UUID PRIMARY KEY,
    event_type      VARCHAR(40)  NOT NULL,
    event_version   SMALLINT     NOT NULL DEFAULT 1,
    client_id       UUID,
    actor_id        VARCHAR(100) NOT NULL,
    correlation_id  VARCHAR(100) NOT NULL,
    occurred_at     TIMESTAMPTZ  NOT NULL,
    payload         JSONB        NOT NULL      -- no notes; subscriber translators encrypt as needed
);
CREATE TABLE event_delivery (
    event_id        UUID NOT NULL REFERENCES domain_event,
    subscriber      VARCHAR(40) NOT NULL,      -- e.g. SHARED_AUDIT
    state           VARCHAR(12) NOT NULL CHECK (state IN ('PENDING','IN_PROGRESS','DELIVERED','FAILED')),
    attempts        INT NOT NULL DEFAULT 0,
    available_at    TIMESTAMPTZ NOT NULL,
    delivered_at    TIMESTAMPTZ,
    last_error      VARCHAR(300),
    PRIMARY KEY (event_id, subscriber)
);
CREATE INDEX ix_delivery_pending ON event_delivery (subscriber, available_at) WHERE state = 'PENDING';
