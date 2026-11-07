# Outreach local setup

Use Java 25, Docker and Bash. Run commands from `services/engagement-outreach/`.

## Run locally

```sh
test -f .env || cp .env.example .env   # configure the local values before starting
set -a; . ./.env; set +a
docker compose up -d postgres
./mvnw spring-boot:run
curl http://localhost:8086/actuator/health/readiness
```

`.env.example` starts demo mode against the local token stand-in. For integrated mode, start User
and Client Management first and fill in the [integrated settings](#integrated-mode-configuration).

### Database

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

Flyway applies the migrations at startup. V8 is expand-only, so the previous release keeps working
against the same database during a rollout; see [upgrading](#upgrading-from-the-release-with-the-client-copy).

### Demo data

In demo mode the service loads `src/main/resources/seed/outreach-demo.json` at startup, with
every date shifted by whole days so the demo looks the same on any day. Loading is idempotent;
turn it off with `CRM_OUTREACH_DEMO_SEED=false`. The fixture holds which Agent owns each of 24
synthetic clients (Maya 16, Ben 8; no names or other client facts) and the outreach history the
demo starts from. Demo mode answers Client Management's access decisions from those owners.

The stories, by client id suffix:

| Client | Story |
| --- | --- |
| `…01` | Maya's callback, overdue since yesterday 15:00 |
| `…02`, `…03` | Maya's callbacks due today at 10:30 and 16:00 |
| `…04` | Maya's callback due in three days: on Follow-ups, not today |
| `…05` | Said not interested five days ago: an outbound contact breaks `COOLDOWN` |
| `…06` | Four outbound contacts in 30 days: another breaks `ROLLING_LIMIT` |
| `…07` | Asked not to be contacted: closed, outbound contact is a hard block |
| `…08` | Closed earlier as deceased |
| `…09`, `…10` | A completed and a replaced callback, as history |
| `…17` | Ben's callback due today, never in Maya's lists |

The fixture is generated, never hand-edited:

```sh
python3 seed-tools/generate_seed.py          # regenerate (deterministic)
python3 seed-tools/generate_seed.py --check  # fail if the committed file is stale
```

Integrated mode never loads the demo seed. Its outreach history is whatever Agents record against
Client Management's clients; the service has no maintenance commands, and a task started with
`CRM_MAINTENANCE_COMMAND` set fails at once.

## Configuration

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
| `CRM_ALB_TLS_PORT` | unset | The load balancer's HTTPS port (8443 on dev); the image makes a self-signed certificate at start. Leave unset locally |
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` … `CRM_OUTREACH_AUDIT_KEY` | **required in integrated mode** | See [integrated mode](#integrated-mode-configuration) |
| `CRM_CLIENT_ERASURE_QUEUE_URL` | blank | The SQS queue of `client.erased` events ([client erasure](README.md#client-erasure)). Blank: no consumer, as in local runs and tests. When set, `AWS_REGION` is required and the task role needs `sqs:ReceiveMessage`, `sqs:DeleteMessage`, `sqs:ChangeMessageVisibility` and `sqs:GetQueueAttributes` on the queue |

The event dispatcher's settings (`crm.outreach.events.*`: dispatch on, batch 50, 10 attempts, 60 s
lease, backoff up to 5 min, 2 workers) have defaults in code and can be overridden. So do the
erasure consumer's (`crm.outreach.client-erasure.*`: 5 messages per receive, 20 s long poll, 5 s
pause after the queue could not be read).

Settings earlier releases read, such as `CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED`, the development seed
settings and the workflow model settings, are ignored.

## Integrated mode configuration

All of these settings are required. Missing ones stop startup with an error that names each one:

| Variable | Meaning |
|---|---|
| `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL` | User Management base URL (https, or http on loopback) |
| `CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL` | Client Management base URL |
| `CRM_OUTREACH_MACHINE_TOKEN_URI` | Cognito token endpoint for the client-credentials grant |
| `CRM_OUTREACH_MACHINE_CLIENT_ID` / `_SECRET` | This service's machine client |
| `CRM_OUTREACH_LEGAL_ENTITY_ID` | Legal entity sent with access decisions and audit events, and written on new rows |
| `CRM_OUTREACH_AUDIT_KEY_ID` / `CRM_OUTREACH_AUDIT_KEY` | Audit payload key: its id, and 32 bytes as base64 |

One more is optional: `CRM_OUTREACH_CASE_MANAGEMENT_BASE_URL`, Smart Case Desk's base URL, for the
Follow-ups board's cases. When it is blank the board names `CASES` as unavailable.
`CRM_OUTREACH_ALLOWED_PRIVATE_HTTP_ORIGINS` may list `http://user-management.crm.local:8080`,
`http://client-management.crm.local:8080` and `http://client-request-case-management.crm.local:8080`,
and nothing else.

The machine client needs the scopes `user-management/authorization.check`,
`user-management/audit-events.write` and `client-management/internal.access`. Client Management
must accept the actions `RECORD_OUTREACH` and `READ_OUTREACH_HISTORY` from it. The
`client-management/outreach-facts.read` scope that earlier releases used no longer exists.

### Startup warm-up

In integrated mode, after the port opens and before the service reports ready, `AuthorizationWarmUp` takes the caller check through its first-use setup: it fetches Cognito's signing keys, sends User Management 20 checks for a subject no user has (which also fetches and caches the machine token; User Management refuses them and writes nothing), and sends itself 20 requests that are refused with 401. Failures only log, and the User Management breaker is reset afterwards. It is the same warm-up as [Client Management's](../client-management/setup.md#startup-warm-up), where a burst of first sign-ins on a new task otherwise made one machine-token fetch per request and pushed checks past the 250 ms timeout. `CRM_OUTREACH_WARM_UP=false` turns it off; tests do.

The User Management breaker judges the last 100 calls, opens when half failed, stays open 5 s and then lets 10 calls through (`ResiliencePolicy.userManagementAuthorization`). It used to judge 20 and stay open 10 s, which opened on ten slow answers.

## Tuning the rules

The contact rules are in `application.yml` under `crm.outreach.rules`, and the limits on what an
Agent may log under `crm.outreach.logging`:

| Setting | Default | Range |
|---|---|---|
| `rules.not-interested-cooldown-days` | 30 | 0 to 365 |
| `rules.rolling-limit` / `rules.rolling-window-days` | 4 in 30 days | 1 to 50 / 1 to 90 |
| `rules.daily-limit` | 1 | 1 to 10 |
| `logging.max-backdate-days` | 30 | 0 to 90 |
| `logging.future-skew-minutes` | 5 | 0 to 60 |
| `logging.backdated-limit-skip-hours` | 24 | 1 to 720 |
| `logging.max-callback-days` | 30 | 1 to 90 |
| `logging.rate-limit-per-minute` | 30 | 1 to 600 |

Each value is range-checked at startup; a value out of range stops the service, naming the field.
Override any value with an environment variable, for example `CRM_OUTREACH_RULES_DAILYLIMIT=2`.

## Upgrading from the release with the client copy

V8 adds a nullable `legal_entity_id` to attempts, callbacks and closures, fills it in from the
copy, and drops the foreign keys to the copy. It drops no table or column, so the previous release
keeps running during a rollout. While both releases run:

- Rows the previous release writes have no legal entity; this release reads them as the configured
  one. V9, in the next release, fills them in from the copy before dropping it.
- The previous release serialises writes for a client by locking its `engagement_state` row; this
  release uses a per-client advisory lock. Two replicas of different releases do not exclude each
  other, so the daily limit could let two simultaneous contacts for one client through until the
  rollout ends.
- This release replays answers the previous release stored, ignoring the fields it no longer has.
  The reverse does not hold: the previous release expects membership changes in a stored answer,
  so a retry of a request this release answered fails with a server error there instead of
  replaying. This matters only for retries that cross a rollout or a rollback.
- Pending outbox events of removed types still deliver to the shared audit pipeline.

Rolling back the container does not undo V8; the previous release works with it.

## Upgrading to V9

V9 is the contracting step. It needs the release with V8 to be running everywhere first, because
it drops the tables the release before V8 read and wrote. It:

- fills in `legal_entity_id` from the copy on rows written during the V8 rollout, then makes the
  column required on attempts, callbacks and closures;
- deletes attempts recorded by the retired development seed (`source` `DEMO_SEED`), their stored
  answers and the callbacks they booked or resolved. Only shared dev ran that seed; elsewhere it
  matches nothing;
- drops the campaign and priority columns from attempts and callbacks, and the snapshot, sync,
  campaign, engagement, workflow, seed-receipt and job tables.

The release with V8 works on the V9 schema, so rolling the container back one release is safe.
Rolling back two releases is not: the release before V8 needs the dropped tables.

## Troubleshoot deployed Outreach

A healthy ECS task/readiness check proves that the process and its database are available. It
does not include User or Client Management, so an outage of either gives fast `503`s instead of
draining every replica.

| Symptom | Next check |
|---|---|
| Every request is `503 dependency-unavailable` | User Management's authorization checks: reachability, the machine client and its scope. |
| History and recording are `503`, the queue works | Client Management's access decisions: reachability, the machine client, `client-management/internal.access`, and that it accepts both actions for the configured legal entity. |
| History or recording is `404` for an Agent's own client | Client Management's decision: who owns the client and in which legal entity. Outreach has no copy to check. |
| Recording is `422 contact-hard-block` | The client has an open closure in Outreach (`client_closure`), from a "do not contact" outcome or an earlier administrator closure. |
