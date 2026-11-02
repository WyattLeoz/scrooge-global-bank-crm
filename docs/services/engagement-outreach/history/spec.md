# Outreach & Campaigns — Backend Build Spec (v3)

> Historical. This build spec covers campaigns, engagement states, priority scoring and the local client snapshot, all since removed from the service. The [service overview](../README.md) describes what runs today.

| | |
|---|---|
| Status | Draft for team review |
| Date | 2026-10-13 |
| Supersedes | The backend parts of the v2 Outreach Intelligence Proposal (2026-09-29) and the Frontend Build Guide's data/store steps |
| Builds on | `user-management` and consolidated `client-management` (clients/accounts/transactions); see approved integration contract |

This is the original domain/design specification. For current implementation status, see
[the feature index](../README.md). The [accepted integration contract](checkpoint-2-contract.md)
supersedes older snapshot, service-dependency and freshness assumptions in this specification.
The service is implemented under `services/engagement-outreach`; its API base is `/api/v1/outreach`.

The document has two parts:

- **Part A (§0–§19)** says *what* to build.
- **Part B (§20–§26)** explains *why* the architecture looks the way it does, in CS301 terms:
  views, security, integration patterns, availability, performance, maintainability, and
  a traceability matrix. Requirements, quality-attribute scenarios and ASRs are in §2.

Scope is the backend service only. Cloud and AWS deployment (VPC, load balancers, scaling
groups, IaC) is out of scope here. Part B states the assumptions the service makes about its
runtime, so the platform team can satisfy them separately.

---

# Part A — What to build

## 0. TL;DR

We build one new Spring Boot service, **`services/engagement-outreach`**, that:

1. **Stores contact attempts.** It holds every call, SMS, email and branch visit, and ships with
   seeded demo history.
2. **Decides who qualifies for each campaign** with a deterministic rules engine: hard
   contact rules, then per-campaign criteria, then a points-based priority score with
   plain-English reasons. **There is no ML model.**
3. **Serves agent dashboards:** a ranked list per campaign, a merged "Today" queue, and a
   client page with outreach state and full attempt history.
4. **Lets agents log attempts**, including past ones. Each log updates state, callbacks and
   campaign eligibility in a single transaction and returns what changed.

It follows the patterns the other three services already use: Cognito JWT,
User Management authorization checks on every request, machine tokens between services,
an audit outbox to the shared audit store, Flyway, Testcontainers, ArchUnit.

The architecture is driven by six ASRs (§2.4). Each maps to a concrete tactic:

| ASR | Tactic |
|---|---|
| Strict per-client access control | Fail-closed authorization on every request |
| Never contacting Closed clients | Rule gates before scoring |
| Safe retries | Idempotency keys and per-client row locks |
| Dependency outages | Timeouts, circuit breakers and bulkheads, with a consistency choice made per operation |
| Fast ranked lists | A pre-computed read model (CQRS-lite) |
| Cheap rule changes | Pure domain classes and a data-driven criteria DSL |

---

## 1. What changes from v2, and why

The v2 product idea holds. These are the changes, roughly most important first.

| # | Change | Why |
|---|---|---|
| 1 | **Rules-based priority score instead of a conversion model.** The "Score" becomes a 0–100 `priorityScore` with a `tier` (HIGH/MEDIUM/LOW) and its top three point contributions as reasons. It is never called a probability. | You asked for no model. A points system is deterministic, unit-testable, explainable by design, and removes the Python service, training pipeline and UCI dependency, which v2 named as the biggest schedule risk. |
| 2 | **Engagement state is *derived* from facts, not mutated by events.** State is a pure function of (attempt history, closures, client snapshot, now). The stored state is a cache that is recomputed on every write. | Agents can backdate attempts, the seed loads history in bulk, and the nightly job ages clients. Incrementing counters breaks under all three: a backdated No Answer would count after a later Connected. Deriving makes them all agree. It also fixes the current mock, where Tan Wei Ling is "Quiet since March" yet has a successful contact in June. |
| 3 | **Lifecycle follow-ups are just campaigns** (`kind = LIFECYCLE`, always on). "Relationship Reactivation" is a campaign with criteria `engagementState in (QUIET, DORMANT)`. | One eligibility engine, one queue model, one stats page. There is no separate "LifecycleEvent" component to build. |
| 4 | **A client can qualify for several campaigns, but the Today queue shows each client once**, under their best campaign. Other campaigns appear as "also eligible for…". There is also a new limit: **once a client has been contacted for one campaign today, the
other campaigns wait until tomorrow**. | Without this, a client in three campaigns gets three calls in one afternoon. |
| 5 | **Rolling 30-day contact limit** instead of "per calendar month". | A calendar month allows 8 calls in two weeks across a month boundary. |
| 6 | **Not Interested** excludes the client from *that* campaign for its whole run and starts a **30-day global cooldown** (configurable; v2 used 90 days globally). **Agreed 2026-10-13.** | A "no" to a fixed deposit shouldn't silence a reactivation check-in for a quarter, and the client must never hear the same pitch again. |
| 7 | **Inbound contacts count as activity.** Attempts have `direction = OUTBOUND / INBOUND`, and a client walking into a branch is activity. | With no transaction data, Unreachable could otherwise never recover except by an agent call. |
| 8 | **DNC is per channel.** A `channel_suppression` table can block PHONE while still allowing EMAIL. The "Do Not Contact" outcome still closes the client entirely. | Singapore's DNC Registry has separate voice, SMS and fax registers, so a number can be on one and not the others. |
| 9 | **Soft rules warn; Closed is a hard block.** Breaking a contact limit or a channel suppression returns `409`; the agent can resend with `acknowledgedViolations`, and the attempt is stored, flagged and audited. Outbound contact with a **Closed** client is refused outright (`422`). Attempts backdated more than 24 h skip the limit checks. | A limit breach already happened, and hiding it is worse than recording it. Contacting a deceased or opted-out client is never acceptable, so the system refuses rather than negotiates. A late log can't be prevented, only recorded. |
| 10 | **The gains chart is replaced by "conversion rate by priority tier"**, computed from real logged attempts. Each attempt snapshots the score and tier it had when the call was made. | Without a model, an offline gains chart would be invented. Tier-vs-conversion is honest, and it is the real test of whether the ranking works. An observed gains curve becomes possible later from the same snapshot. |
| 11 | **Local read-model (`client_profile_snapshot`)** of only the client fields the rules need. It is synced from consolidated Client Management, and seeded separately in demo. | Ranking 500 clients can't make 500 HTTP calls per page load. It also keeps PII minimal: no NRIC, email, phone or address. |
| 12 | **Seed facts, never derived data.** The seed holds clients, attempts, closures and campaigns. States, memberships and scores are always computed by the real engine, and a test asserts each demo story comes out as intended. | Hand-written states drift from the rules (see the Tan Wei Ling inconsistency above). |

Kept from v2: the five engagement states and thresholds (6/12 months, 3 failed calls while
Dormant), the seven outcomes, the per-campaign attempt cap, campaign creation as an `ADMIN`
capability, the shared audit store, and `client_outreach_state` as an extension that never
duplicates `client-management` profile ownership. It is renamed `engagement_state` here.

---

## 2. Scope

| Requirement | Delivered by |
|---|---|
| Dummy data for past contact attempts | §13 seed fixture + `demo` profile loader |
| Simple algorithm (no model) deciding who qualifies for multiple campaigns | §7 contact rules, §8 criteria DSL + priority score, `campaign_membership` table |
| Agent dashboard of who to contact per campaign; client page with details and detailed attempt history | `GET /me/summary`, `GET /campaigns/{id}/queue`, `GET /queue`, `GET /clients/{id}`, `GET /clients/{id}/attempts`, `GET /clients/{id}/timeline` |
| Agent can log attempts, including past ones | `POST /clients/{id}/attempts` with `occurredAt` up to 30 days back |

Also in scope: admin campaign CRUD with a criteria preview, campaign stats, Closed reversal
by an admin, nightly ageing job, audit.

Out of scope: see §19.

### 2.1 Functional requirements

| ID | Requirement | Actor |
|---|---|---|
| FR-1 | View a ranked Today queue: callbacks first, then the best campaign per client, each with the reason it's there | Agent |
| FR-2 | View a ranked list of who to contact for each campaign, filterable by status and tier | Agent |
| FR-3 | View a client's outreach profile: engagement state, limits, channels, campaign memberships with reasons | Agent |
| FR-4 | View a client's full attempt history and timeline, filterable | Agent |
| FR-5 | Log an attempt, including one up to 30 days in the past, and see what changed | Agent |
| FR-6 | Schedule and cancel callbacks | Agent |
| FR-7 | Create, edit, activate, pause and end campaigns; preview how many clients match | Admin |
| FR-8 | View campaign statistics (funnel, conversion by tier, agent, channel, age band) | Admin, Agent (own) |
| FR-9 | Close a client (deceased or account closed) and reopen with a reason | Admin |
| FR-10 | Age engagement states and refresh eligibility every night without human action | Timer |
| FR-11 | Seed realistic demo history and reset it on demand | Demo operator |

### 2.2 Constraints

| ID | Constraint | Source |
|---|---|---|
| C-1 | Java 25, Spring Boot 4.1, PostgreSQL 18, Flyway, Maven; same quality gates as the other services | Repo standard |
| C-2 | Authentication is Cognito access tokens. Every request must get a **fresh** User Management authorization decision, with no caching of positive answers. | [User Management contract](../../user-management/api.md) "Boundaries" |
| C-3 | Roles are exactly AGENT, ADMIN and ROOT_ADMIN. Client-level work is AGENT-only. | user-management `Role` |
| C-4 | The service must not read another service's database | Service-independence rule |
| C-5 | Audit must go through the shared audit ingestion in User Management | Shared audit design |
| C-6 | No ML model; deterministic rules only | Team decision |
| C-7 | Outreach does not consume bank transaction history or infer conversations from it | Approved checkpoint 2 client-facts contract |
| C-8 | Business dates are Singapore time; data is Singapore-scoped | Client region policy |

### 2.3 Quality-attribute scenarios

Each scenario has a stimulus, an environment, a response and a measure, so it can be
tested. Latency targets are team-set (the project brief gives none) and use the same
100-concurrent-agent design point as client-management's load test.

| ID | QA | Stimulus | Environment | Response | Measure |
|---|---|---|---|---|---|
| QA-P1 | Performance | 100 agents use queue, campaign list, profile and history | Normal load, 5,000 clients, 5 campaigns, ~40k attempts | Pages served from pre-computed read model | **p95 ≤ 300 ms** reads, **p95 ≤ 500 ms** log attempt, at 100 req/s for 120 s, 0 errors |
| QA-P2 | Performance | Nightly recompute | 5,000 clients × 5 campaigns, API under QA-P1 load | Batch job runs in bounded parallel batches | Finishes **≤ 2 min**; API p95 rises **≤ 20%** during the run |
| QA-A1 | Availability / Security | User Management times out or is down | Any request | Fail closed with `503`; circuit opens; threads not exhausted | `503` within **≤ 400 ms** (≤ 50 ms once the circuit is open); first success **≤ 10 s** after recovery |
| QA-A2 | Availability | Client Management is down | Agents working | Reads keep working from the snapshot; writes fail closed | Read success **100%**; writes `503` with `Retry-After` |
| QA-A3 | Availability | Audit ingestion is down for 30 min | Agents logging attempts | Business writes succeed; audit intent queued in outbox | **0** lost events; backlog drains **≤ 5 min** after recovery |
| QA-A4 | Availability / Reliability | A replica dies mid-request; the frontend retries | Normal load | Retry with the same `Idempotency-Key` is safe | **0** duplicate attempts; **0** lost acknowledged writes |
| QA-A5 | Availability | The replica running the nightly job dies | Nightly window | Another replica takes the lock and finishes | Job completes the same night; idempotent re-run |
| QA-S1 | Security | Agent requests another agent's client (IDOR) | Valid session | Denied, nothing returned, audited | **100%** of cross-agent requests denied in the security test suite |
| QA-S2 | Security | Request tampering (actor in body, future `occurredAt`, unknown criteria field, overlong notes) | Valid session | Ignored or rejected with `400`/`422` | **0** tampered values persisted |
| QA-S3 | Compliance | Any path that lists or ranks clients | Any time | CLOSED and UNREACHABLE clients never appear | **0** occurrences over the full seed and after every scenario step |
| QA-M1 | Modifiability | Add a criteria field or scoring factor | Development | Change is local | **≤ 2** production classes plus tests; no schema change; no API break |
| QA-M2 | Modifiability | Change a threshold (cooldown, caps, tiers) | Operation | Configuration only | **0** code changes |
| QA-M3 | Testability | A change to any rule | CI | Pure-domain tests and the demo scenario test catch regressions | Domain branch coverage **≥ 90%**; scenario test runs on every PR |

### 2.4 Architecturally significant requirements

| ASR | Why it is significant | Decisions it drives |
|---|---|---|
| QA-S1 + C-2 | Every request crosses a trust boundary and needs ownership | Per-request authorization, the snapshot ownership model, writes confirmed by Client Management (§11, §21) |
| QA-S3 | A compliance failure is the worst outcome for a bank | Gates before scoring; state derived from facts; invariant tests (§6, §7, §15) |
| QA-A4 | Logging is a non-idempotent POST over an unreliable network | Idempotency key, per-client row lock, single transaction (§9, §22) |
| QA-A1, QA-A2, QA-A3 | Three remote dependencies with different criticality | Per-dependency timeout, circuit breaker, bulkhead and fallback; consistency chosen per operation (§23) |
| QA-P1 + C-4 | Ranked lists over data owned by other services | Local snapshot plus pre-computed memberships (CQRS-lite) (§5, §24) |
| QA-M1, QA-M2 | Rules will change often during the project | Pure rule classes, JSON criteria DSL, scoring-factor strategy, typed config (§8, §25) |

---

## 3. Where it lives

**A new service, `services/engagement-outreach`**, alongside the existing three. Java 25, Spring Boot
4.1.x, PostgreSQL 18, Flyway, same Maven/Spotless/Error Prone setup as `client-management`.
Add it to the root `pom.xml` modules and to the CI path filter.

Why a new service and not a module inside `client-management`: outreach has its own
data, write rate and scheduler, and the repo's rule is one service per bounded context
with its own schema ([`docs/shared-audit-operations.md` §8](../../user-management/audit.md)).

```
services/engagement-outreach/
  src/main/java/com/scrooge/crm/engagementoutreach/
    api/                 controllers, request/response DTOs, problem+json handler
    domain/
      engagement/        EngagementCalculator (pure), EngagementState, Transition
      rules/             ContactRules (pure), RuleViolation
      campaign/          Campaign, CriteriaSpec + CriteriaEvaluator (pure), PriorityScorer (pure)
      attempt/           ContactAttempt, AttemptLoggingService (the write path, §9)
      membership/        MembershipService (recompute per client / per campaign)
      queue/             QueueService
      stats/             CampaignStatsService
      port/              ClientAccessPort, AuthorizationPort, AuditPort, SnapshotSourcePort
    infrastructure/
      persistence/       JPA repositories, native queries
      http/              User/Client Management adapters (machine OAuth)
      audit/             outbox + dispatcher (copy account-mgmt's shape)
      scheduling/        nightly job with Postgres advisory lock
      demo/              DemoSeedLoader (@Profile("demo")), DemoClientAccessAdapter
  src/main/resources/db/migration/outreach/V1__create_outreach_schema.sql
  src/main/resources/seed/outreach-demo.json
```

ArchUnit rules match `client-management`: `api` must not depend on `infrastructure`, and
`domain` must not depend on Spring Web. The **four pure classes** (EngagementCalculator,
ContactRules, CriteriaEvaluator, PriorityScorer) take plain inputs plus a `Clock` and have no
repository access. Most tests target these four.

**Time.** Store everything as `TIMESTAMPTZ` (UTC). Evaluate "today", "month" and "6 months"
in `Asia/Singapore`. Inject `java.time.Clock` everywhere, as the other services already do.

---

## 4. Domain vocabulary

API enums are UPPER_SNAKE (matching `client-management`); the frontend maps them to labels.

| Enum | Values |
|---|---|
| `EngagementState` | `ACTIVE`, `QUIET`, `DORMANT`, `UNREACHABLE`, `CLOSED` |
| `ClosureReason` | `DECEASED`, `ACCOUNT_CLOSED`, `DO_NOT_CONTACT`, `CLIENT_DELETED` |
| `Channel` | `PHONE`, `SMS`, `EMAIL`, `BRANCH` |
| `Direction` | `OUTBOUND` (bank-initiated), `INBOUND` (client-initiated) |
| `Purpose` | `CAMPAIGN` (sales campaign), `RELATIONSHIP` (lifecycle campaign or ad-hoc check-in), `SERVICE` (inbound servicing, no campaign) |
| `Outcome` | `CONNECTED`, `NO_ANSWER`, `CALLBACK_REQUESTED`, `NOT_INTERESTED`, `INTERESTED`, `CONVERTED`, `DO_NOT_CONTACT` |
| `CampaignKind` | `SALES`, `LIFECYCLE` |
| `CampaignStatus` | `DRAFT`, `ACTIVE`, `PAUSED`, `ENDED` |
| `MembershipStatus` | `ELIGIBLE`, `CALLBACK_HELD`, `LIMITED`, `CAPPED`, `CONVERTED`, `DECLINED`, `SUPPRESSED`, `INELIGIBLE`, `CONTROL` (stretch) |
| `PriorityTier` | `HIGH` (≥ 70), `MEDIUM` (45–69), `LOW` (< 45) |

**Reached outcomes** (the client was actually spoken to): `CONNECTED`, `CALLBACK_REQUESTED`,
`NOT_INTERESTED`, `INTERESTED`, `CONVERTED`, `DO_NOT_CONTACT`. Only `NO_ANSWER` is a failure.

**Outcome × channel validity**

| | PHONE | SMS / EMAIL | BRANCH |
|---|---|---|---|
| `NO_ANSWER` | ✔ (counts toward Unreachable) | ✔ (means "no reply"; does **not** count toward Unreachable) | ✘ |
| All other outcomes | ✔ | ✔ | ✔ |
| `INBOUND` direction | ✔ | ✔ | ✔ (typical) |
| `INBOUND` + `NO_ANSWER` | ✘ | ✘ | ✘ |

---

## 5. Data model

One Flyway migration, `V1__create_outreach_schema.sql`. Nothing is hard-deleted.

```sql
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
    watermark         TIMESTAMPTZ,       -- legacy column; full-capture sync uses durable run/cursor state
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
```

**Derived on read, not stored:** the attempt number within a campaign
(`ROW_NUMBER() OVER (PARTITION BY client_id, campaign_id ORDER BY occurred_at)` over OUTBOUND
rows), and whether a callback is overdue (`status = 'OPEN' AND due_at < now`). Both stay
correct after a backdated insert.

---

## 6. Engagement state, derived

```mermaid
stateDiagram-v2
    [*] --> ACTIVE
    ACTIVE --> QUIET: 6 months without activity
    QUIET --> DORMANT: 12 months without activity
    DORMANT --> UNREACHABLE: 3 unanswered PHONE calls since becoming dormant
    QUIET --> ACTIVE: reached or inbound contact
    DORMANT --> ACTIVE: reached or inbound contact
    UNREACHABLE --> ACTIVE: reached or inbound contact
    ACTIVE --> CLOSED: open closure record
    QUIET --> CLOSED
    DORMANT --> CLOSED
    UNREACHABLE --> CLOSED
    CLOSED --> ACTIVE: admin reopen (then re-derived)
```

`EngagementCalculator.derive(snapshot, attempts, openClosure, now, cfg)`:

```text
if openClosure != null                                   -> CLOSED (closure.reason)

reached  = attempts where outcome in REACHED
inbound  = attempts where direction == INBOUND
lastActivity = max(snapshot.relationshipStart,
                   max(reached.occurredAt), max(inbound.occurredAt))
                   // + lastTransactionAt once a Transaction service exists

monthsInactive = whole calendar months between lastActivity and now, in Asia/Singapore
if monthsInactive < cfg.quietAfterMonths   (6)           -> ACTIVE
if monthsInactive < cfg.dormantAfterMonths (12)          -> QUIET

dormantSince = lastActivity + 12 months
failures = count(attempts where outcome == NO_ANSWER
                          and channel == PHONE and direction == OUTBOUND
                          and occurredAt >= dormantSince)
failures >= cfg.unreachableAfterFailures (3) ? UNREACHABLE : DORMANT

cooldownUntil = max(a.occurredAt + cfg.notInterestedCooldownDays for a with outcome NOT_INTERESTED)
```

Also returned: `lastSuccessfulContactAt`, `lastAttemptAt`, `failedAttemptsSinceDormant`
(for the UI). A new client with no history is **ACTIVE** until six months after
`relationshipStart`.

**Bounded inputs.** The pseudocode reads like it scans all history. In practice the
calculator takes an `EngagementFacts` record, filled by indexed aggregate queries on
`ix_attempt_client`, so the cost doesn't grow with a client's age:

| Fact | Query |
|---|---|
| `lastReachedAt`, `lastInboundAt`, `lastAttemptAt` | `MAX(occurred_at)` with the matching filters |
| `failuresSinceDormant` | `COUNT(*)` of OUTBOUND PHONE NO_ANSWER with `occurred_at >= :dormantSince` (computed from the first query) |
| `lastNotInterestedAt` | `MAX(occurred_at)` where outcome = NOT_INTERESTED, within the cooldown window |

`PriorityScorer` and `ContactRules` need detail rows. They load attempts from the **last 24
months** only, which is the longest look-back of any rule (`PRIOR_CONVERSION`), plus
per-campaign rows for active campaigns. Both functions stay pure; only the loader changes.
In the nightly job, the facts for a batch of 200 clients come from one grouped query.

**When it runs:**

- After every logged attempt, for that client, in the same transaction (§9).
- Nightly at 02:00 SGT, for every non-CLOSED client, because ageing alone moves clients from
  ACTIVE to QUIET to DORMANT.
- After a snapshot sync changes a client, and after admin close/reopen.

Whenever the derived `state` differs from the cached row, write an `engagement_transition`
with a reason code. `triggered_by` is the user ID for writes and `system:evaluator` for the
nightly job.

**Known limitation:** with no transaction data, "activity" means contact only. A client who
uses their account every day but is never called will drift to Dormant. The UI should say
"Engagement is based on contact history". Adding `lastTransactionAt` later is a one-line
change to `lastActivity`.

---

## 7. Contact rules (gates)

Gates apply **before** criteria and score. They only restrict **OUTBOUND** contact; inbound
contact is never blocked. All values live in `application.yml` under `outreach.rules.*`.

| Code | Rule | Default | Membership status | `available_from` |
|---|---|---|---|---|
| `CLIENT_NOT_ACTIVE` | Client Management lifecycle ≠ ACTIVE or verification ≠ APPROVED | — | `SUPPRESSED` | — |
| `CLOSED` | Engagement state CLOSED | — | `SUPPRESSED` | — |
| `UNREACHABLE` | Engagement state UNREACHABLE | — | `SUPPRESSED` | — |
| `ALL_CHANNELS_SUPPRESSED` | PHONE, SMS and EMAIL all suppressed | — | `SUPPRESSED` | — |
| `CRITERIA_NOT_MET` | Campaign criteria false (§8.1) | — | `INELIGIBLE` | — |
| `ALREADY_CONVERTED` | CONVERTED in this campaign | — | `CONVERTED` | — |
| `DECLINED` | NOT_INTERESTED in this campaign | permanent for campaign | `DECLINED` | — |
| `CAMPAIGN_CAP` | OUTBOUND attempts in this campaign ≥ `attempt_cap` | 3 | `CAPPED` | — |
| `CALLBACK_PENDING` | An OPEN callback is due in the future | — | `CALLBACK_HELD` | `due_at` |
| `COOLDOWN` | `now < cooldownUntil` | 30 days | `LIMITED` | `cooldownUntil` |
| `ROLLING_LIMIT` | ≥ N OUTBOUND attempts (any campaign, any channel) in last 30 days | 4 | `LIMITED` | oldest-in-window + 30 d |
| `DAILY_LIMIT` | ≥ 1 OUTBOUND attempt today (SGT) for a *different* campaign or with no campaign. Same-campaign follow-ups the same day (Interested, then Converted) are allowed. | 1 | `LIMITED` | tomorrow 00:00 SGT |
| — | (stretch) `hash(clientId, campaignId) < control_share` | 0 | `CONTROL` | — |
| — | none of the above | — | `ELIGIBLE` | — |

The first matching row wins, in table order. **Per-channel suppression** (PHONE only on DNC,
say) does not block membership. The queue item carries `allowedChannels`, and logging on a
suppressed channel is a `CHANNEL_SUPPRESSED` violation, checked only at log time.

`ContactRules.check(client, history, campaign?, channel, at)` is the same pure function the
eligibility engine and the write path both use (§9), so "why isn't this client in my
list?" and "why did my log get a 409?" always give the same answer.

---

## 8. Eligibility and priority (the "simple algorithm")

### 8.1 Campaign criteria DSL

Criteria are stored as JSON: an AND-list of conditions over a **fixed field vocabulary**.
Unknown fields or operators are rejected with `400` and a JSON pointer to the bad
condition. Gender and other protected attributes are not in the vocabulary, so they cannot
be targeted.

```json
{ "all": [
  { "field": "ageYears",          "op": "between",  "value": [25, 65] },
  { "field": "accountTypes",      "op": "includes", "value": "Savings" },
  { "field": "accountTypes",      "op": "excludes", "value": "Business" },
  { "field": "depositBand",       "op": "gte",      "value": "SGD_10K_50K" },
  { "field": "engagementState",   "op": "in",       "value": ["ACTIVE", "QUIET"] },
  { "field": "tenureMonths",      "op": "gte",      "value": 12 },
  { "field": "convertedProducts", "op": "excludes", "value": "FIXED_DEPOSIT" }
]}
```

| Field | Type | Source | Ops |
|---|---|---|---|
| `ageYears` | int | snapshot DOB | `gte lte between` |
| `tenureMonths` | int | `relationship_start` | `gte lte between` |
| `engagementState` | enum | engagement_state | `in notIn` |
| `accountTypes` | set | snapshot | `includes excludes` |
| `activeAccountCount` | int | snapshot | `gte lte` |
| `depositBand` | ordinal: `BELOW_10K < SGD_10K_50K < SGD_50K_PLUS` | `total_initial_deposit` | `gte lte eq` |
| `monthsSinceLastContact` | int | engagement_state | `gte lte` |
| `convertedProducts` | set | CONVERTED attempts × campaign.product | `includes excludes` |

`any` / nested groups are a stretch goal. `CriteriaEvaluator` returns the boolean and, for
the admin preview, which condition removed the most clients.

### 8.2 Seeded campaigns

| Campaign | Kind | Product | Status | Criteria (summary) | Product fit (+10 each) |
|---|---|---|---|---|---|
| 12-month Fixed Deposit Promo | SALES | FIXED_DEPOSIT | ACTIVE, 1 Oct – 31 Dec 2026, cap 3 | age ≥ 25, has Savings, deposit ≥ 10k, state ∈ {ACTIVE, QUIET}, hasn't converted to FD | deposit ≥ 50k; tenure ≥ 36 mo |
| Business Account Cross-sell | SALES | BUSINESS_ACCOUNT | ACTIVE, 15 Sep – 15 Dec 2026, cap 3 | age 25–65, has Checking, lacks Business, tenure ≥ 12 mo | ≥ 2 active accounts |
| Relationship Reactivation | LIFECYCLE | — | ACTIVE, always on, cap 3 | state ∈ {QUIET, DORMANT} | — |
| Savings Booster Q1 | SALES | SAVINGS_ACCOUNT | ENDED, 5 Jan – 31 Mar 2026 | age ≥ 21 | — (history and stats only) |
| Young Savers | SALES | SAVINGS_ACCOUNT | DRAFT | age 21–30, lacks Savings | — (admin preview demo) |

### 8.3 Priority score

`PriorityScorer.score(client, history, campaign, now)` starts from a base of 40 and adds or
subtracts points for each factor that applies. The result is clamped to 0–100. Weights live
in `outreach.scoring.*`; a campaign may override them.

| Code | Applies when | Points | Reason text (example) |
|---|---|---|---|
| `RECENT_INTEREST` | INTERESTED in this campaign within 30 days | +25 | "Said Interested on 2 Oct" |
| `PRIOR_CONVERSION` | CONVERTED in another campaign within 24 months | +15 | "Converted in Savings Booster Q1" |
| `PRODUCT_FIT` | each `product_fit` rule matched (max 2) | +10 each | the rule's label, e.g. "Opened with SGD 50,000+" |
| `RESPONSIVE` | ≥ 3 OUTBOUND PHONE attempts in 12 mo and reach rate ≥ 50% | +10 | "Answered 4 of 6 recent calls" |
| `UNRESPONSIVE` | same base, reach rate < 25% | −10 | "Answered 1 of 5 recent calls" |
| `ENGAGEMENT` (SALES) | ACTIVE +5 · QUIET 0 · DORMANT −5 | ±5 | "Active relationship" |
| `AT_RISK` (LIFECYCLE) | DORMANT +20 · QUIET +10 | +10/+20 | "Dormant for 14 months" |
| `AT_RISK_VALUE` (LIFECYCLE) | deposit ≥ 50k and QUIET/DORMANT | +10 | "High-value client drifting away" |
| `CAMPAIGN_FATIGUE` | per OUTBOUND attempt already in this campaign | −8 each | "Already tried 2 times in this campaign" |
| `RECENT_CONTACT` | any OUTBOUND attempt in the last 7 days | −10 | "Contacted 3 days ago" |

- **Reasons** are the three factors with the largest absolute points (BASE excluded), each
  returned as `{code, text, points}`. The UI shows ↑ for positive points and ↓ for negative.
- **Tier**: HIGH ≥ 70, MEDIUM 45–69, LOW < 45.
- **Tie-break** (deterministic): earlier `last_attempt_at` first, then `client_id`. Reasons
  with equal points follow table order.
- Worked example: Tan Wei Ling on FD. Base 40, prior conversion +15, deposit ≥ 50k +10,
  tenure ≥ 36 mo +10, responsive +10, QUIET 0 = **85, HIGH**. After she says "Interested",
  the score adds +25 (interest) and +5 (now ACTIVE), then subtracts 8 (fatigue) and 10
  (contacted today), giving **97**.
- Worked example: Rajesh Kumar on Reactivation. Base 40, DORMANT +20, two attempts −16 =
  **44, LOW**. He is still ELIGIBLE; the tier only affects his rank.

### 8.4 Many campaigns per client

- **Per-campaign list** (`GET /campaigns/{id}/queue`) shows every client in that campaign,
  ranked by score. Each row also shows `alsoEligibleFor: [{campaignId, name, score}]`.
- **Today queue** (`GET /queue`) shows each client once:

```text
items = []
1. open callbacks for me with due_at <= end of today (SGT)
     rank key (0 if overdue else 1, due_at)                        kind = CALLBACK
2. for each of my clients with >= 1 ELIGIBLE membership and not already in items:
     best = SALES memberships first (a sales call also re-engages the client),
            then by score, then campaign ending soonest
     kind = CAMPAIGN_CALL (SALES) | REACTIVATION (DORMANT) | CHECK_IN (QUIET)
     rank key (2, -score, last_attempt_at asc)
     whyInQueue = "FD Promo · High priority" / "Dormant for 14 months"
     alsoEligibleFor = the client's other ELIGIBLE memberships
sort by rank key, then return the first `limit` items (default 50)
```

The daily limit (§7) keeps the "pick one campaign per call" decision honest. Once the agent
logs any outbound attempt, every other membership for that client becomes LIMITED until
tomorrow.

### 8.5 When memberships are recomputed

| Trigger | Scope | How |
|---|---|---|
| Attempt logged / closure / reopen | that client × all ACTIVE campaigns | synchronous, same transaction |
| Campaign activated or criteria edited | that campaign × all clients | synchronous for MVP sizes (< 5k clients); returns counts |
| Nightly 02:00 SGT (after engagement ageing) | everything ACTIVE | job, guarded by `pg_try_advisory_lock` so only one ECS task runs it |
| Snapshot sync changed a client | that client | in the sync transaction |
| Campaign PAUSED/ENDED | that campaign | memberships kept for stats, excluded from queues |

---

## 9. Logging an attempt (write path)

`POST /api/v1/outreach/clients/{clientId}/attempts`, with an `Idempotency-Key` header
(required; the frontend already has `useIdempotencyKey`).

**Validation (`422` unless noted):**

- `occurredAt` defaults to now. It may be **at most 30 days in the past**
  (`outreach.logging.maxBackdateDays`), not in the future (5 min skew), and not before
  `relationshipStart`.
- Channel × outcome × direction must be valid (§4).
- `purpose = CAMPAIGN` requires a `campaignId` of a SALES campaign that was ACTIVE on
  `occurredAt`'s date and has a membership row for this client. `RELATIONSHIP` may name a
  LIFECYCLE campaign. `SERVICE` must not name a campaign.
- `CALLBACK_REQUESTED` requires `callbackAt > now` and within 30 days.
- `notes` ≤ 2000 chars; `durationSec` 0–14400.

**Rule check.** Rules apply to OUTBOUND attempts only and are always checked **against the
current state, at `now`**. There is no historical replay.

| Attempt | Rules checked |
|---|---|
| `occurredAt` within the last 24 h | All of §7 plus `CHANNEL_SUPPRESSED` |
| Backdated **more than 24 h** | Only the hard blocks below. The limits (`CAMPAIGN_CAP`, `ROLLING_LIMIT`, `DAILY_LIMIT`, `COOLDOWN`, `CALLBACK_PENDING`) are skipped, because a call that already happened days ago can't be prevented, only recorded. |

The audit event and the attempt row still record the backdating (`occurred_at` vs
`recorded_at`, the `backdated` flag in the API and the audit payload). Late logging is
visible in reviews; it just isn't treated as a rule breach.

**Hard blocks (`422`, cannot be acknowledged).** Some contacts must never be recorded as
outbound marketing:

- `CLOSED`: the client has an open closure with `closed_at ≤ occurredAt`. A genuine call
  made *before* the closure can still be logged.
- `CLIENT_NOT_ACTIVE`: the client is not active and verified in Client Management.

Inbound attempts are never blocked. A closed client who walks into a branch can still be
recorded, and that does not reopen them.

**Soft violations (`409`, can be acknowledged)** are everything else in §7 that applies. If
`acknowledgedViolations` doesn't cover every returned code, the request fails with:

```json
{
  "type": "https://scrooge.crm/problems/contact-rule-violation",
  "title": "This contact breaks outreach rules",
  "status": 409,
  "violations": [
    { "code": "DAILY_LIMIT", "message": "Already contacted today at 10:42" },
    { "code": "CHANNEL_SUPPRESSED", "message": "Phone number is on the DNC Registry (voice)" }
  ]
}
```

If the agent resends with `"acknowledgedViolations": ["DAILY_LIMIT", "CHANNEL_SUPPRESSED"]`,
the attempt is stored with `rule_override_codes` and an extra `CONTACT_RULE_OVERRIDDEN`
audit event. Campaign-membership checks (`CAMPAIGN_CAP`, `DECLINED`, `ALREADY_CONVERTED`)
are included in the check, not just the client-level gates.

**Transaction, in order:**

1. Authorize: User Management session check, then the Client Management ownership decision (§11).
2. `SELECT … FROM engagement_state WHERE client_id = ? FOR UPDATE`. This serialises writes
   per client, so two tabs can't both use the last attempt of the cap.
3. If `(recorded_by, idempotency_key)` already exists, return the stored response with `200`.
4. Load history, validate, check rules.
5. Insert `contact_attempt` with `priority_*_at_contact` copied from the current membership.
6. Side effects:
   - `DO_NOT_CONTACT` inserts a `client_closure` (reason DO_NOT_CONTACT).
   - `CALLBACK_REQUESTED` cancels any OPEN callback for the client and inserts a new one.
   - Any other attempt with `occurredAt` ≥ the open callback's creation time marks it DONE
     (`resolved_by_attempt_id`).
7. Re-derive engagement (§6). If it changed, update the cache and insert a transition.
8. Recompute this client's memberships (§8.5) and diff them against the previous ones.
9. Write `domain_event` rows plus one `event_delivery` row per subscriber (§12.1).
10. Commit and return `201` with the effects:

```json
{
  "attempt": { "attemptId": "…", "occurredAt": "2026-10-13T02:14:00Z", "attemptNumberInCampaign": 3, "...": "…" },
  "effects": {
    "stateChange": { "from": "DORMANT", "to": "UNREACHABLE", "reasonCode": "FAILED_CALLS_WHILE_DORMANT",
                     "reasonText": "3 unanswered calls since becoming dormant" },
    "callback": null,
    "closure": null,
    "cooldownUntil": null,
    "membershipChanges": [
      { "campaignId": "…", "campaignName": "Relationship Reactivation", "from": "ELIGIBLE", "to": "SUPPRESSED" }
    ],
    "warnings": []
  },
  "summary": "Rajesh Kumar moved Dormant → Unreachable and was removed from all queues"
}
```

The frontend shows `summary` as the toast and refetches the queue. A backdated attempt whose
date falls before a later reach changes no state, and `effects.stateChange` is `null`.

**Corrections.** Attempts are immutable. A stretch goal is `POST /attempts/{id}/void`, with a
reason, by the recording agent within 24 h. A voided attempt is excluded from derivation
and audited.

---

## 10. API reference

Base path `/api/v1/outreach`. JSON, `application/problem+json` errors, `X-Correlation-ID`
and `X-CRM-User-Initiated` handled as in `client-management`. Lists use the same `page` and
`size` parameters (default 20, max 100) and the same page metadata as `ClientPage`.

### Agent (role `AGENT`, own clients only)

| Method & path | Purpose |
|---|---|
| `GET /me/summary` | Agent home: one card per ACTIVE campaign with `eligible`, `highTier`, `callbacksDueToday`, `contactedThisWeek`, `convertedThisWeek`, plus totals. |
| `GET /queue?kind=&limit=` | Merged Today queue (§8.4). `kind` ∈ CALLBACK, CAMPAIGN_CALL, REACTIVATION, CHECK_IN. |
| `GET /campaigns` | ACTIVE campaigns (and ENDED with `?includeEnded=true`) with my counts. |
| `GET /campaigns/{campaignId}` | Campaign detail, criteria rendered as text, my counts. |
| `GET /campaigns/{campaignId}/queue?status=ELIGIBLE&tier=&page=` | Who to contact for this campaign, ranked. Any `MembershipStatus` filter works (e.g. `LIMITED` shows who becomes callable and when). |
| `GET /clients/{clientId}` | Client outreach profile (below). |
| `GET /clients/{clientId}/attempts?campaignId=&outcome=&channel=&from=&to=&page=` | Detailed attempt history, newest first. |
| `GET /clients/{clientId}/timeline?types=ATTEMPT,TRANSITION,CALLBACK,CLOSURE&page=` | Merged history, newest first. |
| `POST /clients/{clientId}/attempts` | Log an attempt (§9). |
| `DELETE /callbacks/{callbackId}` | Cancel my open callback. |

**Queue item** (shared by `/queue` and `/campaigns/{id}/queue`):

```json
{
  "itemId": "cb-…|m-…",
  "kind": "CAMPAIGN_CALL",
  "client": { "clientId": "…", "displayName": "Tan Wei Ling", "ageBand": "35-39",
              "engagementState": "QUIET", "depositBand": "SGD_50K_PLUS" },
  "campaign": { "campaignId": "…", "name": "12-month Fixed Deposit Promo", "kind": "SALES" },
  "whyInQueue": "FD Promo · High priority",
  "priority": { "score": 85, "tier": "HIGH",
                "reasons": [ { "code": "PRIOR_CONVERSION", "text": "Converted in Savings Booster Q1", "points": 15 },
                             { "code": "PRODUCT_FIT", "text": "Opened with SGD 50,000+", "points": 10 },
                             { "code": "PRODUCT_FIT", "text": "Customer for 9 years", "points": 10 } ] },
  "membershipStatus": "ELIGIBLE",
  "attemptsUsed": 0, "attemptCap": 3,
  "dueAt": null, "overdue": false,
  "allowedChannels": ["PHONE", "SMS", "EMAIL", "BRANCH"],
  "alsoEligibleFor": [ { "campaignId": "…", "name": "Relationship Reactivation", "score": 85 } ],
  "lastAttemptAt": "2026-06-30T06:10:00Z"
}
```

**Client outreach profile** (`GET /clients/{id}`). Contact details such as phone, email and
address come from Client Management's `GET /api/v1/clients/{id}`, and accounts from Account
Management. The page makes these three calls in parallel.

```json
{
  "client": { "clientId": "…", "displayName": "Rajesh Kumar", "ageYears": 47, "ageBand": "45-49",
              "relationshipStart": "2019-03-02", "tenureMonths": 91, "accountTypes": ["Savings"],
              "activeAccountCount": 1, "depositBand": "SGD_10K_50K",
              "clientLifecycle": "ACTIVE", "verificationStatus": "APPROVED", "snapshotSyncedAt": "…" },
  "engagement": { "state": "DORMANT", "stateSince": "2026-08-14T…", "lastActivityAt": "2025-08-14T…",
                  "lastSuccessfulContactAt": "2025-08-14T…", "lastAttemptAt": "2026-10-06T…",
                  "failedAttemptsSinceDormant": 2, "unreachableAfter": 3, "cooldownUntil": null,
                  "closure": null },
  "channels": [ { "channel": "PHONE", "allowed": true }, { "channel": "SMS", "allowed": true },
                { "channel": "EMAIL", "allowed": true }, { "channel": "BRANCH", "allowed": true } ],
  "limits": { "outboundLast30Days": 2, "rollingLimit": 4, "contactedToday": false, "nextAllowedAt": null },
  "openCallback": null,
  "campaigns": [
    { "campaignId": "…", "name": "Relationship Reactivation", "kind": "LIFECYCLE", "status": "ELIGIBLE",
      "statusReason": null, "availableFrom": null, "attemptsUsed": 2, "attemptCap": 3,
      "priority": { "score": 44, "tier": "LOW", "reasons": [ … ] } }
  ],
  "nextBestAction": { "kind": "REACTIVATION", "campaignId": "…", "why": "Dormant for 14 months" }
}
```

**Attempt** (list item):

```json
{ "attemptId": "…", "occurredAt": "…", "recordedAt": "…", "agentId": "…",
  "direction": "OUTBOUND", "channel": "PHONE", "purpose": "RELATIONSHIP",
  "campaign": { "campaignId": "…", "name": "Relationship Reactivation" }, "attemptNumberInCampaign": 2,
  "outcome": "NO_ANSWER", "durationSec": null, "notes": "Rang out, no voicemail",
  "callbackAt": null, "priorityAtContact": { "score": 52, "tier": "MEDIUM" },
  "ruleOverrides": [], "backdated": false }
```

`backdated` is true when `recordedAt − occurredAt > 1 h`, so history shows "logged later".

**Log request:**

```json
{ "direction": "OUTBOUND", "channel": "PHONE", "purpose": "CAMPAIGN", "campaignId": "…",
  "outcome": "CALLBACK_REQUESTED", "callbackAt": "2026-10-16T10:00:00Z",
  "occurredAt": "2026-10-13T01:40:00Z", "durationSec": 250, "notes": "Call back Friday morning",
  "acknowledgedViolations": [] }
```

### Admin (role `ADMIN` or `ROOT_ADMIN`)

Admins work with campaigns and aggregates. They never see client lists, which keeps the
existing rule that client work is `AGENT`-only.

| Method & path | Purpose |
|---|---|
| `POST /campaigns` | Create (status DRAFT). Validates criteria/product-fit DSL. |
| `PUT /campaigns/{id}` | Edit (optimistic lock via `recordVersion`). Criteria of an ACTIVE campaign can be edited; this triggers recompute. |
| `POST /campaigns/{id}/activate` · `/pause` · `/end` | Status changes. Activate triggers recompute and returns counts. |
| `POST /campaigns/preview` | Dry run of a criteria body. Returns `{ matching, byState, byAgent, byTier, topExcludingCondition }`. Counts only. |
| `GET /campaigns/{id}/stats?from=&to=` | §14. |
| `POST /clients/{clientId}/closures` | Close with reason DECEASED / ACCOUNT_CLOSED (agents use the DO_NOT_CONTACT outcome instead). |
| `POST /clients/{clientId}/closures/{closureId}/reopen` | Reopen with a required reason. DO_NOT_CONTACT reopen requires the note to reference the client's consent. Audited. |

Admin close/reopen takes a `clientId` the admin got from an agent's request. Whether admins
may do this at all is open question Q5.

---

## 11. Authorization and integration with existing services

### 11.1 Every request

The original authorization design is summarized below. For current scope names, caller
registrations and service dependencies, use the [infrastructure handoff](checkpoint-4-infrastructure-handoff.md).

1. Validate the Cognito access token (`token_use=access`, allowed app client) and scope:
   `outreach/read` for GETs, `outreach/write` for mutations.
2. `POST {UM}/internal/v1/authorization-checks` with a machine token and the token's `sub`,
   `origin_jti` and `auth_time`. This returns the CRM user ID and role. Fail closed, and
   never cache a positive answer.
3. Check the role for the endpoint (§10).

### 11.2 Client ownership

- **Writes on one client** (log attempt, cancel callback): call Client Management
  `POST /internal/v1/client-access-decisions` with a new action, **`RECORD_OUTREACH`**. This
  is an additive action implemented in checkpoint 1; existing callers retain their original actions.
- **Reads and lists**: check `client_profile_snapshot.owning_agent_id = caller`. A per-row
  HTTP call is not feasible for ranked lists. Reassignment therefore takes effect after the
  next successful publication (15 min plus capture/transfer/refresh/publication time normally;
  failures can extend to the one-hour source-age read cutoff). See ADR 0002.
- In the `demo` profile, `DemoClientAccessAdapter` answers from the snapshot table, so no
  Client Management is needed.

### 11.3 Snapshot sync (approved checkpoint 2 contract)

The [accepted contract](checkpoint-2-contract.md) and [revised ADR 0002](../adr/0002-local-client-snapshot.md)
replace the former incremental/two-service design. Client Management owns clients/accounts/
transactions and exports minimal immutable full snapshots from its own storage, behind exact
machine routes and `client-management/outreach-facts.read`. Outreach polls full captures every
15 minutes and publishes only complete validated generations. No cross-service database reads.

The account count includes all non-deleted accounts for the matching client/entity regardless of
status. Original non-deleted SGD deposits, including zero, determine deposit aggregates. Missing
or one-hour-old published facts fail closed for client-dependent APIs, including count-returning
campaign pause/end. Source export expires after 24 hours; permanent compact receipts keep expired
keys returning 410 after cleanup. Full details and required acceptance cases are in the contract.

### 11.4 Service changes and current boundary

Checkpoint 1 application registration, RECORD_OUTREACH and durable audit delivery are locally
verified and accepted. Checkpoint 2 contract is approved. Checkpoint 3 Stage A implements the
Client Management source only. Outreach synchronization, campaign entity alignment and freshness
checks remain later-stage work. No standalone Account service changes are required. Frontend
routing already proxies outreach. Infrastructure and real Cognito/shared-dev acceptance are
pending; local source tests do not prove deployed end-to-end behavior.

---

## 12. Audit

Use the outbox pattern from account-mgmt: write rows in the business transaction, then a
dispatcher posts them to `POST {UM}/internal/v1/audit-events` with an encrypted payload. Do
not create a separate audit table.

| Action | When | Payload (encrypted) |
|---|---|---|
| `OUTREACH_ATTEMPT_LOGGED` | every attempt | channel, direction, purpose, campaign, outcome, occurredAt, backdated flag |
| `CONTACT_RULE_OVERRIDDEN` | attempt stored with overrides | violation codes |
| `ENGAGEMENT_STATE_CHANGED` | every transition incl. nightly | from, to, reason code |
| `CLIENT_OUTREACH_CLOSED` / `CLIENT_OUTREACH_REOPENED` | closure rows | reason, actor |
| `CAMPAIGN_CREATED` / `CAMPAIGN_UPDATED` / `CAMPAIGN_STATUS_CHANGED` | admin | before/after of changed fields |

Reads are not audited. Client Management already audits profile reads.

### 12.1 Domain events (publish-subscribe through the same outbox)

The outbox is generalised from "audit rows" to **domain events with subscribers**. Each
committed business change writes one event row. A dispatcher then fans it out to every
subscriber registered for that event type, tracking delivery per `(event, subscriber)`:

| Event | Published when | Subscribers (MVP) | Possible later subscribers |
|---|---|---|---|
| `AttemptLogged` | §9 commit | Shared audit (UM) | Notifications, reporting warehouse |
| `EngagementStateChanged` | any transition | Shared audit (UM) | Client Management "relationship health" badge |
| `ClientOutreachClosed` / `Reopened` | closure changes | Shared audit (UM) | Marketing systems' suppression lists |
| `CampaignChanged` | admin writes | Shared audit (UM) | — |

- **Mechanics.** The event table holds an envelope: `eventId`, `type`, `version`,
  `occurredAt`, `correlationId`, `actorId`, `clientId` and the payload, encrypted for the
  audit subscriber. A `delivery` table holds one row per subscriber with its own `state`,
  `attempts` and `available_at`. The audit mapping above becomes the first subscriber's
  translator.
- **Delivery.** Guaranteed delivery, at least once. `eventId` lets subscribers
  de-duplicate. A per-subscriber FAILED state works as a dead-letter channel, with redrive.
  Ordering is per client, by `occurredAt` then `eventId`.
- **Why now, with only one subscriber?** It makes the integration publish-subscribe rather
  than point-to-point at almost no extra cost. A new consumer is a configuration line, not
  a change to the write path. A broker such as SQS or SNS can replace the polling
  dispatcher later without touching the domain.

---

## 13. Dummy data

### 13.1 Principles

- **Seed facts only:** snapshots, attempts, closures, suppressions, callbacks, campaigns.
  States, memberships and scores are always computed by the engine on load.
- **Deterministic:** the fixture is committed. It is regenerated by
  `scripts/generate-outreach-seed.py` with a fixed RNG seed, so reviewers see a diff.
- **Time-shifted:** the fixture has an `"anchor": "2026-10-13"`. The loader shifts every date
  by (today − anchor) days, so the demo looks the same whatever day it runs.
- **Demo profile only:** `DemoSeedLoader` is `@Profile("demo")`. It refuses to start if
  `prod` is also active. It is idempotent (upserts by fixed UUID) and `POST /internal/v1/demo/reset`
  (demo profile only) truncates and reloads it, replacing the frontend's "refresh to reset".
- **The seed obeys the rules:** no seeded outbound attempt may break §7 at its own time. A
  test enforces this.
- **Outcomes never depend on the score.** The generator draws each outcome from client
  attributes only (§13.6). Scores are computed later, by the real engine. Otherwise the tier
  chart would only show the bias we put in.

### 13.2 Volume and mix

- **3 agents**, with IDs equal to the frontend mock users. Maya Lim is the demo agent with 30
  clients; the other two have 15 each.
- **60 clients.** Maya's 30 derive to: 14 ACTIVE, 7 QUIET, 4 DORMANT, 2 UNREACHABLE,
  2 CLOSED (1 DECEASED, 1 DO_NOT_CONTACT), plus 1 client still pending verification in Client
  Management (SUPPRESSED everywhere).
- **About 450 attempts over 18 months**, during SGT business hours (Mon–Sat 09:00–20:00).
  Phone outcome mix: No Answer 45%, Connected 22%, Callback 8%, Not Interested 11%,
  Interested 8%, Converted 5%, Do Not Contact 1%. SMS/Email are 15% of outbound; inbound
  Branch visits are 5% of all attempts.
- **Savings Booster Q1 (ended)** gets about 120 attempts. Their outcomes come from the
  outcome model in §13.6, which never sees the score.
  `priority_*_at_contact` is filled in **afterwards**, by running the real `PriorityScorer`
  on each client's history as it stood at that attempt. The tier chart then shows whatever
  relationship actually emerges, possibly a weak one.

### 13.3 Story clients (fixed UUIDs, all owned by Maya)

| Client | Facts seeded | Derives to | Demo use |
|---|---|---|---|
| **Tan Wei Ling** | Converted in Savings Booster Q1 (Feb 2026); nothing since; deposit 50k+; answered 4 of 6 calls | QUIET; FD HIGH 85; also in Reactivation (Today shows FD) | Log Interested, then Converted. She becomes ACTIVE, FD shows CONVERTED and Reactivation INELIGIBLE. |
| **Rajesh Kumar** | Last reached Aug 2025; 2 phone No Answers since Aug 2026 (last one 7 days ago) | DORMANT, 2/3 failures; Reactivation ELIGIBLE (LOW 44) | Third No Answer makes him UNREACHABLE and drops him from all queues. |
| **Ahmad Fadzil** | Active, eligible for FD and Business | ACTIVE | Log Do Not Contact: he becomes CLOSED and disappears; the profile shows a closure banner. |
| **Siti Aminah** | Callback requested for yesterday 18:00 | CALLBACK overdue | Top of the Today queue, in red. |
| **Marcus Lim** | Callback due today 16:00 | CALLBACK due | Second in the queue. |
| **Vincent Teo** | Deposit 50k+, last reached 14 months ago | DORMANT; Reactivation HIGH via AT_RISK_VALUE | "High-value client drifting away". |
| **Nurul Huda** | PHONE on DNC registry | ACTIVE; `allowedChannels` without PHONE | Logging a phone call gives `409 CHANNEL_SUPPRESSED`. |
| **Daniel Koh** | Not Interested in FD 10 days ago | FD DECLINED; LIMITED until +20 days | Shows the cooldown in the profile. |
| **Grace Lim** | 3 Business cross-sell attempts | Business CAPPED; FD ELIGIBLE | Shows a cap in one campaign while another stays open. |
| **Hafiz Rahman** | Dormant + 3 failed calls | UNREACHABLE | Never in queues. An inbound Branch visit logged live brings him back to ACTIVE. |
| **Lim Boon Huat** | Closure DECEASED (admin) | CLOSED | Must never appear anywhere. |
| **Farah Ismail** | Closure DO_NOT_CONTACT | CLOSED | Same. |

### 13.4 Same clients in Client Management

The client page also needs the profile from Client Management. Options, in order of
preference:

1. A `db/demo` Flyway location in client-management (enabled only by its `local`/`demo`
   profile) inserting the same 60 clients with the same UUIDs. Generate it from the same
   fixture.
2. The frontend's mock mode for client-management reads the same fixture.

Either way, **one fixture file is the source of truth for both services and the frontend
mock**.

### 13.5 Fixture shape

```json
{
  "anchor": "2026-10-13",
  "agents":   [ { "agentId": "…", "name": "Maya Lim" } ],
  "clients":  [ { "clientId": "…", "owningAgentId": "…", "displayName": "Tan Wei Ling", "dateOfBirth": "1988-05-14",
                  "relationshipStart": "2017-02-01", "clientLifecycle": "ACTIVE", "verificationStatus": "APPROVED",
                  "accountTypes": ["Savings"], "activeAccountCount": 1, "totalInitialDeposit": 62000,
                  "story": "tan-wei-ling" } ],
  "campaigns": [ { "campaignId": "…", "name": "…", "kind": "SALES", "product": "FIXED_DEPOSIT", "status": "ACTIVE",
                   "startDate": "…", "endDate": "…", "attemptCap": 3, "criteria": { "all": [ … ] }, "productFit": [ … ] } ],
  "attempts": [ { "attemptId": "…", "clientId": "…", "agentId": "…", "campaignId": "…", "direction": "OUTBOUND",
                  "channel": "PHONE", "purpose": "CAMPAIGN", "outcome": "CONVERTED", "occurredAt": "2026-02-11T03:20:00Z",
                  "durationSec": 310, "notes": "…" } ],
  "closures": [ … ], "suppressions": [ … ], "callbacks": [ … ],
  "expectations": [ { "story": "rajesh-kumar", "state": "DORMANT", "failedAttemptsSinceDormant": 2,
                      "memberships": { "Relationship Reactivation": "ELIGIBLE" } } ]
}
```

`expectations` is what `DemoSeedTest` asserts after loading.

### 13.6 Outcome model for generated attempts

Story clients (§13.3) are scripted by hand. Every other generated attempt draws its outcome
in two steps, using only client attributes and the history generated so far. **The
generator never imports or computes the priority score.**

**Step 1: was the client reached?** Each client gets a hidden *answer propensity*, drawn
once:

```text
propensity = clamp(Uniform(0.15, 0.75) − 0.15·[engagement drifting: QUIET/DORMANT target] , 0.05, 0.9)
P(reached | PHONE) = propensity      P(reached | SMS/EMAIL) = 0.6·propensity
```

**Step 2: if reached, what happened?** A conversion propensity on the log-odds scale:

```text
z = −2.6
    + 0.9·[total deposit ≥ 50k]  + 0.4·[10k ≤ deposit < 50k]
    + 1.1·[converted in an earlier campaign]
    + 0.3·[tenure ≥ 36 months]
    − 0.35·(attempts already made in this campaign)
    + 0.5·[age 30–49]                       ← hidden: no scoring factor uses age
    + Normal(0, 0.6) per client             ← hidden: unobserved taste
p = 1 / (1 + e^−z)
CONVERTED with p · 0.45, INTERESTED with p · 0.55,
otherwise NOT_INTERESTED 35% / CALLBACK_REQUESTED 20% / CONNECTED 44% / DO_NOT_CONTACT 1%
```

- The drivers partly overlap the scoring factors (deposit, prior conversion, fatigue) and
  partly don't (age, the per-client noise, the true rather than observed answer
  propensity). So the ranking can be right in direction but imperfect, like a real
  heuristic. Nothing guarantees a strong tier split.
- The generator calibrates only the intercept (−2.6) so the overall mix lands near §13.2's
  percentages. It never tunes anything against tiers.
- The coefficients are documented in the generator script and in the report as
  **assumptions about synthetic clients**, not findings.
- The fixture therefore contains **no** `priorityAtContact` values. The Java loader fills
  them by replaying history through `PriorityScorer`. `DemoSeedTest` asserts the fixture
  has none, so nobody can hand-tune them later.

---

## 14. Metrics and dashboards

`GET /campaigns/{id}/stats`. Admins see all agents; agents get the same shape through
`/me/summary`, filtered to themselves.

| Metric | Definition |
|---|---|
| `targeted` | memberships with `first_eligible_at` set |
| `eligibleNow` | memberships with status ELIGIBLE |
| `contacted` | distinct clients with ≥ 1 OUTBOUND attempt in campaign |
| `reached` / `contactRate` | distinct clients with a reached outcome / `contacted` |
| `conversions` / `conversionRate` | distinct CONVERTED clients / `contacted` |
| `avgAttemptsPerConversion` | OUTBOUND attempts up to and including conversion, averaged over converters |
| `byTier[]` | contacted, converted, conversionRate grouped by `priority_tier_at_contact` of the client's first attempt. **This replaces the gains chart.** |
| `byAgent[]`, `byChannel[]`, `byAgeBand[]` | same three numbers; age band is for the fairness check |
| `limits` | counts of CAPPED, LIMITED, DECLINED, SUPPRESSED memberships |
| `ruleOverrides` | attempts with acknowledged soft violations, by code |
| `blockedClosedContacts` | `422 CLOSED` refusals: how often agents tried to contact closed clients. **Attempts stored against a Closed client after its closure must be 0** (compliance KPI, checked by query, enforced by the hard block). |
| `funnel` | targeted → contacted → reached → interested → converted |

All are SQL aggregates over `contact_attempt` and `campaign_membership`; no pre-aggregation is
needed at MVP sizes. Headline template for the demo: *"HIGH-priority clients converted at X% vs Y% for LOW
(Z×)"*. The numbers come from the data, are never hard-coded, and are reported even if the
split is weak. A weak split is a finding about the heuristic, not a bug.

---

## 15. Testing

| Layer | What | Tooling |
|---|---|---|
| Pure domain | EngagementCalculator, ContactRules, CriteriaEvaluator, PriorityScorer: table-driven cases for every row of §6/§7/§8, including backdating (a NO_ANSWER before a later reach changes nothing), SGT month boundaries, and threshold edges (exactly 6 months) | JUnit 5, fixed `Clock` |
| Write path | idempotent replay returns the same body; concurrent logs on one client can't exceed the cap (two threads, one succeeds); 409 then acknowledged resend; DNC creates a closure; callback lifecycle | Testcontainers PostgreSQL |
| Seed | `DemoSeedTest`: load the fixture, run the engine, assert `expectations`; assert no unflagged seeded attempt breaks §7 | Testcontainers |
| Demo scenario | `DemoScenarioIT` drives the API through the five demo moments (queue → Tan Interested/Converted → Rajesh third No Answer → Ahmad DNC → stats) and asserts the effects and queue contents | MockMvc + Testcontainers |
| Contract | OpenAPI 3.1 file in `openapi/outreach-v1.yaml`, validated and diffed in CI like `client-contract` | existing CI job pattern |
| Architecture | ArchUnit rules from client-management | ArchUnit |
| Security | 401 without token, 403 for ADMIN on agent endpoints and AGENT on admin endpoints, 404 for another agent's client (no existence leak; audited as DENIED), fail-closed when UM is down; body `agentId`/`priority` ignored; demo endpoints absent outside `demo` profile; no stack traces in problem bodies (QA-S1, QA-S2) | MockMvc |
| Compliance invariant | After every `DemoScenarioIT` step and over the full seed: no CLOSED/UNREACHABLE client in any queue or ELIGIBLE membership (QA-S3) | Testcontainers |
| Resilience | Each HTTP adapter against a stubbed server: timeout fires at budget, breaker opens after threshold and half-opens, bulkhead rejects overflow, fallback is used only where §23 allows; outbox backs off and drains after outage (QA-A1–A3) | `MockRestServiceServer` / stub HTTP server, fixed `Clock` |
| Concurrency and idempotency | Two parallel logs on the last cap slot → exactly one 201; same `Idempotency-Key` replayed → same body, one row; outbound log on a Closed client → `422` even with `acknowledgedViolations`; same call dated before `closed_at` → `201`; attempt backdated 3 days past the cap → `201`, no 409, `backdated: true` (QA-A4, QA-S3) | Testcontainers, two threads |
| Scheduler failover | Kill the job mid-run (interrupt the thread), start a second runner: it takes the advisory lock, resumes from `last_client_id`, and the final state equals a clean run (QA-A5) | Testcontainers |
| Load | `OutreachLoadIT`, opt-in like client-management's `BackendLoadIT`: QA-P1 mix at 100 req/s for 120 s, plus the nightly job during load (QA-P2). Separate stress run ramps 100 → 400 req/s to find the knee. | Testcontainers, `-Dload.enabled=true` |

---

## 16. Build plan

Each phase is one PR and leaves the service demoable.

| Phase | Deliverable | Done when |
|---|---|---|
| **P0 Skeleton** | Service module, Flyway V1, `demo` profile, security with a demo authorization adapter, liveness/readiness health, problem+json handler, correlation-ID filter, CI job (§25), Dockerfile | `mvn verify` green in CI; `/actuator/health/readiness` up |
| **P1 Seed + reads** | Fixture + generator, DemoSeedLoader, EngagementCalculator, `GET /clients/{id}`, `/attempts`, `/timeline`, demo reset | `DemoSeedTest` passes; the frontend client page renders from real endpoints |
| **P2 Log attempts** | ContactRules, write path (§9), callbacks, closures, transitions, effects response | Rajesh and Ahmad demo moments pass in `DemoScenarioIT` |
| **P3 Campaigns + eligibility** | CriteriaEvaluator, PriorityScorer, memberships, recompute triggers, `/campaigns`, `/campaigns/{id}/queue`, `/queue`, `/me/summary`, nightly job | The Tan moment passes; one client shows in 2 campaigns but once in Today |
| **P4 Admin + stats + performance** | Campaign CRUD/activate/preview, stats, admin closures/reopen, campaign cache, attempt rate limit, `OutreachLoadIT` | Full `DemoScenarioIT` passes; tier headline computed; QA-P1/P2 measured and recorded |
| **P5 Real integration + resilience** | UM authorization + audit adapters, client access decision, snapshot sync (needs §11.4), each wrapped in the §23 resilience policies; scheduler failover | Runs in gateway mode against the other three services; resilience and failover tests pass (QA-A1–A5) |
| **— CUT LINE —** | **Committed scope is P0–P5. Nothing below this line is built unless P0–P5 are done and demo-tested.** | |
| Stretch | Control group, observed gains curve, attempt void, best time to call (reach rate by weekday × hour bucket, a statistic not a model), birthday tasks from DOB, `any` criteria groups, the `ClientUpdated`/`ClientDeleted` event subscription from Client Management (§11.3, §22) | — |

P1–P4 don't depend on any other team. P5 is the only phase that does.

**If the schedule slips, de-scope inside P0–P5 in this order.** Items higher in the list go first:

1. P5 snapshot sync. Keep the seeded snapshot; ownership falls back to the demo adapter.
2. P5 scheduler failover test. Keep the advisory lock itself.
3. P4 stress run. Keep the load run, because QA-P1 needs evidence.
4. P4 admin closures/reopen. Agents' Do Not Contact still closes clients.
5. P4 admin preview.

**Never de-scope** P0–P3, the P5 UM authorization adapter with its fail-closed policy, or
the audit outbox. They carry the four required capabilities and the security and
compliance ASRs.

---

## 17. Frontend contract mapping

What changes for the rebuilt frontend versus `frontend/src/lifecycleTypes.ts`:

| Today (mock) | API | Note |
|---|---|---|
| `Client.id` `"CLI-SG-92841"` | `clientId` UUID | Same ID as Client Management |
| `'Active' \| 'Quiet' …` | `ACTIVE \| QUIET …` | Map to labels in one place |
| `Interaction` | `ContactAttempt` + `direction` | `attemptNumber` → `attemptNumberInCampaign` (derived) |
| `Score.probability` 0..1, `modelVersion`, `estimated` | `priority.score` 0..100, `tier`, `reasons[].points` | Never show "%"; show score/tier |
| `QueueItem.kind` 6 values | `CALLBACK \| CAMPAIGN_CALL \| REACTIVATION \| CHECK_IN` | Birthday/Anniversary are stretch |
| `Client.failedContactCount` | `engagement.failedAttemptsSinceDormant` | Only meaningful when DORMANT |
| `Client.inactivitySince` | `engagement.lastActivityAt` | |
| `Client.initialDepositBand` labels | `depositBand` enum | |
| `CampaignStats.gains` | `byTier[]`, `funnel` | Gains chart removed |
| `recordInteraction` returns `{interaction, transition, summary}` | `{attempt, effects, summary}` | `summary` is toast-ready |
| `getOutreachBlock(clientId)` string | `profile.campaigns[].status/statusReason`, `limits`, `channels` | Structured |
| — | `409 contact-rule-violation` | New confirm dialog: list violations, resend with acknowledgment |
| — | `occurredAt` field in the log form | Date-time picker, default now, min −30 days |

---

## 18. Decisions and open questions

Decided 2026-10-13. Each decision with real trade-offs has an ADR in
[`adr/`](../adr).

| # | Question | Decision |
|---|---|---|
| Q1 | New `outreach` service or a module in client-management? | **New service** (§3). |
| Q2 | Cooldown after Not Interested | **30 days global** plus campaign-scoped DECLINED. |
| Q3 | Daily limit of 1 outbound attempt per client across campaigns | **Keep**, configurable. Same-campaign follow-ups are exempt (§7). |
| Q5 | May admins close/reopen a specific client? | **Yes, closures only**, with a reason, audited; no client lists for admins. |
| Q6 | Engagement based on contact history only until a Transaction service exists | **Accepted**; the UI says so. |
| Q7 | Control group for the demo | **No**; stretch. |
| Q8 | Contacting a Closed client: overridable or hard block? | **Hard block** (`422`); other rules stay soft (§9, ADR 0005). |
| Q9 | Backdated attempts: replay rules at `occurredAt`? | **No.** Check against now; skip limits when backdated > 24 h (§9). |
| Q10 | How is the seed's tier chart kept honest? | **Outcomes from client attributes only**; scores computed afterwards (§13.6). |
| Q11 | Point-to-point audit call or pub/sub? | **Pub/sub through the outbox**; audit is the first subscriber (§12.1). |

**Still open:**

| # | Question | Needed by |
|---|---|---|
| Q4 | Who owns the User/Client Management integration changes and rollout? | P5. Agree owners before P3 ends. |

---

## 19. Out of scope

- Any ML model, training pipeline, or the UCI dataset.
- Automatically dialling or sending SMS/email; agents log what they did.
- Real DNC Registry lookups; `channel_suppression` is seeded or set manually.
- Transaction data (no Transaction service exists in this checkout).
- Choosing which product to offer a client (multi-product recommendation).
- Uplift modelling and estate handling for deceased clients.
- Cloud and AWS deployment design (VPC, subnets, security groups, load balancer, autoscaling,
  IaC). Part B lists only what the service assumes about its runtime.

---

# Part B — Architecture rationale (CS301)

Each section names the quality attribute, the tactics chosen, the alternatives rejected,
and the trade-off accepted. Lecture references use the course's deck IDs (W1-ARCH …
W9-DEL).

## 20. Architecture views

### 20.1 Style, layers and tiers (W2-ARCH)

- **Between services:** client/server microservices. Each service owns its schema and is
  reached only through its API (C-4).
- **Inside the service:** a **closed layered** (hexagonal) structure, enforced by ArchUnit:

```text
api            controllers, DTOs, problem+json         → may call domain only
domain         pure rules + application services        → depends on nothing outside domain
  port         interfaces the domain needs (ClientAccessPort, AuthorizationPort, AuditPort, SnapshotSourcePort, Clock)
infrastructure JPA, HTTP adapters, outbox, scheduler    → implements ports; never called by api
```

- **Tiers** (physical, not logical): presentation tier (React SPA in the browser),
  application tier (N identical stateless outreach replicas), data tier (one PostgreSQL
  database owned by outreach). Logical layers ≠ physical tiers: all four layers above run in
  the application tier.

### 20.2 Component view

```mermaid
flowchart LR
    SPA["Browser SPA<br/>(React)"] -- "HTTPS REST /api/v1/outreach" --> OUT
    subgraph OUT["Outreach service (stateless replicas)"]
        API[api] --> DOM[domain + rules]
        DOM --> PORTS[ports]
        INFRA[infrastructure adapters] -. implements .-> PORTS
        SCHED[scheduler: nightly evaluation, snapshot sync] --> DOM
        OBX[audit outbox dispatcher] --> INFRA
    end
    INFRA -- "SQL" --> DB[(Outreach PostgreSQL)]
    INFRA -- "sync REST: authorization-checks (every request)" --> UM[User Management]
    INFRA -- "async via outbox: audit-events" --> UM
    INFRA -- "sync REST: client-access-decisions (writes)" --> CM[Client Management]
    INFRA -- "polling: immutable full client/account facts" --> CM
```

### 20.2a Logical deployment view (zones, tiers, protocols)

This view is vendor-neutral. It states the zones and trust boundaries the service
**assumes**; mapping them onto a cloud provider is the platform team's job (§19).

```mermaid
flowchart LR
    subgraph Z0["Untrusted zone"]
        B["Agent / admin browser"]
    end
    subgraph Z1["Edge zone"]
        GW["Reverse proxy / API gateway<br/>TLS termination, routes /api/v1/outreach"]
    end
    subgraph Z2["Private application zone"]
        O1["Outreach replica 1<br/>:8080"]
        O2["Outreach replica 2<br/>:8080"]
        UM["User Management"]
        CM["Client Management"]
    end
    subgraph Z3["Private data zone"]
        PG[("Outreach PostgreSQL<br/>:5432")]
    end
    IDP["Identity provider<br/>(Cognito, JWKS)"]

    B -- "HTTPS 443" --> GW
    GW -- "HTTPS, health-checked, round-robin" --> O1
    GW -- "HTTPS, health-checked, round-robin" --> O2
    O1 & O2 -- "machine token; internal transport pending owner decision" --> UM
    O1 & O2 -- "machine token; internal transport pending owner decision" --> CM
    O1 & O2 -- "TLS 5432, app role (DML only)" --> PG
    O1 & O2 -. "HTTPS: fetch signing keys (cached)" .-> IDP
    B -. "HTTPS: sign-in, tokens" .-> IDP
```

| Boundary | Allowed traffic | Everything else |
|---|---|---|
| Untrusted → edge | HTTPS 443 only | denied |
| Edge → application | only to the outreach replicas' app port | denied; replicas are not directly reachable from the untrusted zone |
| Application → data | only outreach replicas to the outreach database on 5432 | denied; no other service can reach this database (C-4) |
| Application ↔ application | service-to-service HTTPS with machine tokens; each call is authorised (zero trust) | network location alone grants nothing |

### 20.3 Sequence: log an attempt (the critical write path)

```mermaid
sequenceDiagram
    actor Agent
    participant SPA as Browser SPA
    participant API as Outreach API
    participant UM as User Management
    participant CM as Client Management
    participant DB as Outreach DB
    participant D as Outbox dispatcher

    Agent->>SPA: Record "No Answer" for Rajesh
    SPA->>API: POST /clients/{id}/attempts (Bearer, Idempotency-Key, X-Correlation-ID)
    API->>API: Validate JWT + scope outreach/write
    API->>UM: POST /internal/v1/authorization-checks (machine token, 250 ms timeout)
    UM-->>API: allowed, userId, role=AGENT
    API->>CM: POST /internal/v1/client-access-decisions RECORD_OUTREACH (250 ms)
    CM-->>API: allowed
    API->>DB: BEGIN; SELECT engagement_state FOR UPDATE
    API->>DB: idempotency lookup (miss)
    API->>DB: load history; ContactRules.check → no violations
    API->>DB: INSERT contact_attempt; resolve callback
    API->>DB: derive state DORMANT→UNREACHABLE; INSERT transition
    API->>DB: recompute memberships → SUPPRESSED
    API->>DB: INSERT domain_event + event_delivery rows; COMMIT
    API-->>SPA: 201 {attempt, effects, summary}
    SPA-->>Agent: Toast "Rajesh Kumar moved Dormant → Unreachable…"
    Note over D,UM: Asynchronous, after commit
    D->>DB: claim PENDING deliveries (SHARED_AUDIT, FOR UPDATE SKIP LOCKED)
    D->>UM: POST /internal/v1/audit-events (encrypted, eventId as idempotency key)
    UM-->>D: 201 / 409 duplicate (both mean delivered)
    D->>DB: mark DELIVERED
```

Failure branches: UM or CM timeout or open circuit gives `503` before the transaction
starts, so nothing is written (fail closed). A rule violation gives `409` before the insert.
An idempotency hit returns the stored `200` body.

### 20.4 Sequence: open a campaign list (the critical read path)

```mermaid
sequenceDiagram
    actor Agent
    participant SPA as Browser SPA
    participant API as Outreach API
    participant UM as User Management
    participant DB as Outreach DB

    Agent->>SPA: Open "12-month FD Promo"
    SPA->>API: GET /campaigns/{id}/queue?status=ELIGIBLE&page=0
    API->>UM: authorization-checks (250 ms)
    UM-->>API: allowed, AGENT
    API->>DB: SELECT … FROM campaign_membership m JOIN client_profile_snapshot s<br/>WHERE m.owning_agent_id = :me AND m.campaign_id = :id AND m.status = 'ELIGIBLE'<br/>ORDER BY m.priority_score DESC LIMIT 20 (index ix_membership_queue)
    DB-->>API: 20 rows (scores and reasons pre-computed)
    API-->>SPA: 200 page
```

No live client-facts call to Client Management is on the read path; source-age guards still apply. That is the point
of the snapshot and the membership read model (§24).

### 20.5 Sequence: nightly evaluation (timer actor)

```mermaid
sequenceDiagram
    actor Timer as Scheduler (every replica, 02:00 SGT)
    participant R1 as Replica 1
    participant R2 as Replica 2
    participant DB as Outreach DB

    Timer->>R1: trigger
    Timer->>R2: trigger
    R1->>DB: pg_try_advisory_lock(NIGHTLY) → true
    R2->>DB: pg_try_advisory_lock(NIGHTLY) → false (skip)
    R1->>DB: INSERT scheduled_job_run RUNNING
    loop batches of 200 clients ordered by client_id
        R1->>DB: BEGIN; load batch + histories (2 queries); derive states; recompute memberships; write transitions; update last_client_id + heartbeat; COMMIT
    end
    R1->>DB: status SUCCEEDED; release lock
```

If R1 dies, its DB session ends and Postgres releases the advisory lock. The next trigger
(a 5-minute catch-up tick until 06:00 SGT) lets any replica take the lock, mark the old run
ABANDONED and resume from `last_client_id`.

## 21. Security design (W3-SEC)

### 21.1 Assets and attack surface

| Asset | Why it matters |
|---|---|
| Contact history and notes | Personal data about clients and their financial intentions |
| Closures and suppressions (DNC) | Wrongly contacting a closed or DNC client is a regulatory and reputational failure |
| Campaign criteria | Could target vulnerable groups if tampered with |
| Audit trail | Evidence; must be complete and tamper-evident |

| Entry point | Who can reach it | Controls |
|---|---|---|
| `/api/v1/outreach/**` agent endpoints | Signed-in agents | JWT + scope, fresh UM decision, ownership check, input validation, rate limit |
| `/api/v1/outreach/**` admin endpoints | Signed-in admins | Same, role ADMIN/ROOT_ADMIN, counts-only responses |
| `/internal/v1/demo/reset` | Demo operator | Bean exists **only** in `demo` profile; startup fails if `demo` and `prod` are both active |
| Outbound calls to UM/CM/AM | The service itself | Machine OAuth client credentials, minimal scopes, TLS |
| Scheduler | Internal timer | No network entry point |
| Actuator | Health probes | Only `health` exposed; `show-details: never` |
| Database | The service | App role has DML on the outreach schema only; Flyway runs as a separate migration role (same split as client-management) |

### 21.2 OWASP Top 10 (2025, as numbered in the W3 deck)

| ID | Risk | How this service handles it |
|---|---|---|
| A01 | Broken access control | The actor always comes from the validated token plus UM, **never from the body**. Every client-scoped query includes `owning_agent_id = :me`. Writes get a fresh Client Management decision. A cross-agent request returns `404` (no existence leak) and is audited as DENIED. Admin endpoints return aggregates only. IDOR tests in CI (QA-S1). |
| A02 | Security misconfiguration | Demo profile guarded (above). Problem responses carry no stack traces. CORS is limited to the frontend origin. Actuator is minimal. Config is validated at startup (`@Validated @ConfigurationProperties`), so a bad threshold fails fast instead of running wrongly. |
| A03 | Software supply chain | Pinned dependency versions; the existing CI Trivy image scan and secret scan apply to this service too; no new runtime besides Resilience4j core modules. |
| A04 | Cryptographic failures | Audit payloads are encrypted before they leave the service (same scheme as client-management). Service-to-service calls use TLS. Secrets come from the environment, never from source. |
| A05 | Injection | Spring Data / JPA with bound parameters only. The criteria DSL is **not** compiled to SQL: it is parsed against a whitelist of fields and operators and evaluated in memory. Notes are stored as plain text, and the frontend output-encodes them. |
| A06 | Insecure design | Rule gates run before scoring. Contacting a Closed client is a hard block; other overrides need an explicit, audited acknowledgment. Logging is rate-limited to 30 attempts per agent per minute (`429`), which stops scripted flooding of the history. Backdating is capped at 30 days. |
| A07 | Authentication failures | Cognito access tokens only (`token_use=access`, allowed client ID). A UM session check on every request means logout and disablement take effect immediately. |
| A08 | Integrity failures | `Idempotency-Key` on POST; optimistic locking (`record_version`) on campaign edits; attempts are immutable (corrections are audited voids); Jackson default typing disabled. |
| A09 | Logging and alerting failures | Every write is audited (§12). Structured logs carry `correlationId`, `actorId` and `clientId`, but **never notes**. Metrics: `outreach.authz.denied`, `outreach.rule_override{code}`, `outreach.audit.outbox.pending`, `outreach.job.last_success_age`. Alert conditions: any stored outbound attempt after a closure (should be impossible), a spike in `outreach.closed_contact_blocked`, outbox backlog older than 15 min, nightly job not successful in 26 h. |
| A10 | Mishandling exceptional conditions | Every dependency error maps to `503` (fail closed), never to "allowed". A global exception handler returns RFC 9457 problem+json with a stable `type` and no internals. Timeouts on every remote call. |

### 21.3 Principles applied

- **Fail secure:** on authorization uncertainty, deny (QA-A1). Availability is deliberately
  traded for security on every request.
- **Least privilege:** agents see only their own clients. Admins get aggregates. Machine
  clients have only the scopes in §11.4. The DB role cannot run DDL.
- **Defense in depth:** JWT validation, then the UM decision, then the role check, then the
  ownership predicate in SQL, then the CM decision on writes, then the audit trail.
- **Zero trust:** internal calls are authenticated with machine tokens even inside the
  private network. Network location grants nothing.
- **Data minimization:** the snapshot excludes NRIC, email, phone, address and gender. Notes
  are capped at 2,000 characters, with UI guidance not to record sensitive data.

## 22. Integration patterns (W4-INT)

| Interaction | Pattern chosen | Why (selection dimensions) | Rejected alternative and why |
|---|---|---|---|
| SPA → Outreach | Synchronous **REST/JSON** request-reply, resource URIs, OpenAPI 3.1 contract | Record-level, a user is waiting, browser client, same style as the other three services | **GraphQL:** a new runtime plus per-field authorization for one consumer. **gRPC:** not browser-native. |
| Outreach → UM authorization | Synchronous REST, **no cache**, 250 ms timeout | Needs an immediate, current answer (C-2) | Caching decisions breaks immediate logout and disablement |
| Outreach → CM access decision (writes) | Synchronous REST | Ownership must be current at the moment of a write | Trusting the snapshot for writes risks acting on a reassigned client |
| CM → snapshot | **Consistent full captures** every 15 minutes with resumable paging and atomic publication | Consolidated source; delayed read revocation until publication, bounded by one-hour source-age cutoff; no broker required | **Shared database:** violates C-4. **Per-request API:** couples latency and availability. **Pub/sub `ClientUpdated` event with a durable subscriber:** the best long-term choice, but needs a broker; listed as future work. |
| Outreach → shared audit (and future subscribers) | **Publish-subscribe via transactional outbox** (§12.1) + polling dispatcher = guaranteed delivery. At-least-once, made safe by `eventId` as the idempotency key. FAILED after 10 attempts acts as a dead-letter state, with a redrive command. | The audit write must not be lost or block the business write; matches account-mgmt and client-management | A synchronous audit call inside the request couples write availability to UM (violates QA-A3) |
| Correlation | `X-Correlation-ID` accepted or generated, put in MDC, forwarded on every outbound call, stored in audit | Trace one user action across four services | — |
| Canonical model | Enums in UPPER_SNAKE, UUID IDs, ISO-8601 UTC timestamps, problem+json errors, page metadata identical to Client Management | Clients learn one format | — |

**HTTP method semantics and idempotency:**

| Method | Endpoint | Idempotent? | How |
|---|---|---|---|
| GET | all reads | yes (safe) | no side effects; reads are not audited |
| POST | `/clients/{id}/attempts` | **made idempotent** | required `Idempotency-Key`; unique `(recorded_by, key)`; a replay returns the stored response |
| POST | `/campaigns`, `/closures` | made idempotent | `Idempotency-Key` header, same mechanism |
| POST | `/campaigns/{id}/activate`, `/pause`, `/end`, `/reopen` | naturally | a state transition to the same state is a no-op (`200`) |
| PUT | `/campaigns/{id}` | yes | full replacement guarded by `recordVersion` (`409` on stale) |
| DELETE | `/callbacks/{id}` | yes | `204` even if already cancelled |

**API evolution:** the version is in the path (`/v1`), and changes within a version are
additive only. CI runs OpenAPI validation and oasdiff breaking-change detection, like the
`client-contract` job.

## 23. Availability and resilience (W5-AVL)

### 23.1 Redundancy and state

- **Stateless replicas, active-active.** There is no HTTP session; every request carries its
  bearer token, and all state lives in PostgreSQL. Any replica can serve any request, so no
  sticky sessions are needed, and losing a replica loses only its in-flight requests. Those
  are safe to retry because writes are idempotent (QA-A4).
- **Runtime assumption:** at least two replicas behind a health-checked load balancer. The
  platform provides this; it is not designed here.
- **Health endpoints:**
  - `liveness`: the process is up.
  - `readiness`: the process is up **and** the database is reachable.
  - Readiness deliberately **excludes** User, Client and Account Management. If UM is down,
    every replica would otherwise report unready and be drained at once, turning a
    dependency outage into a total outage of this service. Instead, replicas stay up and
    return fast `503`s from the circuit breaker.
- **Graceful shutdown:** `server.shutdown=graceful` with a 20 s drain, so in-flight
  transactions finish and no acknowledged write is lost.

### 23.2 Per-dependency resilience policy

Implementation: Resilience4j **core** modules (`circuitbreaker`, `bulkhead`, `retry`) used
programmatically inside the infrastructure adapters, plus `RestClient` connect and read
timeouts. The core modules avoid depending on a Boot-version-specific starter. The domain
never sees these classes.

| Dependency | Timeout | Retry | Circuit breaker | Bulkhead | Fallback | Behaviour when down |
|---|---|---|---|---|---|---|
| UM authorization-checks (every request) | connect 100 ms, read 250 ms | **none** (budget too small; client retries are idempotent) | opens at ≥ 50% failures over the last 20 calls; open 10 s; 3 half-open probes | 50 concurrent | **none**, by design (fail closed) | `503` + `Retry-After: 5` (QA-A1) |
| CM client-access-decisions (writes) | 100 / 250 ms | none | same | 20 concurrent | none (fail closed) | writes `503`; **reads unaffected** (QA-A2) |
| CM client-snapshots (background) | 500 ms / 2 s | 3 attempts, exponential backoff 1 s, 2 s, 4 s + random jitter | opens at 50% over 10 calls; open 60 s | own executor (1 thread) | keep the last snapshot; expose `snapshotSyncedAt`; alert if older than 1 h | queues keep working, possibly up to 1 h stale |
| AM account summaries (background) | 500 ms / 2 s | as above | as above | shares the sync executor | keep last values | as above |
| UM audit-events (background) | 500 ms / 1.5 s | outbox backoff: `available_at = now + min(2^attempts s, 5 min)` + jitter; FAILED after 10 | opens at 50% over 10 calls; open 30 s | dispatcher executor (2 threads) | none needed: the business write already committed | backlog grows and drains on recovery (QA-A3) |
| PostgreSQL | Hikari `connection-timeout` 1 s; `statement_timeout` 2 s for API, 30 s for batch | none for API; per-batch retry in jobs | — | **separate pools**: API pool 15, job pool 3 | — | `503` (readiness also fails, so the platform restarts the replica) |

The two DB pools are the clearest **bulkhead** in the design: a slow nightly batch cannot
take connections from agent requests (supports QA-P2).

### 23.3 Consistency choice per operation (CAP, W5-AVL slides 9–11)

| Operation | Choice | Reasoning |
|---|---|---|
| Log attempt, close/reopen, campaign edit | **Consistency.** Single primary DB, per-client row lock, one transaction; reject if a dependency is uncertain. | Caps, closures and DNC must never be violated by stale data, so it is better to refuse |
| Agent's own reads right after a write | **Read-your-writes.** Memberships and state are recomputed in the same transaction. | The toast and the refreshed queue must agree |
| Ownership and profile fields on reads | **Eventual** (≤ 15 min snapshot lag) | Lists can't call CM per row; writes re-check ownership anyway |
| Stats | **Eventual** | Aggregates; seconds of lag are harmless |
| Audit | **Eventual, guaranteed** (outbox) | Must not block or lose the business write |

### 23.4 Single-point-of-failure audit (application level)

| Element | Redundancy | Failure detection | Failover / recovery | State | Residual risk |
|---|---|---|---|---|---|
| API replicas | horizontal, active-active, ≥ 2 | readiness probe | load balancer removes unhealthy replica | none (stateless) | — |
| Nightly job | runs on every replica, one wins the advisory lock (active-passive via the lock) | `scheduled_job_run.heartbeat_at`; metric `job.last_success_age` | lock released on session death; the catch-up tick lets another replica resume from `last_client_id` | progress in DB | none, if the catch-up window is long enough |
| Snapshot sync | same lock pattern | watermark age | next tick continues from the watermark | watermark in DB | stale data ≤ 1 h, flagged |
| Outbox dispatcher | every replica claims rows with `FOR UPDATE SKIP LOCKED` | outbox age metric | any replica continues | outbox table | — |
| Outreach PostgreSQL | **SPOF at the service level** | readiness | relies on platform HA (replica plus automatic failover; out of scope) | all business data | accepted; documented runtime assumption |
| User Management | external | circuit breaker | none, by design (C-2, fail closed) | — | an outage stops all outreach API calls; accepted by the shared security model |
| Client Management | external | circuit breaker | reads degrade gracefully; writes fail closed | snapshot | writes unavailable during an outage |

**Availability in series (W5-AVL slide 8):** the outreach API needs replicas, DB and UM in
series. With an illustrative 99.9% each and two independent replicas,
`A = (1 − 0.001²) × 0.999 × 0.999 ≈ 99.8%`. The weakest links are the two dependencies we
can't make redundant from here, the DB and UM, which is why both are named runtime
assumptions.

## 24. Performance (W6-PERF)

### 24.1 Workload model

| Quantity | Demo | Design point (QA-P1) | Growth check |
|---|---|---|---|
| Agents | 3 | 100 concurrent | 1,000 |
| Clients | 60 | 5,000 | 200,000 |
| Active campaigns | 3 (+2) | 5 | 10 |
| Memberships | ~200 | 25,000 | 2,000,000 |
| Attempts | ~450 | ~40,000 | ~5,000,000 |

### 24.2 Tactics applied

| Tactic (W6) | Where | Effect | Trade-off accepted |
|---|---|---|---|
| **Pre-computation** | Scores, tiers, reasons and statuses are written to `campaign_membership` at write time and nightly, never computed per read | A queue read is one indexed range scan with `LIMIT` | Recompute cost moves to writes (≈ 5 campaigns × 1 client: cheap) and the nightly job |
| **CQRS-lite** | Write model (`contact_attempt`, `client_closure`) vs read models (`engagement_state`, `campaign_membership`, `client_profile_snapshot`) in **one** database | Reads never join raw history; writes stay normalised | Two representations to keep in step; done synchronously in the same transaction, so no stale window for the writer. A separate read store would add lag and moving parts this scale doesn't need. |
| **Functional partitioning** | Outreach is its own bounded context and database | Its load and schema don't affect Client Management | Cross-service data arrives via sync (§22) |
| **Natural partition key** | Every agent query is scoped by `owning_agent_id` (leading index column) | Each agent touches only their slice; no hot shard. 200k clients fits one Postgres comfortably, so no sharding. | — |
| **Caching** (cache-aside, in-process) | ACTIVE campaign definitions plus compiled criteria in Caffeine, TTL 60 s, explicit eviction on any campaign write | Each recompute reads campaigns without a DB call | ≤ 60 s staleness on other replicas after an admin edit; acceptable, since the edit itself triggers a recompute on the writing replica |
| **Deliberately not cached** | Authorization decisions (C-2), queue results (must reflect the agent's own write instantly), client data (`Cache-Control: no-store` for privacy) | Correctness and privacy over speed | — |
| **Parallel execution** | Nightly job: agents' clients processed in batches of 200 on a 3-thread executor, matching the job pool; client page: SPA calls Outreach, Client and Account Management in parallel | Wall-clock time near the slowest batch, not the sum | Bounded by the job pool to protect the API (bulkhead) |
| **Avoid N+1** | Batch loads: one query for the batch's snapshots, one for their attempts (`client_id = ANY(:ids)`), one for open callbacks | ~3 queries per 200 clients instead of ~600 | — |
| **Flow control** | `429` above 30 attempt logs per agent per minute; page size ≤ 100; Today queue ≤ 50; admin preview returns counts only | Protects the DB from bursts and scrapers | A legitimate burst must wait a minute |

**Cache effectiveness (W6 slide 13 model).** A campaign lookup costs about 2 ms from the
DB and 0.02 ms from memory. With a 99% hit ratio, the mean is
`0.02 + 0.01 × 2 = 0.04 ms` instead of 2 ms. Break-even is `h > 0.02 / 2 = 1%`, so the cache
pays for itself almost immediately. Its only risk is staleness, bounded above.

### 24.3 Indexes that carry the hot paths

| Query | Index |
|---|---|
| Campaign queue page | `ix_membership_queue (owning_agent_id, campaign_id, status, priority_score DESC)` |
| Today queue (callbacks) | `ix_callback_agent_due (agent_id, due_at) WHERE status = 'OPEN'` |
| Client history / timeline | `ix_attempt_client (client_id, occurred_at DESC)`, `ix_transition_client` |
| Campaign attempt counts / stats | `ix_attempt_campaign (campaign_id, client_id, occurred_at)` |
| Rate limit | `ix_attempt_recorder (recorded_by, recorded_at DESC)` |
| Agent's clients | `ix_snapshot_agent (legal_entity_id, owning_agent_id)` |

### 24.4 Measuring it (load vs stress)

- **Load test** (QA-P1, QA-P2): `OutreachLoadIT`, modelled on client-management's
  `BackendLoadIT`. It runs in-process with real Spring MVC, security filters, JPA and a
  Postgres Testcontainer; UM/CM/AM are stubbed at their ports with a 20 ms artificial
  latency.
  - Data: the seed generator scaled to 100 agents × 50 clients with 18 months of history.
  - Mix: 45% Today queue, 20% campaign queue, 15% client profile, 10% attempt history,
    10% log attempt.
  - Rate: 100 req/s for 120 s after a 30 s warm-up, then a second run with the nightly
    job triggered mid-test.
  - Recorded with client-management's `result-template.md` fields: throughput, p50/p90/p99,
    errors, Hikari active/pending, job duration.
- **Stress test:** ramp from 100 to 400 req/s in 50 req/s steps to find the knee where p95
  breaks 300 ms or errors appear, and record which resource saturated (API pool, CPU, lock
  waits).
- Results are evidence for the backend only. They make no claim about the deployed network
  path.

## 25. Maintainability and delivery (W4-INT §maintainability, W9-DEL)

### 25.1 ISO 25010 maintainability sub-characteristics

| Sub-characteristic | How the design supports it |
|---|---|
| **Modularity** | One bounded context per service; inside, ports separate the domain from every external system. Demo mode is simply a different set of adapters (`DemoClientAccessAdapter`, seeded snapshot) selected by profile, with no `if demo` in the domain. |
| **Reusability** | The four pure classes (`EngagementCalculator`, `ContactRules`, `CriteriaEvaluator`, `PriorityScorer`) serve the write path, the eligibility engine, the admin preview, the seed validator and the load-test data generator. |
| **Analysability** | Every status and transition carries a reason code and text ("why is this client not in my list?" is answered by data). A correlation ID runs through logs, outbound calls and audit. `scheduled_job_run` records each job's progress. |
| **Modifiability** | Criteria and product fit are **data** (JSONB DSL). A scoring factor is a `ScoringFactor` strategy class, registered in a list (QA-M1). Thresholds and weights are typed `@ConfigurationProperties` validated at startup (QA-M2). |
| **Testability** | An injected `Clock`; pure functions with table-driven tests; Testcontainers for the real database; `DemoScenarioIT` turns the demo script into an executable acceptance test (QA-M3). |

### 25.2 Continuous integration (GitHub Actions)

Add an `outreach` job to the existing `.github/workflows/ci.yml`, mirroring
`client-management`:

```yaml
# in jobs.changes: add output + filter
#   outreach: ${{ steps.filter.outputs.outreach == 'true' || steps.filter.outputs.shared == 'true' || github.event_name == 'workflow_dispatch' }}
#   filters:  outreach: - 'services/engagement-outreach/**'

  outreach:
    needs: changes
    if: needs.changes.outputs.outreach == 'true'
    runs-on: ubuntu-24.04
    defaults:
      run:
        working-directory: services/engagement-outreach
    steps:
      - uses: actions/checkout@v5
        with:
          fetch-depth: 0            # Spotless ratchets against origin/main
      - uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: '25'
          cache: maven
          cache-dependency-path: services/engagement-outreach/pom.xml
      - name: Require Docker for PostgreSQL Testcontainers
        run: docker info > /dev/null
      - name: Unit, architecture, seed, scenario, security, resilience and integration tests
        run: mvn --batch-mode --no-transfer-progress clean verify
      - name: Require executed integration tests
        run: python3 ../../scripts/require-executed-its.py target/failsafe-reports
      - name: Publish test reports
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: outreach-test-reports
          path: |
            services/engagement-outreach/target/surefire-reports/TEST-*.xml
            services/engagement-outreach/target/failsafe-reports/TEST-*.xml
      - name: Build production image
        run: docker build -t outreach:ci .
      - name: Scan image for high and critical vulnerabilities
        uses: aquasecurity/trivy-action@v0.36.0
        with:
          image-ref: outreach:ci
          scanners: vuln
          severity: HIGH,CRITICAL
          exit-code: '1'
```

Also add an `outreach-contract` job (OpenAPI validation and oasdiff against the base
branch, copied from `client-contract`), and add both jobs to `ci-gate.needs`. The load test
stays opt-in (`-Dload.enabled=true`) and is run before demos, not on every PR.

**Gates a change must pass:** Spotless, Error Prone, unit and integration tests, ArchUnit
layering, seed expectations, the demo scenario, the compliance invariant, the security
suite, the resilience suite, contract compatibility, and an image vulnerability scan.

### 25.3 Release safety at the application level

These rules keep any rolling, blue/green or canary rollout safe. The platform picks the
strategy.

- **Expand/contract migrations.** Each Flyway migration must work with both the previous
  and the new application version. Add columns as nullable or defaulted first; backfill;
  switch reads; drop old columns in a **later** release. Never rename in place. During a
  rollout, both versions run against the same database.
- **Additive API changes only** within `/v1`. The contract gate enforces this.
- **Config, not code, for behaviour switches.** Thresholds and feature flags (e.g.
  `outreach.control-group.enabled`) live in typed configuration with startup validation,
  so a bad value stops the release at boot instead of in production behaviour.
- **Backward-compatible enums.** New enum values (an outcome, say) ship in the reader first,
  then the writer, so an old replica never reads a value it can't parse.

## 26. CS301 traceability

| CS301 topic | Lecture | Where in this spec |
|---|---|---|
| Functional requirements, QA scenarios, constraints, ASRs | W1-ARCH | §2.1–§2.4 |
| Sequence diagrams (actors, participants, sync/async) | W1-ARCH | §20.3–§20.5 |
| Network/deployment view: zones, tiers, protocols | W1-ARCH, W2-ARCH | §20.2a |
| Recording architecture decisions and trade-offs | W1-ARCH | ADR 0001–0005 in [`adr/`](../adr) |
| Architecture styles; layers vs tiers | W2-ARCH | §20.1 |
| Attack surface, assets | W3-SEC | §21.1 |
| OWASP Top 10 (2025) | W3-SEC | §21.2 |
| Fail secure, least privilege, defense in depth, zero trust | W3-SEC | §21.3 |
| Encryption in transit and at rest for audit, secrets handling | W3-SEC | §12, §21.2 (A04) |
| Integration choice: API vs batch/polling vs shared DB vs messaging | W4-INT | §22 |
| Publish-subscribe, guaranteed delivery, dead-letter, correlation ID | W4-INT | §12.1, §22 |
| REST semantics and idempotency | W4-INT | §9, §22 |
| Maintainability sub-characteristics | W4-INT | §25.1 |
| Redundancy, active-active vs active-passive, failure detection | W5-AVL | §23.1, §23.4 |
| Session state | W5-AVL | §23.1 (stateless, token per request) |
| CAP and eventual consistency per operation | W5-AVL | §23.3 |
| Circuit breaker, retry with backoff and jitter, bulkhead, timeout, fallback | W5-AVL | §23.2 |
| SPOF audit, availability in series | W5-AVL | §23.4 |
| Time behaviour, resource use, capacity | W6-PERF | §2.3 QA-P1/P2, §24.1 |
| Pre-computation, CQRS, partitioning, caching, parallelism, flow control | W6-PERF | §24.2 |
| Cache-efficiency calculation | W6-PERF | §24.2 |
| Load vs stress testing | W6-PERF | §15, §24.4 |
| CI with GitHub Actions; quality gates | W9-DEL | §25.2 |
| Release safety (schema and API compatibility for rolling/blue-green/canary) | W9-DEL | §25.3 |
| Cloud deployment, IaC, autoscaling, VPC/SG | W2/W3/W6/W9 | **Out of scope** for this backend spec (§19); runtime assumptions stated in §23.1 and §23.4 |
