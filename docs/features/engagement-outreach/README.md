# Engagement & Outreach

Feature 6 provides agent contact queues, contact history/callbacks and administrator campaigns.
Eligibility and priority use deterministic rules, not a machine-learning model. Recording an
outcome does not send a message or create a bank account/transaction.

## Start here

| Document | Purpose |
| --- | --- |
| [Service README](../../../services/engagement-outreach/README.md) | Run/build commands, configuration and API behavior |
| [Verification](verification.md) | Recorded local results, reproducible commands and limits |
| [Accepted integration contract](checkpoint-2-contract.md) | Facts, snapshots, isolation, freshness and acceptance requirements |
| [Architecture decisions](adr/README.md) | Rationale and tradeoffs |
| [Backend specification](spec.md) | Domain rules and original design; accepted contract supersedes older integration assumptions |
| [Frontend guide](../../../frontend/engagement-outreach.md) | Screens and frontend behavior |
| [Infrastructure handoff](checkpoint-4-infrastructure-handoff.md) | Configuration, permissions, migrations and rollout requirements |
| [Live acceptance](checkpoint-4-live-acceptance.md) | Shared-environment checks still required |

## Status and remaining work

Local Feature 6 integration was approved within its documented scope. Synchronization defaults
off. This does not establish live Aurora, Cognito, deployed User Management or shared-audit acceptance.

Implemented: agent queues, profiles, history, logging and callbacks; admin campaigns, statistics and
closures; User Management authorization and audit; Client Management access decisions and snapshot
exports; resumable sync with atomic publication; entity isolation and one-hour freshness; encrypted
audit envelopes; gateway frontend integration.

Remaining, in order:
1. PR review and CI on the combined revision; earlier test results are not a fresh run.
2. Infrastructure-owner configuration and rollout using the [handoff](checkpoint-4-infrastructure-handoff.md).
3. [Live acceptance](checkpoint-4-live-acceptance.md) in the authorized shared environment.
4. Owner follow-up on the [shared hosted-frontend gaps](verification.md#shared-hosted-frontend-gaps).

Completed build steps, chronological review notes, chat handoffs and captured screenshots are
available in Git history before this documentation cleanup; they are not prerequisites for running
the service. Application tests and reusable verification tools remain in the repository.

## Implementation differences from the original specification


Everything the build changed from `spec.md`, with the step that records why. Nothing was
changed to make a measured result look better.

**Design**
- **Demo vs integrated is a config value, not a Spring profile.** `crm.outreach.mode=demo|integrated`
  has no default, and the adapters are chosen by an exhaustive `switch`; ArchUnit forbids
  `@Profile`. The spec's `DemoClientAccessAdapter` is `SnapshotClientAccessAdapter`.
- **One database pool, not two.** The spec (§23.2) asks for an API pool of 15 and a job pool
  of 3. The nightly job is single-threaded, uses at most 2 of the API pool's connections, and
  has a 30 s statement timeout per batch. QA-P2 is met this way (20 s at 5,000 clients, API
  p95 unchanged).
- **The nightly job reads each client with per-client queries**, not the batched "facts for
  200 clients" query. It isn't needed at the measured size.
- **Idempotent campaign and closure creation needs no new table.** Ids are derived from the
  caller and the `Idempotency-Key`. Attempt logging keeps the spec's stored response (V2
  `attempt_log_response`).
- **The Client Management ownership check runs inside the write transaction**, before the row
  lock, so a pooled connection is held for up to its 350 ms budget. The load test shows no
  pool pressure at 100 req/s.

**API**
- **Profile limits:** `limits.outboundLast30Days` is `outboundInWindow` plus
  `rollingWindowDays`, because the window is configurable.
- **Extra endpoints:** `POST /admin/demo/reset` and `POST /admin/jobs/nightly-evaluation/run`,
  both ADMIN-only and demo-only (`404` in integrated mode).
- **Extra engagement reason code:** `RELATIONSHIP_STARTED` explains a new client's ACTIVE state.
  It is never written as a transition.

**Demo data**
- **Two agents, not three**, because the local token stand-in has two active agents.
- **Seed outcomes come from client attributes, never from the score**, as accepted during the
  build. The generator computes no score.
  - Results: no-answer rate 50% (spec 45%), fewer conversions than 5%, and 85 Savings Booster
    attempts (spec ~120).
  - Consequence: Savings Booster Q1 has no HIGH-tier first contacts, so its headline is `null`.
  - Every one of these is reported as produced, not tuned.
- **Rajesh's last unanswered call is 8 days before the anchor, not 7.** At exactly 7 days the
  recent-contact rule applies and his score would not be the spec's 44.
- **The load data set has 31,117 attempts**, not "~40k": that's what the generator produces
  at 100 × 50.

**Not built**
- **Per-campaign scoring weight overrides:** no column yet.
- **Stretch goals** (§16): `any` criteria groups, birthday tasks, control group, observed
  gains curve, attempt void, best time to call.
