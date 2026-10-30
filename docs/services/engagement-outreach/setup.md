# Outreach local setup

Use Java 25, Docker and Bash. Run commands from `services/engagement-outreach/`. Maven must be on PATH for the cross-service integration fixtures.

## Run locally

```sh
test -f .env || cp .env.example .env   # configure the local values before starting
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

For **local integrated development**, first apply all pending migrations (the maintenance receipts
require V5 or later), run Client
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
[final acceptance record](history/final-acceptance-2026-10-27.md).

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
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` … `CRM_OUTREACH_AUDIT_KEY` | **required in integrated mode** | See [Integrated mode](#integrated-mode-configuration) |

Business thresholds (`crm.outreach.rules`, `.logging`, `.scoring`) are in `application.yml`
and are range-checked at startup; see [Tuning the rules](#tuning-the-rules).

Operational settings have defaults in code and are overridable:
- `crm.outreach.events.*`: dispatch on, batch 50, 10 attempts, 60 s lease, backoff up to 5 min,
  2 workers;
- `crm.outreach.jobs.*`: on, batches of 200, 30 s statement timeout.

## Integrated mode configuration

All of these settings are required. Missing ones stop startup with an error that names each one:

| Variable | Meaning |
|---|---|
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` | User Management base URL (https, or http on loopback) |
| `CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL` | Client Management base URL |
| `CRM_OUTREACH_MACHINE_TOKEN_URI` | Cognito token endpoint for the client-credentials grant |
| `CRM_OUTREACH_MACHINE_CLIENT_ID` / `_SECRET` | This service's machine client |
| `CRM_OUTREACH_LEGAL_ENTITY_ID` | Legal entity sent with access decisions and audit events |
| `CRM_OUTREACH_AUDIT_KEY_ID` / `CRM_OUTREACH_AUDIT_KEY` | Audit payload key: its id, and 32 bytes as base64 |

## Tuning the rules

Every business threshold (inactivity months, cooldown, limits, scoring weights, tier cut-offs)
is in `application.yml` under `crm.outreach.rules`, `.logging` and `.scoring`. Each value is
range-checked at startup: out of range, wrong sign, or inconsistent (for example `medium-from`
not below `high-from`) and the service refuses to start, naming the field. Override any value
with an environment variable, for example `CRM_OUTREACH_RULES_DAILYLIMIT=2`.

## Troubleshoot deployed Outreach

A healthy ECS task/readiness check proves that the process and its database are available;
it does not prove that a fresh Client Management publication exists or that Bedrock is enabled.
Do not replace synchronized data with demo facts or bypass freshness checks to clear an error.

### Client data unavailable

Compatibility fix (31 October 2026): Client Management's document verification added
`PENDING_SUBMISSION`, `PROCESSING` and `MANUAL_REVIEW_REQUIRED`. The earlier Outreach decoder
rejected these values, invalidating an entire source generation even when other clients were
approved. Outreach now projects these three known states to `UNVERIFIED` in its own read model.
Source records are untouched; pending clients do not become approved or eligible. Unknown
states still fail validation. No database migration or infrastructure change is required.
After deploying this application fix, normal sync can retry and publish a fresh generation.
If publication still fails, use the diagnostics below; the deployed snapshot's exact contents
have not been read, so this reproduced compatibility bug is not proof of its sole failure cause.

First check the **running task revision**, rather than Terraform's default values, for
`CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED=true`. The worker polls every minute, publishes a new
generation approximately every 15 minutes, and rejects source captures at least one hour old.
Client Management's Clients screen and Outreach's local fact publication are separate reads.

Filter the Outreach container logs for `Outreach snapshot sync`. Failure entries contain a
diagnostic UUID, a controlled `stage` and `outcome`, with no source facts, HTTP bodies,
exception messages or credentials. Successful publications log `stage=PUBLISH outcome=PUBLISHED`.
This diagnostic logging requires the revision containing it to be deployed; older revisions
record the run counters/checkpoints without these log entries.

| Stage/outcome | Next check |
|---|---|
| `CONNECT` / `UNAVAILABLE` | Database connectivity and pool availability. |
| `LOCAL_CHECK` / `LOCAL_STATE` | Existing local provenance, entity and machine-client consistency. Do not delete rows to bypass this guard. |
| `CAPTURE` or `DOWNLOAD` / `AUTHORIZATION` | Outreach's configured machine identity, facts scope and Client Management's registered caller. |
| `CAPTURE` or `DOWNLOAD` / `UNAVAILABLE` | Source/token endpoint reachability, timeouts and source health. |
| `CAPTURE`, `DOWNLOAD` or `STAGING` / `INVALID` | Source contract, required fields, count/order and manifest consistency. |
| `STALE` or `EXPIRED` | Source capture timestamps and persisted replacement-run progress. |
| `PUBLISH` / `UNAVAILABLE` | Publication transaction, database locks and derived-state processing. |

An operator with existing authorized database access can inspect **metadata only**, without
creating a maintenance task, exposing database credentials or reading client payloads:

```sql
BEGIN READ ONLY;
SET LOCAL search_path TO engagement_outreach;
SELECT phase, failure_code, count(*) AS runs, max(completed_at) AS last_completed_at
FROM snapshot_sync_run GROUP BY phase, failure_code ORDER BY phase, failure_code;
SELECT phase, created_at, staged_count FROM snapshot_sync_run
WHERE phase IN ('CREATE', 'DOWNLOAD', 'READY');
SELECT published_at, manifest->>'capturedAt' AS source_captured_at,
       manifest->>'expiresAt' AS source_expires_at
FROM snapshot_publication;
ROLLBACK;
```

These checks identify the failing boundary; a local passing test does not establish which
failure happened in the deployed database. Preserve the old publication while investigating.

### Workflow model unavailable

The workflow model defaults to `disabled`, including integrated mode. A frontend deployment,
code merge or browser AWS login does not configure the service's model or credentials.
An approved deployment must explicitly configure `crm.outreach.workflow.model=bedrock`,
`crm.outreach.workflow.model-id` and `crm.outreach.workflow.region`, and authorize the
Outreach task role for the chosen model. Do not use another service's credentials or silently
fall back to another region/model. Local defaults remain fake/disabled and email remains captured.

The existing five-request limit is **per process**, including correction attempts. It is not
a shared spending cap across ECS replicas or task replacements. Agree deployment usage controls
before enabling shared-account generation; this diagnostic change does not enable it.

### Handover to the infrastructure owner

Outreach owns the application diagnostics and any resulting application fix. The infrastructure
owner owns reviewed task configuration, IAM and deployment. No Terraform or shared AWS changes
are part of this diagnostic patch.

For the project deployment in account `123456789012`, service `engagement-outreach`, Singapore
(`ap-southeast-1`), prepare the following **without enabling inference until acceptance is agreed**:

| Task environment setting | Requested configuration |
|---|---|
| `CRM_OUTREACH_WORKFLOW_MODEL` | `bedrock` only for an explicitly approved live session; otherwise `disabled`. |
| `CRM_OUTREACH_WORKFLOW_MODEL_ID` | Intended model `amazon.nova-pro-v1:0`, subject to read-only confirmation of availability and access in the project account/region. Stop if unsupported; no fallback. |
| `CRM_OUTREACH_WORKFLOW_REGION` | Explicit `ap-southeast-1`, matching this deployment. Personal Sydney acceptance does not establish Singapore/project-account access. |
| `CRM_OUTREACH_WORKFLOW_MAX_LIVE_REQUESTS` | Preserve `5`; this is per process, not five across the two deployed tasks. |
| `CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED` | Already observed as `true` on task revision 13; investigate its failure rather than merely switching it on again. |

Authorize **only Outreach's task role** for the approved inference resource. The adapter calls
non-streaming `Converse`, which requires `bedrock:InvokeModel`; see the
[AWS Converse permissions documentation](https://docs.aws.amazon.com/bedrock/latest/userguide/conversation-inference.html).
Choose the resource ARN after confirming the supported invocation target. Do not copy a personal
CLI profile/static credentials into ECS or grant broad Bedrock access from another service's role.
No SES permissions, subscriptions, worker enablement or email adapter changes are requested here.

For client sync, inspect the metadata queries above or deploy the Outreach diagnostic revision
through the normal reviewed release process and return only the controlled stage/outcome and
timestamps. Check source reachability, the `client-management/outreach-facts.read` scope and the
registered Outreach machine identity **if the failure points to them**. Do not grant permissions
or change source configuration speculatively. A successful new publication must precede checking
Campaigns, Outreach Today and the workflow audience/selector with the signed-in Agent's clients.

After data is healthy, arrange a separately authorized sequential model acceptance pass. One
Generate click can use two calls, including the single correction; failed calls count, output
is capped at 2,200 tokens per call, and input tokens also contribute to usage. The process limit
does not coordinate across replicas/replacements, so do not advertise it as a shared budget cap.
Keep email captured and verify no real sends. Local application tests remain model-mocked.

