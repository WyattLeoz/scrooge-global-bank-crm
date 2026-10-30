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

