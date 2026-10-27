# Engagement & Outreach

Spring Boot service for client engagement tracking, outreach logging and campaign targeting in
the Scrooge CRM. It stores every contact attempt, derives each client's engagement state, decides
who qualifies for which campaign with a deterministic rules engine (no ML model), and serves the
agents' call queues.

**Status:** Feature 6 application integration and integrated-development seeding are implemented.
AWS wiring is checked in; live Cognito/shared-audit/Aurora acceptance remains pending.
Synchronization remains disabled by default and requires the existing operational enablement.

- [Feature documentation](../../docs/features/engagement-outreach/README.md)
- [Verification and limits](../../docs/features/engagement-outreach/verification.md)
- [Accepted integration contract](../../docs/features/engagement-outreach/checkpoint-2-contract.md)
- [Infrastructure handoff](../../docs/features/engagement-outreach/checkpoint-4-infrastructure-handoff.md)

## Run the checks

Java 25 is required. There is no global `mvn` needed: use the wrapper.

```sh
cd services/engagement-outreach
./mvnw verify          # unit tests + ArchUnit; *IT tests need Docker running
```

`verify` also enforces 100% branch coverage on the pure rule classes (JaCoCo; report in
`target/site/jacoco/index.html`).

Integration tests (`*IT`) use Testcontainers PostgreSQL 17.7. Required integration fixtures need
Docker and fail when it is unavailable; optional load/gateway runs have explicit enablement flags.

## Run locally

```sh
cp .env.example .env            # then edit the password
set -a; . ./.env; set +a
docker compose up -d postgres
./mvnw spring-boot:run
curl http://localhost:8086/actuator/health/readiness
```

### Demo data

Local databases and all Outreach PostgreSQL tests use the exact `postgres:17.7-alpine` image,
pinned by digest in Compose and `Postgres17.IMAGE`, matching the confirmed dev engine version.
The PostgreSQL 17 volume is `engagement-outreach-postgres-17-7`, mounted at
`/var/lib/postgresql/data`. The former `engagement-outreach-postgres` volume contains PostgreSQL 18
data: leave it intact and never attach it to 17.7. Do not use `docker compose down -v` or prune.
This starts a separate empty local database; transfer of old demo data, if wanted, requires a
separately reviewed logical export/import. No in-place major-version downgrade is supported.
The host-port mapping is unchanged; leave an existing service on that port running rather than
recreating it. Testcontainers verification uses its own disposable databases, not Compose data.

Passing these local tests does not establish live Aurora PostgreSQL 17.7 acceptance.

In demo mode the service loads `src/main/resources/seed/outreach-demo.json` at startup, with
every date shifted so the demo looks the same on any day. Loading is idempotent; turn it off
with `CRM_OUTREACH_DEMO_SEED=false`. The fixture is generated, never hand-edited:

```sh
python3 seed-tools/generate_seed.py          # regenerate (deterministic)
python3 seed-tools/generate_seed.py --check  # fail if the committed file is stale
```

The fixture holds facts only. States, memberships and scores are computed by the engine on
load. Outcomes are drawn from client attributes, never from the score (spec §13.6), so
whatever tier split appears later is a real result.

### Integrated development data (local and shared AWS dev)

The standalone demo above is unchanged. Integrated mode never imports that demo's client
snapshots or fake identities. Instead, a separate one-shot `seed-development` command loads
Outreach-owned history for the **existing shared dev clients** from `scripts/db/seed_demo.py`.

On dev Start, Deploy and Resume, the existing client/account/transaction seed runs first.
After service rollout, the deployment runner starts the existing Outreach task definition with
maintenance overrides, waiting up to 20 minutes for a fresh snapshot captured **after** source
seeding completed. The command creates these campaigns once:

- `[DEV] Client reactivation`: lifecycle campaign targeting Quiet/Dormant clients.
- `[DEV] Savings customer outreach`: sales campaign targeting Savings customers, for a fixed-deposit offer.

For each Agent's five synthetic clients, the first three eligible, untouched clients receive
one contact each: Connected, No answer and Callback requested (with an open callback).
The other clients still get their memberships evaluated. Identifiers match the shared Python
UUIDv5 generator and synchronized owning Agent; unrelated, deleted and reassigned clients are
excluded. Existing contact, callback, closure or suppression activity is preserved.

The command inserts facts with `DEMO_SEED` provenance and calls the existing engine for
engagement, membership and priority calculations. It does not fabricate source snapshots or
bank transactions. V5 adds completion receipts; reruns do not overwrite campaign edits,
re-date history, re-open cancelled callbacks or recreate a completed fixture. Campaign dates
are relative to first creation; sales ends one year later and is not renewed automatically.
Each client's history, effects and receipt commit atomically, with publication and per-client
locks. A later run repairs incomplete clients and adds newly synchronized Agents.

The task has no HTTP server or scheduled workers. It uses the service's existing runtime DB
login, network and image. Normal application startup never invokes it. No Terraform resources
are added. Disabled sync or missing facts produces a deployment warning, not an acceptance pass.
The next Deploy/Resume retries; do not enable sync without the existing operational approval.

For **local integrated development**, first migrate the database through V5, run Client
Management's shared synthetic seed and let the normal Outreach server publish a fresh snapshot.
With the service's normal integrated connection/identity configuration already exported:

```sh
./mvnw package -DskipTests
CRM_MAINTENANCE_COMMAND=seed-development \
CRM_DEPLOYMENT_ENVIRONMENT=local \
CRM_OUTREACH_DEVELOPMENT_SEED_ENABLED=true \
CRM_OUTREACH_DEVELOPMENT_SEED_WAIT_SECONDS=0 \
java -jar target/engagement-outreach.jar
```

An immediate local run returns exit 2 if facts are not ready; optionally set the wait to at
most 1200 seconds. `CRM_OUTREACH_DEVELOPMENT_SEED_NOT_BEFORE` can require an ISO-8601 source
capture timestamp; dev deployments set it to source-seed completion. Missing enablement,
any environment other than `local`/`dev`, or non-integrated mode fails before boot. Production
must not configure this command/enablement. This is a maintenance action, not a public API.

AWS acceptance steps and dated evidence are in the
[final acceptance record](../../docs/features/engagement-outreach/final-acceptance-2026-10-27.md).

### Calling the API locally

Tokens come from the local token stand-in in `services/meeting-copilot/dev` (run it with
`node services/meeting-copilot/dev/server.mjs`). Its default tokens don't carry the outreach
scopes, so ask for them explicitly:

```sh
TOKEN=$(curl -s -X POST http://127.0.0.1:9099/dev/tokens -H 'Content-Type: application/json' \
  -d '{"persona":"maya","scopes":["engagement-outreach/outreach.read","engagement-outreach/outreach.write"]}' \
  | jq -r .accessToken)
curl -H "Authorization: Bearer $TOKEN" http://localhost:8086/api/v1/outreach/me
# {"userId":"a1111111-1111-4111-8111-111111111111","role":"AGENT"}
```

Personas in demo mode: `maya` and `ben` (AGENT), `nadia` (ADMIN), `root` (ROOT_ADMIN). `dora`
is disabled and gets `403`.

### Demo script (spec §16)

Log in as **Maya** (agent); Nadia (admin) resets the data and shows statistics. `DemoScenarioIT`
runs exactly this script through the API, twice.

| # | Do | See |
|---|---|---|
| 0 | Nadia: `POST /admin/demo/reset` | 60 clients and the history reloaded, dated to today |
| 1 | Maya opens Today (`GET /queue`) | Siti's overdue callback first, Marcus second. Tan Wei Ling is under the FD promo at **85** with three reasons. |
| 2 | Log Tan *Interested*, then *Converted* (FD promo) | "Tan Wei Ling converted in 12-month Fixed Deposit Promo". Tan is ACTIVE, FD is CONVERTED, Reactivation is INELIGIBLE. |
| 3 | Log Rajesh *No answer* (Reactivation) | His third unanswered call: "moved Dormant → Unreachable and was removed from all queues" |
| 4 | Log Ahmad *Do not contact* | Ahmad is CLOSED and in no list; the profile shows the closure |
| 5 | Nadia: `GET /campaigns/{FD}/stats` | Conversion by priority tier and a headline computed from the data; 0 outbound attempts after a closure |

### Endpoints

All are under `/api/v1/outreach`. The contract is
[`openapi/engagement-outreach-v1.yaml`](openapi/engagement-outreach-v1.yaml) (OpenAPI 3.1).
Errors are `application/problem+json` with a `code`.

| Who | Endpoints |
|---|---|
| Anyone signed in | `GET /me` |
| Agent | `GET /me/summary`, `GET /queue`, `GET /campaigns`, `GET /campaigns/{id}`, `GET /campaigns/{id}/queue`, `GET /clients/{id}`, `GET /clients/{id}/attempts`, `POST /clients/{id}/attempts`, `GET /clients/{id}/timeline`, `DELETE /callbacks/{id}` |
| Agent (own work) or admin (all agents) | `GET /campaigns/{id}/stats` |
| Admin | `POST /campaigns`, `POST /campaigns/preview`, `PUT /campaigns/{id}`, `POST /campaigns/{id}/activate`, `/pause`, `/end`, `GET /admin/campaigns`, `GET /admin/campaigns/{id}`, `POST /clients/{id}/closures`, `POST /clients/{id}/closures/{closureId}/reopen` |
| Admin, demo mode only | `POST /admin/jobs/nightly-evaluation/run`, `POST /admin/demo/reset` |

Health is open: `/actuator/health/liveness` and `/actuator/health/readiness`. Readiness covers
the process and its database only, never the other services.

### Configuration

Every value is an environment variable. Required ones have no default, and the service won't
start without them.

| Variable | Default | Meaning |
|---|---|---|
| `CRM_OUTREACH_MODE` | **required** | `demo` or `integrated`. Demo mode refuses to start on AWS. |
| `CRM_OUTREACH_DB_URL`, `_USERNAME`, `_PASSWORD` | **required** | PostgreSQL connection |
| `CRM_OUTREACH_DB_POOL_MAX` / `_MIN` | 15 / 3 | Hikari pool size |
| `CRM_OUTREACH_DB_CONNECTION_TIMEOUT_MS` | 1000 | Time to wait for a pooled connection |
| `CRM_OUTREACH_COGNITO_ISSUER_URI`, `_JWK_SET_URI`, `_ALLOWED_CLIENT_IDS` | **required** | Which Cognito access tokens are accepted |
| `CRM_OUTREACH_READ_SCOPE` / `_WRITE_SCOPE` | `engagement-outreach/outreach.read` / `.write` | Scopes for GET and for everything else |
| `CRM_OUTREACH_DEMO_SEED` | true | Load the demo seed at startup (demo mode only) |
| `CRM_OUTREACH_SHUTDOWN_TIMEOUT` | 20s | Graceful shutdown: how long in-flight requests get to finish |
| `SERVER_PORT` | 8080 | 8086 for local runs |
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` … `CRM_OUTREACH_AUDIT_KEY` | **required in integrated mode** | See [Integrated mode](#integrated-mode) |

Business thresholds (`crm.outreach.rules`, `.logging`, `.scoring`) are in `application.yml`
and are range-checked at startup; see [Tuning the rules](#tuning-the-rules).

Operational settings have defaults in code and are overridable:
- `crm.outreach.events.*`: dispatch on, batch 50, 10 attempts, 60 s lease, backoff up to 5 min,
  2 workers;
- `crm.outreach.jobs.*`: on, batches of 200, 30 s statement timeout.

### Container image

```sh
docker build -t engagement-outreach .
```

- **Build:** two stages. Maven compiles and packages; the jar is split into layers.
- **Runtime:** JRE 25 on Alpine, running as the unprivileged `app` user on port 8080.
- **Tests** don't run inside the image build; CI runs them before building.
- **CI:** the Java gate (`mvn clean verify` with executed ITs) runs first, then the image is
  built and scanned with Trivy for HIGH/CRITICAL findings. On `main`, the `Service Images`
  workflow publishes it to ECR.

### Not built (de-scoped or deferred)

| Item | Why | Where |
|---|---|---|
| Integrated UI/live acceptance | Local gateway integration approved; infrastructure/live acceptance pending | [Verification](../../docs/features/engagement-outreach/verification.md) |
| Per-campaign scoring weight overrides | No column yet; every campaign uses `crm.outreach.scoring` | original spec §16 |
| `any` (OR) groups in campaign criteria | Stretch goal; criteria are `all` only | original spec §16 |
| Other stretch goals: birthday tasks, control group, observed gains curve, attempt void, best time to call | Stretch (spec §16) | spec §16 |
| Batch "facts for 200 clients" query in the nightly job | Not needed: 5,000 clients take 20 s against a 2-minute budget | step 15, step 20 |
| Deployed-environment evidence (networked load, failover, ECS/Aurora) | Needs the AWS deployment; infrastructure is out of scope here | [load run record](load/run-record-2026-10-13.md) |

### Tuning the rules

Every business threshold (inactivity months, cooldown, limits, scoring weights, tier cut-offs)
is in `application.yml` under `crm.outreach.rules`, `.logging` and `.scoring`. Each value is
range-checked at startup: out of range, wrong sign, or inconsistent (for example `medium-from`
not below `high-from`) and the service refuses to start, naming the field. Override any value
with an environment variable, for example `CRM_OUTREACH_RULES_DAILYLIMIT=2`.

### Nightly evaluation

At 02:00 SGT (with catch-up ticks every 5 minutes until 06:00) one replica, chosen by a
Postgres advisory lock, ages every client's engagement and refreshes their memberships, in
batches of 200. If it stops partway, the next tick resumes after the last committed batch.

**Connection use (bulkhead):** one shared Hikari pool. The job is single-threaded and uses at
most two of its connections (the lock and the current batch), with a 30 s statement timeout
per batch. That is lighter than a second `DataSource`, which would need its own JPA setup.

In demo mode an admin can run it now:
`POST /api/v1/outreach/admin/jobs/nightly-evaluation/run`.

### Audit events (outbox)

Every business change writes a `domain_event` row and one `event_delivery` row for each
subscriber, in the same transaction. `EventDispatcher` delivers them every 5 s
(`crm.outreach.events.*`): retried with exponential backoff (2 s, 4 s, … up to 5 min) and
**FAILED after 10 attempts**, which is the dead letter. In demo mode the `SHARED_AUDIT`
subscriber writes one log line per event to the `outreach.audit` logger.

To inspect and redrive failed deliveries:

```sql
-- What failed, and why (only the exception type is stored, never a message).
SELECT d.subscriber, e.event_type, d.attempts, d.last_error, e.occurred_at
FROM event_delivery d JOIN domain_event e USING (event_id) WHERE d.state = 'FAILED';

-- Redrive one subscriber's failures with a fresh retry budget
-- (the same as EventDispatcher.redrive("SHARED_AUDIT")).
UPDATE event_delivery SET state = 'PENDING', attempts = 0, available_at = now(), last_error = NULL
WHERE state = 'FAILED' AND subscriber = 'SHARED_AUDIT';
```

### API contract and frontend mapping

The contract is `openapi/engagement-outreach-v1.yaml` (OpenAPI 3.1, base path
`/api/v1/outreach`). `OpenApiContractTest` keeps it in step with the controllers, and
`DemoScenarioIT` checks real responses against its schemas.

What changes for the React rebuild compared with the old mock (`frontend/src/lifecycleTypes.ts`):

| Old mock | API | Note |
|---|---|---|
| `Client.id` `"CLI-SG-92841"` | `clientId` UUID | Same id as Client Management |
| `'Active' \| 'Quiet' …` | `ACTIVE \| QUIET …` | Map enums to labels in one place |
| `Interaction` | `Attempt` (+ `direction`, `purpose`) | `attemptNumber` → `attemptNumberInCampaign` (derived; null for inbound or no campaign) |
| `Score.probability` 0..1, `modelVersion`, `estimated` | `priority.score` 0..100, `tier`, `reasons[].points` | Never show "%"; show score and tier, ↑/↓ by the sign of `points` |
| `QueueItem.kind` (6 values) | `CALLBACK \| CAMPAIGN_CALL \| REACTIVATION \| CHECK_IN` | Birthday and anniversary are stretch goals |
| `Client.failedContactCount` | `engagement.failedAttemptsSinceDormant` (of `unreachableAfter`) | Only meaningful when DORMANT |
| `Client.inactivitySince` | `engagement.lastActivityAt` | |
| `Client.initialDepositBand` labels | `depositBand` enum | |
| `CampaignStats.gains` | `byTier[]`, `funnel`, `headline` | Gains chart removed; `headline.text` may be null |
| `recordInteraction` → `{interaction, transition, summary}` | `POST …/attempts` → `{attempt, effects, summary}` | `summary` is the toast text |
| `getOutreachBlock(clientId)` string | `profile.campaigns[].status/statusReason/availableFrom`, `limits`, `channels[].reason` | Structured |
| — | `409 contact-rule-violation` | Confirm dialog: list `violations[]`, resend with `acknowledgedViolations` |
| — | `422 contact-hard-block` | No override possible; show the reason |
| — | `occurredAt` in the log form | Date-time picker, default now, at most 30 days back |
| — | `Idempotency-Key` header on every log | One key per form submission; a retry gets the same answer |
| — | `profile.nextBestAction` | Same choice as the Today queue |

The client outreach page also reuses Client Management’s read-only transaction panel. Banking
activity does not change contact-based engagement or automatically convert campaigns. Demo
controls are no longer exposed in the frontend; local demo API tooling remains available.

Contact details (phone, email, address) come from Client Management's `GET /api/v1/clients/{id}`;
the client page calls both in parallel.

### Request security

Every `/api/**` request passes three checks, in order:

1. **Token.** Cognito access token only: signature, issuer, expiry, allowed app client, UUID
   subject, and session claims. Otherwise `401`.
2. **Scope.** `GET` needs `engagement-outreach/outreach.read`; other methods need
   `…/outreach.write`. Otherwise `403`.
3. **Caller.** A fresh check of who the user is and their role, on every request, with no
   caching. In demo mode this reads the roster in `application.yml`; in integrated mode it asks
   User Management. If the user is refused: `403`, or `401` for a dead session.
   If the check itself fails: `503` with `Retry-After: 5`. It never grants on failure.

`crm.outreach.mode` has no default, so the service won't start without it. Demo mode also
refuses to start if it detects AWS (`AWS_EXECUTION_ENV` or `ECS_CONTAINER_METADATA_URI_V4`).

### Performance (QA-P1, QA-P2)

Measured locally on 2026-10-13 with `OutreachLoadIT`. It is opt-in; the commands and the
measurement boundary are in [load/README.md](load/README.md), and the full record is in
[load/run-record-2026-10-13.md](load/run-record-2026-10-13.md).

| Scenario | Target | Measured | Verdict |
|---|---|---|---|
| QA-P1: 100 agents, 5,000 clients, 100 req/s for 120 s | reads p95 ≤ 300 ms, log attempt p95 ≤ 500 ms, 0 errors | reads p95 34.9 ms, log attempt p95 67.1 ms, 0 errors, 99.99 req/s | **Met** |
| QA-P2: nightly job under QA-P1 load | ≤ 2 min; API p95 rises ≤ 20% | 4,961 clients in 20.0 s; p95 61.0 → 60.2 ms | **Met** |

The stress ramp from 100 to 400 req/s stayed at p95 ≈ 60 ms with no errors.

Continuing past 400 req/s:
- From 500 req/s, the per-agent limit of 30 logs/min starts answering `429`. That is the
  synthetic workload, not a capacity limit.
- The 15-connection API pool is the first resource to saturate, at about 1,750 req/s. At
  2,000 req/s p95 rises to 189 ms.

These are in-process numbers with the dependencies stubbed at 20 ms. They say nothing about
the deployed network path.

### Integrated mode

`CRM_OUTREACH_MODE=integrated` replaces each demo stand-in with the real service:

| Concern | Demo | Integrated |
|---|---|---|
| Who is calling (every request) | roster in `application.yml` | User Management `POST /internal/v1/authorization-checks` |
| May this agent write for this client | snapshot owner = caller | Client Management `POST /internal/v1/client-access-decisions`, action `RECORD_OUTREACH` |
| Shared audit trail | `outreach.audit` log line | User Management audit ingest, payload AES-256-GCM encrypted |
| Demo seed and reset | yes | no (the reset route answers `404`) |

All of these settings are required. Missing ones stop startup with an error that names each one:

| Variable | Meaning |
|---|---|
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` | User Management base URL (https, or http on loopback) |
| `CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL` | Client Management base URL |
| `CRM_OUTREACH_MACHINE_TOKEN_URI` | Cognito token endpoint for the client-credentials grant |
| `CRM_OUTREACH_MACHINE_CLIENT_ID` / `_SECRET` | This service's machine client |
| `CRM_OUTREACH_LEGAL_ENTITY_ID` | Legal entity sent with access decisions and audit events |
| `CRM_OUTREACH_AUDIT_KEY_ID` / `CRM_OUTREACH_AUDIT_KEY` | Audit payload key: its id, and 32 bytes as base64 |

Every remote call is wrapped and fails closed. Authorization/access checks do not retry inline;
the dedicated snapshot adapter uses its separately bounded retry policy.
User Management or Client Management unreachable → `503` + `Retry-After: 5`, with no data
served and nothing written. An audit delivery that fails stays in the outbox and is retried.

| Call | Connect / read | Circuit breaker | Bulkhead |
|---|---|---|---|
| UM authorization check | 100 ms / 250 ms | opens at 50% of last 20, 10 s, 3 probes | 50 |
| CM `RECORD_OUTREACH` | 100 ms / 250 ms | opens at 50% of last 20, 10 s, 3 probes | 20 |
| UM audit ingest | 500 ms / 1500 ms | opens at 50% of last 10, 30 s, 3 probes | 2 |

Denials never count as failures. Only errors, 5xx/429, timeouts and malformed answers trip a breaker.

**Integration status:** local application and gateway integration are approved within their
documented scope; see [verification and limits](../../docs/features/engagement-outreach/verification.md).
Client Management owns clients, accounts and transactions. Outreach consumes consistent full
captures and preserves its own history; it never queries another service's database.

`CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED` remains **false by default**. Integrated mode refuses foreign/
demo database rows at startup and uses the configured entity for campaigns, population queries,
source data and audit. Missing publication or source age >= one hour returns sanitized `503` with
`Retry-After: 5` for client-dependent reads/writes, counts and campaign operations, including
create/replay, edit, activate/resume, pause/end and same-status responses. Normal authentication,
role and entity checks remain. Published `DELETED` clients return the usual inaccessible-client
`404` for agent profiles, attempts and timelines before freshness checks, including when deletion
was inferred from absence in a complete export. Tombstones/history/closures/audit are retained;
closed outreach alone does not revoke these reads. Background refresh defers while stale.

Requests use one repeatable-read service transaction coordinated with atomic publication. Campaign
response counts are assembled inside the mutation transaction and freshness is rechecked before
commit. A computation crossing the cutoff rolls back. A stale retry after a lost successful
pause/end response does not undo the committed change; retry after fresh publication confirms it
without another event. Integrated catalog queries use the current transaction rather than cached
campaign definitions; demo behavior is unchanged.

Reassignment read access remains delayed until publication: normally 15 minutes plus capture,
transfer and refresh/publication time, potentially extended during failures until the one-hour
cutoff. Live write ownership is rechecked immediately. Already-rendered browser data is unaffected.
Source payloads expire after 24 hours; compact source idempotency receipts are permanent.

Stage D UI regression, infrastructure/private HTTP resolution, and live Cognito/shared-dev acceptance
remain pending. No standalone Account Management API or new transport exception is introduced.

## Layout

```
src/main/java/com/scrooge/crm/engagementoutreach/
  EngagementOutreachApplication.java   only class in the root package
  api/              controllers and DTOs (from step 03)
  domain/           business rules, services, ports; entities and repositories grouped by
                    workflow (client, engagement, campaign, attempt, job, event)
  infrastructure/   adapters, security, configuration
src/main/resources/db/migration/       Flyway migrations (V1 = the full schema)
```

Layering (`api -> domain <- infrastructure`) is enforced by `ArchitectureTest`.
