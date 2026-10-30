# Checkpoint 4: infrastructure-owner handoff

> Dated engineering reference restored from main. Its recorded results and gap inventory describe the original review, not a fresh run. Use [cloud operations](../../../cloud/operations.md) for current deployment steps and [final acceptance](final-acceptance-2026-10-27.md) for the later dated evidence.

24 October implementation follow-up: dev deployment wiring, isolated Aurora database/schema,
dedicated identities/scopes, migration packaging, public ALB routing and an exact private HTTP
origin allowance are now implemented. Automatic sync remains off by default and requires a
separately approved rollout. See [the dev operations guide](../../../cloud/operations.md#deploy-updates).
The gap inventory below records the 22 October inspection; it is not the current deployment
implementation status. No live AWS deployment or shared-environment acceptance is implied.

22 October database-version follow-up: teammate confirmed dev Aurora PostgreSQL 17.7. Use
[the compatibility review](verification.md) for the pinned local 17.7 image and new execution
evidence; original PostgreSQL 18 results are not 17.7 evidence. No Aurora resource/configuration or
deployment change was made. Live engine configuration, extensions/roles and actual platform
migration/runtime privileges still require owner validation and separately authorized acceptance.

Prepared 22 October 2026 against application HEAD `f27ab440` and the actual working tree.
**Stage D's bounded local Feature 6 integration is approved by the user.** The 37 shared hosted
frontend gaps remain separately tracked; approval does not establish full hosted-frontend,
shared-environment or production readiness. This checkpoint prepares documents only. Nothing here
authorizes infrastructure edits, transport exceptions, deployment, synchronization enablement,
push or merge. The next execution requires a separately authorized scope.

Use the [live-acceptance checklist](checkpoint-4-live-acceptance.md) with this handoff.

## Actual implementation and platform gaps

Application source supports integrated User Management authorization/shared audit, live Client
Management write-access decisions, immutable source exports, durable snapshot synchronization,
atomic publication, legal-entity isolation and one-hour source freshness. Default synchronization
is **`CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED=false`** and remains so.

Read-only repository inspection found:

| Existing component and purpose | Current gap / owner action needed before rollout |
| --- | --- |
| `terraform/environments/dev/locals.tf`: service/database map and machine permission sets | Outreach appears in `boundaries`, but not `implemented`/`active` or `machine_scopes`. A boundary entry is not deployment wiring. Owner must review how the existing platform will host the service and isolated database credentials. |
| `terraform/environments/dev/services.tf`: application environment, secret injection, IAM and internal service URLs | No Outreach service configuration or new receiver client-ID mapping. Shared runtime disables Flyway. Existing private service-discovery URLs use HTTP. |
| `terraform/modules/cognito/main.tf` and dev `main.tf`: existing resource servers, clients and staff token customization | No Outreach resource-server scopes or dedicated machine client; Client Management facts scope is absent. Human scope customization currently adds only client read/write. Preserve existing callers/scopes while adding the reviewed requirements below. |
| `.github/workflows/cd.yml`: immutable service images and migration images | Outreach application image is in the image matrix, but migration-image build/push explicitly excludes Outreach. Publishing an image does not wire its service or schema. |
| `scripts/db/check_migrations.py`: disposable provisioning/migration and runtime-role privilege checks | Its five-service schema map omits Outreach. Application Testcontainers migration evidence does not establish platform migrator/runtime-role compatibility. |
| Dev `outputs.tf` and `scripts/deploy/environment.py`: deployment-generated frontend runtime config | Runtime output supplies API base, region, human client and pool; no `cognitoDomain` or `cognitoScopes`. Omission selects existing password auth, not hosted auth. Owner must confirm the intended real Cognito flow; do not insert a domain just to select a different session implementation. |
| `terraform/modules/internal-alb/main.tf` and `api-edge/main.tf`: internal service routing and browser edge | Internal listener/target/origin are HTTP; browser edge requires HTTPS. Outreach internal HTTPS has not been established. Owner must supply a usable approved transport and `/api/v1/outreach` service route; never expose internal snapshot routes. |

These describe checked-in configuration, not current AWS state. No AWS queries, Terraform commands,
workflow execution or resource changes were performed. These files must be explained/reviewed with
the owner and approved before modification under `AGENTS.md`. No module, state boundary, database
schema name, TLS topology or new deployment architecture is prescribed. Bootstrap is out of scope.

## Exact application configuration to supply

All environment values, resource identifiers, secret references, operator assignments and target
revision/digests are **owner-supplied and unverified**. Do not copy local test values or credentials.

| Receiver | Configuration | Required value / constraint |
| --- | --- | --- |
| User Management | `COGNITO_OUTREACH_SERVICE_CLIENT_ID` | Dedicated confidential Outreach machine client ID; optional when absent, denies Outreach when unconfigured. Retain existing mandatory Client/Account/Transaction registrations. |
| Client Management | `CRM_COGNITO_OUTREACH_CLIENT_ID` | Same dedicated ID, distinct from humans/other services and excluded from legacy `CRM_COGNITO_ALLOWED_CLIENT_IDS`. |
| Outreach | `CRM_OUTREACH_MODE` | `integrated`; unset fails startup; demo is not a shared-environment substitute. |
| Outreach | `CRM_OUTREACH_MACHINE_CLIENT_ID`, `CRM_OUTREACH_MACHINE_CLIENT_SECRET` | Dedicated ID and secret-store-injected secret. Receiver registrations contain the ID only. |
| Outreach | `CRM_OUTREACH_MACHINE_TOKEN_URI` | Approved Cognito HTTPS `/oauth2/token` endpoint; client credentials with client-secret-basic. |
| Outreach | `CRM_OUTREACH_USER_MANAGEMENT_BASE_URL`, `CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL` | Reachable approved HTTPS base URLs. Current code permits HTTP only for `localhost`/`127.0.0.1`; private HTTP discovery URLs are incompatible. |
| Outreach | `CRM_OUTREACH_LEGAL_ENTITY_ID` | Exact same trusted entity as User Management `LEGAL_ENTITY_ID` and Client Management `CRM_LEGAL_ENTITY_ID`. No integrated `sg` fallback. |
| Outreach | `CRM_OUTREACH_AUDIT_KEY_ID`, `CRM_OUTREACH_AUDIT_KEY` | Key identifier plus base64 32-byte AES-256 key, injected from approved secrets. Agree key history/rotation/recovery custody; no plaintext key in docs/logs. Receiver does not need the machine secret or Outreach encryption key to ingest opaque ciphertext. |
| Outreach | `CRM_OUTREACH_COGNITO_ISSUER_URI`, `CRM_OUTREACH_COGNITO_JWK_SET_URI` | Actual trusted shared pool issuer and signing-key endpoint. |
| Outreach | `CRM_OUTREACH_COGNITO_ALLOWED_CLIENT_IDS` | Approved human app client IDs only; no dedicated machine ID. |
| Outreach | `CRM_OUTREACH_READ_SCOPE`, `CRM_OUTREACH_WRITE_SCOPE` | Defaults `engagement-outreach/outreach.read` and `engagement-outreach/outreach.write`; align issued tokens to these exact authorities. |
| Outreach | `CRM_OUTREACH_DB_URL`, `CRM_OUTREACH_DB_USERNAME`, `CRM_OUTREACH_DB_PASSWORD` | Service-owned PostgreSQL JDBC URL/login/password, approved TLS and runtime privileges. No source database credentials/access. Owner selects compatible migration/runtime schema and search path for unqualified migration SQL. |
| Outreach | `CRM_OUTREACH_DB_POOL_MAX`, `CRM_OUTREACH_DB_POOL_MIN`, `CRM_OUTREACH_DB_CONNECTION_TIMEOUT_MS` | Defaults 15, 3, 1000. Sync needs a lock connection plus transactional work (at least two), and capacity for normal requests/jobs/events. Check effective settings: common platform `SPRING_DATASOURCE_HIKARI_*` overrides can take precedence. |
| Outreach | `CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED` | **Keep false.** A later approved enablement is a separate operational change; it never bypasses freshness or authorization. |
| Outreach | `SERVER_PORT`, `CRM_OUTREACH_SHUTDOWN_TIMEOUT` | Defaults 8080 and 20s; align gateway/health target and graceful drain budget. |
| Frontend/gateway | Build `VITE_API_MODE=gateway`; deployment `/runtime-config.json` | Real API base/region/pool/public human client, intended auth flow and appropriate scopes. Never ship synthetic tokens or stand-in identity overrides. Local gateway uses `OUTREACH_MANAGEMENT_URL`; hosted routing must be supplied by platform owner. |
| Shared audit | Existing User Management audit configuration/workers | Confirm `AUDIT_TABLE_NAME`, optional `CLIENT_AUDIT_TABLE_NAME`, `AWS_REGION`, `LEGAL_ENTITY_ID`, store permissions and a running designated worker with `AUDIT_DISPATCHER_ENABLED=true`. Existing default is false; API acceptance alone does not prove final-store delivery. No new store/table layout is prescribed. |

Outreach has no `application-aws.yml`. Its base configuration enables Flyway by default;
the owner must explicitly preserve the platform's `SPRING_FLYWAY_ENABLED=false` and run migrations
through the approved migrator path, not grant runtime DDL permissions. Hibernate stays `validate`.

Other implemented canonical settings (not new dedicated environment aliases):
`crm.outreach.events.dispatch-enabled` defaults **true**, with batch 50, max attempts 10, lease 60s,
delivery timeout 10s, max backoff 5m and two workers; `crm.outreach.jobs.enabled` defaults **true**,
batch 200 and statement timeout 30s. Decide worker placement/draining explicitly. Disabling snapshot
sync does not stop audit dispatch or scheduled evaluation, and integrated startup still validates
all integration settings. Startup rejects inconsistent foreign/demo entity or publication caller
metadata even with sync disabled; owner reconciliation is required, never automatic relabel/delete.

## Scopes, contracts and routing

One dedicated machine identity is registered in both receivers. `IntegrationClients` requests one
scope per OAuth registration, using the same credentials; it does not request a broad combined token:

| Requested scope | Purpose and receiver route |
| --- | --- |
| `user-management/authorization.check` | User Management `POST /internal/v1/authorization-checks`, on every Outreach request; authoritative user/role/session decision. |
| `user-management/audit-events.write` | User Management `POST /internal/v1/audit-events`; source inferred as `ENGAGEMENT_OUTREACH`. |
| `client-management/internal.access` | Client Management `POST /internal/v1/client-access-decisions`, action **`RECORD_OUTREACH`** only, with current ownership/deletion/entity decision for writes. |
| `client-management/outreach-facts.read` | Client Management `POST /internal/v1/outreach-client-snapshots`, `GET /{snapshotId}`, `GET /{snapshotId}/clients` under that base; immutable export capture/manifest/pages. Facts scope is fixed in the implementation. |

Do not grant machine human scopes, audit read, promotion APIs or general Client Management access.
Do not grant the new facts scope to humans/legacy callers. Preserve all existing service identities.
Fresh machine/human tokens are needed after permission changes. Human Outreach GET requests require
the read scope; other API methods require write, then live User Management and role/domain checks.
Tokens must be Cognito access tokens for the allowed client, with UUID subject, `origin_jti` and
`auth_time`, valid signature/issuer/expiry. ID tokens or scopes alone cannot establish access.

Staff issuance must add both Outreach scopes through the approved existing mechanism while retaining
shared-service scopes. If hosted OAuth is selected, separately confirm public-client authorization
code/PKCE support, callback/logout URLs, domain, requested/granted scopes and provider restoration.
The checked-in Cognito human client currently declares password/SRP/refresh flows, not hosted OAuth
settings; the checked-in runtime output selects password mode. Do not assume deployed hosted login.
`frontend/public/runtime-config.json` is a local example, not target-environment authority.

Only `/api/v1/outreach` public business routes go to Outreach on its service port. Keep User
Management identity/staff/audit and consolidated Client Management routes directed to their owners.
Keep authorization, audit ingestion, access decisions and snapshot endpoints private; no browser
machine credentials, cross-service database reads or public test controls. Fixture ownership
transfer is test-classpath-only, not a production reassignment API.

## Migration and rollout dependencies (plan, not execution)

1. Owner supplies transport decision, target environment/revision, runtime values/secret references,
   service/database/IAM/routing proposal, current schema histories, operator/window and rollback
   responsibility. If only private HTTP is available, **stop**: current Outreach cannot start with
   those URLs. A separately approved transport design/application review is required; this handoff
   authorizes no exception and chooses no TLS topology.
2. Review migration packaging and restricted-role provisioning against the existing platform. Client
   Management must have its existing chain through **V18**, then
   **V19 `create_outreach_snapshot_exports`**. Outreach needs **V1 `create_outreach_schema`**, then
   **V2 `attempt_log_response`**, **V3 `durable_shared_audit_envelope`**,
   **V4 `durable_client_snapshot_sync`**. Use actual Flyway histories/checksums; never reapply prior
   files manually. Feature 6 adds no User Management migration and Stage D adds none to any service.
3. V19 creates permanent compact receipts plus expiring immutable client payloads; only payloads
   expire after 24 hours. V3 persists the first encrypted audit wire request. V4 creates durable
   runs/pages/staging/publication/anomalies and widens account types/deposit numeric. Verify runtime
   DML/lock privileges with the owner, separate from migrator DDL/history privileges.
4. Through a later approved release, deploy compatible User Management receiver/reader and Client
   Management source/access implementations and client-ID mappings before senders/consumers. All
   source replicas must support snapshot routes before sync, avoiding old-replica 404s. Frontend
   must recognize `ENGAGEMENT_OUTREACH` in audit views.
5. Drain old Outreach dispatchers before V3-compatible senders start. Old senders cannot reproduce
   lost-response ciphertext; uncertain legacy events need explicit reconciliation, not new IDs or
   swallowed conflicts. Coordinate/drain legacy readers and publishers before using Stage C
   generation locks; do not mix incompatible readers with enabled publication.
6. After migrations/receivers/configuration, start compatible Outreach with sync **false**, integrated
   mode and approved transport. Confirm entity/caller consistency and health. With no valid
   publication, client-dependent and count-producing operations intentionally fail closed with 503;
   health readiness is not workflow readiness. Confirm dispatcher disposition before starting an
   image whose event dispatch defaults true.
7. Only after separate authorization, enable sync in the designated shared acceptance environment,
   verify the first complete validated publication and run the live checklist before opening general
   workflows. No manual snapshot seeding, test controls, source database reads or fake identities.
   This document does **not** perform or authorize that enablement/deployment.

If private HTTP is approved instead of internal HTTPS, the application change should permit only
explicitly configured exact service origins: no wildcard or network inference, no HTTPS downgrade,
and no HTTP exception for the Cognito token endpoint. Client Management's `application-aws.yml`
already permits its one private User Management URL in this way.

The facts transport uses a 500 ms connect and two-second read timeout, no redirects, three attempts
with one/two-second backoff plus bounded jitter, `Retry-After` capped at five seconds, one token
refresh on 401, 100-row pages and a 16 MiB response-body limit. Source expiry or staleness starts a
durable replacement run; transient failures keep the original key and cursor. Never clear
checkpoints to recover from an outage.

Turning sync off stops new runs; it does not clear checkpoints, erase prior read access immediately
or disable the one-hour cutoff. Do not delete V19 receipts, V3 envelopes, V4 checkpoints/publication,
client history/tombstones/closures or audit on rollback. Do not roll back to stale-unaware readers
or nondurable audit senders; keep affected workflows/dispatch stopped until compatible recovery.

## Operations and owner deliverables

Sync checks at startup and every minute for recovery, with a new capture due 15 minutes after last
publication. Read access normally follows source capture/publication after that interval plus work
time; outage can extend old-owner reads to the **one-hour source-capture cutoff**. Live write checks
deny old ownership/deletion immediately. Previously rendered browser data cannot be erased.

Owner must arrange observation of sync result/duration/staging/current phase/last success/source age,
DB pool/lock contention, source payload cleanup and permanent-receipt growth, Outreach event delivery
backlog/FAILED records, and User Management outbox-to-final-audit backlog. Existing Micrometer sync
meters: `outreach.snapshot.runs` (by result), `outreach.snapshot.duration`,
`outreach.snapshot.staged.clients`, `outreach.snapshot.staged.pages`, `outreach.snapshot.runs.current`
(phase), `outreach.snapshot.last.success` (epoch seconds) and `outreach.snapshot.source.age` (seconds
since source capture, NaN with no publication). Base web exposure is only
`health,info` and the security chain only permits health outside `/api`; do not assume an accessible
Prometheus/metrics endpoint. Supply an approved observability path and alerts without weakening access.

Liveness `/actuator/health/liveness` and readiness `/actuator/health/readiness` expose no details;
readiness covers process/database, not shared dependencies or fresh facts. Exercise pool/lock and
publication budgets with representative designated data: publication lock wait 5s, operation budget
30s. Source-age alerts must precede the one-hour cutoff; owner chooses alert targets/thresholds and
acceptance capacity, not this document.

Before implementation approval, return a reviewed inventory: chosen environment and revision;
transport/endpoints; IDs/scopes/auth flow; secret references/key custody; database/schema histories
and migration image path; IAM/network/routing plan; compatible rollout/drain/rollback plan;
telemetry/alert owner; synthetic test accounts/clients and permitted failure/restart window.
Secret **values**, tokens and raw credential-bearing logs must not be included.
