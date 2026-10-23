# Client Management service

This is the single application for Client, Account, and Transaction behavior — one
deployable service and one service-owned database that owns client profiles, bank
accounts, and imported transaction history. It replaces the former standalone
**Account Management** service (retired) and the never-created standalone
**Transaction Management** service. Authoritative scope is the CS301 project
document; this file is the engineering shape of the consolidated service.

Agents operate on customer records; customers do not receive a CRM login or
client-facing page. An owning Agent records an actual manual identity review through
`POST /api/v1/clients/{clientId}/verification-reviews`, with the reviewed profile
version, explicit findings, attestation and a non-sensitive check reference. A
passing review atomically approves the client and records audit/notification
intent; a failed review is retained without approving the client. Editing the
profile clears approval and requires a fresh review/reference. No document images
or identification numbers are collected. See [manual verification](manual-verification.md)
for the public contract, retry behavior and product steps.

## Service boundary

- **Owner of:** client profiles, lifecycle, verification state, assigned-agent
  ownership; bank-account records and lifecycle; read-only transaction history
  imported from the external core-banking source; transaction-import runs,
  checkpoints, and rejected-record evidence; client, account, and transaction
  access decisions; audit and notification outboxes.
- Other services — and the frontend gateway — read Client, Account, and
  Transaction data only through Client Management APIs. They never read its
  tables directly.
- Transaction import is part of the Client Management bounded context: the
  in-service import scheduler (or the headless `CoreBankingImportApplication` used
  by the local transaction bootstrap) invokes Client Management ingestion logic. It
  is a worker, not a second owner of transaction data.
- No standalone Account or Transaction ECS service exists in the target runtime.

## Domain model

- A client owns zero or more accounts; an account belongs to exactly one client.
- A transaction belongs to exactly one account and one client; its `clientId`
  must equal the client that owns its `accountId`, or the import rejects it.
- Clients and accounts use soft deletion. Deletion never cascades into immutable
  transaction history, and account deletion no longer fails because historical
  transactions reference the account. Hard deletion and cascading transaction
  deletion are prohibited.

### Transaction record

| Field | Rule |
| --- | --- |
| `transactionId` | CRM-generated UUID; stable for the record's life. |
| `sourceSystem`, `bankTransactionId` | Source identity; `(sourceSystem, bankTransactionId)` is unique and is the import idempotency key. |
| `clientId`, `accountId` | Required references; association is immutable after create. |
| `type` | `DEPOSIT` or `WITHDRAWAL`. |
| `amount` | Positive `NUMERIC(19,4)` decimal serialized as a JSON number; binary floating point is prohibited. |
| `currency` | ISO 4217 code, validated against the account currency. |
| `occurredAt`, `sourceUpdatedAt`, `importedAt` | Instants stored as `TIMESTAMPTZ`. |
| `status` | `COMPLETED`, `PENDING`, or `FAILED`. |

CRM users cannot create, modify, or delete transactions; the external source is
authoritative for transaction content.

## Public APIs

Read-only transaction routes (no public write API exists):

```http
GET /api/v1/clients/{clientId}/transactions
GET /api/v1/accounts/{accountId}/transactions
GET /api/v1/transactions/{transactionId}
```

Collections use zero-based pagination (default `size=50`, max `100`), default
sort `occurredAt,desc`, and optional `status`, `type`, `from`, `to` filters
(inclusive ISO 8601 instants). Detail returns `404` for absent or inaccessible
records, indistinguishably.

Existing Client and Account routes stay under `/api/v1`: `POST|GET /api/v1/clients`,
`GET|PUT|DELETE /api/v1/clients/{clientId}`, `GET|POST /api/v1/clients/{clientId}/verification-reviews`,
`GET /api/v1/clients/{clientId}/activity`, `POST /api/v1/accounts`,
`GET /api/v1/accounts/{accountId}`, `DELETE /api/v1/accounts/{accountId}`, and
`GET /api/v1/clients/{clientId}/accounts`.

## Transaction import

The external core-banking source is a separately runnable simulator under
`services/client-management/simulator/`: `GET /transactions/changes` with a
bounded page size and an opaque cursor, protected by OAuth 2.0 client
credentials. It is a dummy external HTTP process, not a bank system.

Amazon EventBridge Scheduler starts one import run per hour. For each page the
worker loads the committed cursor, fetches the next page, validates the envelope
and every record, resolves the client/account relationship, idempotently
inserts or updates accepted transactions, stores sanitized rejection evidence,
and commits accepted rows, rejections, counts, and the next cursor atomically.
The cursor advances only with the page transaction, so a crash replays the same
page safely and no source change is skipped or duplicated. A newer source change
updates source-owned fields without changing `transactionId`, `clientId`, or
`accountId`. Rejected payloads and import-run records are retained 30 days and
then purged; immutable audit records are not affected.

## Authorization

The default custom scopes are:

- `client-management/clients.read`
- `client-management/clients.write`
- `client-management/internal.access`

Account operations keep `accounts.read` / `accounts.write`; transaction reads use
`client-management/clients.read`. Create these scopes on a Cognito resource server
and allow the appropriate scopes on each app client. Public APIs accept Cognito
human access tokens only, and access tokens must have `token_use=access` (ID tokens
are rejected).

Validation follows the official [Amazon Cognito JWT verification guidance](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-tokens-verifying-a-jwt.html), [Cognito access-token claim reference](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-the-access-token.html), and [Spring Security resource-server JWT guidance](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html). Cognito identifies the issuing app client in an access token with `client_id`; an optional `aud` is a separate resource-binding claim and is not substituted for that check.

Every `/api/**` request also calls User Management `POST /internal/v1/authorization-checks` with token-derived `sub`, `origin_jti`, and `auth_time`, and obtains a fresh current-role, account-status, and session decision; positive decisions are never cached. Client Management obtains and caches only its own client-credentials access token, never retries a check, and applies a maximum 250 ms connection/read timeout; the authorization check never forwards the human bearer token. The Root-only `/internal/v1/promotion-transitions/**` handover routes are the one exception to inbound-token forwarding: they pass the validated Root bearer to User Management's public promotion-read and user-read APIs. Only an authoritative `ACTIVE` `AGENT` decision is accepted, and only an active Agent assigned to the client may read that client's accounts or transactions — Admin and Root Admin have no client or transaction access. Session denials map to `401`, account/role/entity denials to `403`, and timeout, outage, malformed response, or machine-authentication failure to `503`; absent and inaccessible resources are indistinguishable. The actor identity comes from the validated token and the authoritative User Management response — request bodies and query parameters cannot override it — and the actor's legal entity always comes from trusted deployment configuration. Mutating use cases must call `ClientOperationAuthorizationService.reauthorizeMutation` inside their transaction immediately before changing locked state.

## Audit

```text
Client Management audit outbox -> User Management internal audit API -> DynamoDB (immutable)
```

Client Management never writes DynamoDB directly and publishes no audit SQS
queue. Business transactions append encrypted/minimized audit intent and encrypted
notification recipients to PostgreSQL through provider-neutral domain ports; denied
and dependency-failed current-state authorization checks append a separate minimal
event containing no bearer token, refresh-family identifier, authentication time,
role, or account-status snapshot. Immutable event history is separated from mutable
delivery state. Successful and denied client/account/transaction reads, import
start/end and outcomes, rejections, and simulator failures are recorded as sanitized
intent — no payloads, amounts, tokens, or unnecessary identifiers. A successful
read returns only after its audit intent is durably committed. The audit dispatcher
delivers to User Management's shared audit API (see `INTEGRATION.md` §6) and the SES
dispatcher delivers email; both provide retries and redrive, and the local outboxes
guarantee durable local capture.

## Legal-entity isolation

Each deployment processes exactly one configured legal entity (Singapore is the
first; another entity is deployed separately from the same Terraform modules).
The legal entity comes from trusted configuration, never from a request body.
Records that do not belong to the configured entity are rejected and audited.

## Persistence

One service-owned schema, `client_management`, inside the shared Aurora
Serverless v2 PostgreSQL cluster. Flyway migrations live under
`src/main/resources/db/migration/client-management/`. Soft deletion everywhere;
instants stored `TIMESTAMPTZ` in UTC.

## Consolidation status

The consolidation design is approved and the capability is implemented in Client
Management. `services/account-mgmt/` has been removed from the build. The one-shot
account-migration command, the frozen legacy/forward Account contracts and the
Phase 0 baseline were retired with it; they remain in git history.

Overall status is **implementation complete / AWS verification pending**: local
gates pass, but the no-dual-write production cutover and all AWS checks remain
gated and unexecuted. No AWS deployment has been performed, and local build
evidence must not be represented as AWS deployment evidence.

## CI quality gates

[Repository CI](../../../.github/workflows/ci.yml) selects affected services and runs Client
Management's `mvn clean verify`, requires executed integration tests, uploads test reports, builds
the service image, and scans it for high/critical vulnerabilities. Separate jobs check database
migrations, scan source for secrets, and validate and plan Terraform.

[CD](../../../.github/workflows/cd.yml) publishes application and migration images, then runs the
shared development deployment tooling. The migration image uses the shared
[`scripts/db/migration.Dockerfile`](../../../scripts/db/migration.Dockerfile), with this service's
SQL and the shared history-permission callback. See the [database release tooling](../../../scripts/db/README.md)
for migration checks and provisioning details.

Run the service checks from `services/client-management/`:

```sh
docker info
mvn clean verify
docker build -t client-management:ci .
```

Docker must be available for PostgreSQL Testcontainers tests. Review `target/surefire-reports/` and
`target/failsafe-reports/` for results; skipped integration tests are not proof of a passing integration
run. The optional workload and recovery probes are described in the [load-testing guide](../load/README.md).

## Running locally

Requires Java 25, Maven 3.9+, and PostgreSQL 18 (18.6). The ECS task definition injects production secrets from Secrets Manager at task launch; the local profile contains synthetic local-only credentials.

The local profile imports the ignored `.env` file. Copy `.env.example` to `.env`, then configure the PostgreSQL connection, host port, application port, timeouts, deployment region, Cognito issuer, JWKS URI, allowed frontend app-client ID, User Management and synthetic core-banking base/token URLs and machine client credentials, payload-encryption key ID and key, and trusted legal-entity ID there. Compose reads the same `.env` automatically, so the database container and application share credentials without tracked secrets. `DB_URL` must use the same host port as `DB_HOST_PORT`. The committed example contains synthetic values only; production secrets must come from the deployment secret mechanism rather than an `.env` file.

```powershell
docker compose up -d postgres
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
mvn verify
```

The API base path is `/api/v1`.

With the local profile running, interactive documentation is available at `http://localhost:<SERVER_PORT>/swagger-ui.html`. The complete JSON and YAML contracts are at `/v3/api-docs` and `/v3/api-docs.yaml`; grouped contracts are at `/v3/api-docs/public` and `/v3/api-docs/internal`. Documentation endpoints are disabled in the default and production profiles.

### Shared development dependency transport

The `aws` profile explicitly permits `http://user-management.crm.local:8080` as the User Management
private HTTP base URL through `crm.user-management.allowed-private-http-base-url`. This temporary
shared-dev connection is not encrypted. Other profiles retain HTTPS or loopback HTTP validation;
local developers can use `http://127.0.0.1:8081`. URL credentials, query strings, fragments, and
non-root paths remain invalid even with the explicit allowance.

The AWS profile also retains an unavailable loopback Account Management endpoint for legacy
configuration. It does not deploy an Account Management service or change the consolidated ownership
described above; operations still depending on that external endpoint fail closed.

## Deployment prerequisites

Complete this checklist before deploying the service. Do not put passwords, client secrets, private keys, or other secret values in source control or chat; create and reference them through AWS Secrets Manager.

- Access to the approved AWS account and deployment region through an IAM role or IAM Identity Center.
- The target VPC ID, private subnet IDs spanning at least two Availability Zones, and security group IDs for the frontend gateway and backend services that are allowed to call Client Management.
- Immutable image references for the application, shared database provisioning task (`scripts/db/Dockerfile`), and service migration task (`scripts/db/migration.Dockerfile`).
- An ACM certificate ARN and an internal DNS name for the private HTTPS Application Load Balancer.
- Cognito issuer URI, JWKS URI, token endpoint, client IDs, and final OAuth scopes for the combined Client Management and User Management contracts.
- Verified SES identity and the production sender address used by the notification task role.

The frontend server or gateway and approved backend callers must call Client Management through the Terraform-managed internal ingress. User browsers must not call this service directly. The Terraform root requires network, certificate, OAuth, image, and secret references so an incomplete environment cannot be mistaken for production-ready deployment. Database provisioning and migration tasks run before the ECS service is started.

The generated consumer artifact is `openapi/client-management-v1.json`; its curated examples live in `openapi/client-management-examples-v1.json`. Regenerate the combined artifact after endpoint changes using the opt-in `OpenApiIT.regeneratePublishedContractWhenRequested` test with `-Dcrm.regenerate-openapi=true`, then update `src/test/resources/contracts/compatibility/client-management-v1.sha256`.

The live raw contract can also be inspected from a running local profile:

```powershell
$serverPort = 8080 # Use the SERVER_PORT value configured in .env.
$contract = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:$serverPort/v3/api-docs"
$contract.Content | ConvertFrom-Json | ConvertTo-Json -Depth 100
```

## Container build and runtime operations

The service provides a reproducible, non-root multi-stage Dockerfile optimized for AWS ECS Fargate and local containerized deployment:

- **Build Image**:
  ```powershell
  mvn package -DskipTests
  docker build -t scrooge/client-management:latest .
  ```
- **Local Compose Execution**:
  ```powershell
  docker compose up -d
  ```
- **Runtime Health Probes**:
  - **Liveness** (`GET /actuator/health/liveness`): Monitors process health without dependency cascading. Returns `200 OK` (`{"status":"UP"}`) when the process is alive.
  - **Readiness** (`GET /actuator/health/readiness`): Monitors service and database readiness. Returns `200 OK` (`{"status":"UP"}`) when PostgreSQL connectivity is verified; returns `503 Service Unavailable` (`{"status":"DOWN"}`) if the database is unreachable.
  - Public probe endpoints enforce `show-details: never` to prevent sensitive internal connection or stack trace leakage.
- **Graceful Shutdown**:
  Containers handle `SIGTERM` with graceful connection draining up to `SERVER_SHUTDOWN_TIMEOUT` (default `20s`).

## Legal-Entity Data Infrastructure

The service's active infrastructure is composed by [`terraform/environments/dev/main.tf`](../../../terraform/environments/dev/main.tf) from reusable Terraform modules:

- **Aurora Serverless v2 PostgreSQL**: Auto-scales dynamically between 0.5 and 16.0 ACUs in place without disruption.
- **Multi-AZ Failover**: 2 `db.serverless` instances (`AuroraPrimaryInstance` writer and `AuroraStandbyInstance` reader with `PromotionTier: 1`) across distinct AZs for automated sub-30-second failover.
- **Security & Private Networking**: No public database access; application and importer access is scoped through Terraform-managed security groups, and PostgreSQL connections require TLS.
- **Encryption & Backups**: Customer-managed KMS key with annual rotation (`EnableKeyRotation: true`), 30-day continuous PITR automated backups, and deletion protection enabled.
- **Secrets Management & Connection Pool Refresh**: The master credential is managed by RDS and the application credential is stored in Secrets Manager. HikariCP retires database connections after at most 15 minutes, but injected ECS secret values are fixed for the life of each task and credential rotation requires task replacement. The database application role must be provisioned and granted before the application can connect.

## Legal-Entity Application Infrastructure

The combined service compute and networking tier is provisioned by the same Terraform root:

- **Application Load Balancer (ALB)**: Internal load balancer deployed across private subnets. Only security groups supplied as approved frontend-gateway or backend callers can connect on port 443. The load balancer has no HTTP listener and requires an ACM certificate for its TLS 1.3/1.2 HTTPS listener (`ELBSecurityPolicy-TLS13-1-2-2021-06`).
- **Required deployment inputs**: Terraform requires the ACM certificate, Cognito settings, immutable image references, and Secrets Manager ARNs. ECS resolves secret values at task launch, so changed secret versions require a new task deployment. Keep prior payload-encryption keys available until all encrypted outbox records using them have been delivered or migrated.
- **Target Group & Readiness Routing**: Routes traffic to ECS Fargate IP targets on port 8080 with health checks targeted at `/actuator/health/readiness` (15s interval, 5s timeout, 2 healthy / 3 unhealthy thresholds). Tasks receive traffic only when both the application and database connectivity are healthy. Deregistration delay is set to 20 seconds to match the container's graceful shutdown window.
- **Private Multi-AZ ECS Fargate Deployment**: Tasks run in private isolated subnets across 2+ AZs with `AssignPublicIp: DISABLED`. The application security group allows inbound traffic strictly and exclusively from the ALB security group on port 8080.
- **Deployment Circuit Breaker & Automatic Rollback**: ECS service configured with `MinimumHealthyPercent: 100`, `MaximumPercent: 200`, and `DeploymentCircuitBreaker` with `Enable: true` and `Rollback: true`, guaranteeing zero-downtime rolling updates and automatic rollback on container startup or health check failures.
- **Application Autoscaling**: Managed via Application Auto Scaling with a baseline of 2 tasks (multi-AZ) up to 10 tasks, driven by target tracking scaling policies on average CPU utilization (70%) and average memory utilization (70%). Application autoscaling is explicitly decoupled from Aurora Serverless v2 database capacity scaling.
- **Least-Privilege IAM Roles**:
  - `TaskExecutionRole`: Grants permissions for ECR image pull, CloudWatch logging (`awslogs`), and Secrets Manager secret resolution at container launch.
  - `TaskRole`: Attaches the data stack access policy (`ClientManagementDataStackAccessPolicy`) for database secret access, plus scoped SES send permissions. Client Management has no DynamoDB permission; shared audit goes through User Management for the legal-entity sender address.
- **Operational Logging**: CloudWatch Log Group `/ecs/crm-${LegalEntityId}-${Environment}-client-management` with 30-day retention matching the project operational log lifecycle (LCC08).

## Where to look

| You want | Read |
| --- | --- |
| Consumer integration guide | `services/client-management/docs/INTEGRATION.md` |
| Operational runbook (backup, restore, failover, redrive) | `services/client-management/docs/RUNBOOK.md` |
| Compliance record (NFRs 1–13, Appendix 1 principles) | `services/client-management/docs/COMPLIANCE.md` |
| Infrastructure | `terraform/environments/dev/`, `terraform/modules/` |
| Coding rules | `AGENTS.md` |

## Promotion assignment storage

See the [assignment guard schema](../src/main/resources/db/migration/client-management/V16__add_agent_promotion_assignment_guards.sql)
and [integrity migration](../src/main/resources/db/migration/client-management/V17__strengthen_promotion_assignment_integrity.sql)
for the guard/attempt tables and constraints. Assignment-writer behavior is implemented by
[the assignment store](../src/main/java/com/scrooge/crm/clientmanagement/infrastructure/promotion/JdbcPromotionAssignmentStore.java)
and [guard locking](../src/main/java/com/scrooge/crm/clientmanagement/infrastructure/promotion/AgentAssignmentGuardLocks.java).


## Outreach machine access (checkpoint 1)

`CRM_COGNITO_OUTREACH_CLIENT_ID` optionally registers a dedicated outreach machine client.
Keep it separate from `CRM_COGNITO_ALLOWED_CLIENT_IDS`; blank/missing leaves it denied.
POST `/internal/v1/client-access-decisions` is permitted for this identity with
`client-management/internal.access`, action `RECORD_OUTREACH`, and the configured
`CRM_LEGAL_ENTITY_ID`. Its client-credentials token needs no human session claims. Existing
callers and public user/session checks retain their current behavior. The response carries
no profile data and checks current owner/entity/non-deleted status. Snapshot APIs are not
part of checkpoint 1. See the repository's Feature 6 checkpoint review and infrastructure handoff.


### Checkpoint 3 Stage A: Outreach facts source

The same optional dedicated machine registration can use **only** the additional routes below
with the separate `client-management/outreach-facts.read` scope. It does not need the human
claims/scopes; human tokens and all existing callers remain denied even if given this scope.
The existing access-decision permission and public API authentication do not change.

- POST `/internal/v1/outreach-client-snapshots`, JSON `{}`, required UUID `Idempotency-Key`:
  201 on creation, 200 on identical replay; immutable manifest with source capture/expiry time.
- GET `/internal/v1/outreach-client-snapshots/{snapshotId}`: original live manifest.
- GET `/internal/v1/outreach-client-snapshots/{snapshotId}/clients?size=100&cursor=...`:
  stable UUID-ordered rows, default size 100 / maximum 500, opaque export-bound cursor.

V19 creates `outreach_snapshot_receipt` and `outreach_snapshot_client` in Client Management's
own schema. Apply it through the normal migration workflow before releasing this API; no shared
infrastructure is modified here. The source uses existing `CRM_LEGAL_ENTITY_ID` and optional
`CRM_COGNITO_OUTREACH_CLIENT_ID`; it introduces no required environment variables, secret, remote
URL or database connection. Every source/account join filters the same client and legal entity.

Capture/materialization is one repeatable-read transaction (30-second transaction budget), not
an open transaction across HTTP pages. Original deposits are decimal strings, include valid zero,
and aggregate only non-deleted SGD accounts. Count all non-deleted accounts regardless of status;
keep exact source types. Deleted clients remain explicit tombstones. No contact details, NRIC,
current balances or transaction history are exported. All responses are no-store.

Payloads expire at capture + 24 hours. Known expired exports/keys return 410; foreign/unknown
exports return 404. Cleanup runs hourly in batches of at most 20 exports and removes **payloads
only**, so physical deletion may lag logical expiry during backlog. Receipts have no TTL and
remain after cleanup/restart and local validation fixture resets; unexpired export pages also
survive those fixture resets. Never prune them or reuse an expired key. New runs require new
persisted keys. Storage failures return sanitized problem+json 503 with Retry-After, without
recapturing under a failed receipt lookup. Metadata storage grows with successful captures.

Signed production-validator tests and `OutreachSnapshotExportIT` cover the source contract;
run `JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn verify` in this service. The required source test
fails rather than skips if Docker is absent. Use disposable test resources. This source does
not populate Outreach queues: consumer/publication/campaign isolation/freshness guards remain
Stage B/later work and must not be advertised as implemented. See the Feature 6 contract/ADR.
