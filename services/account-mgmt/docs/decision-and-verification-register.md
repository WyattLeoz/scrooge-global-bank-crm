# Account Management decision and verification register

Status date: 2026-09-21

This register tracks the decisions, external contracts, and verification material needed to make Account Management production-ready. A status is based only on artifacts and code present in this checkout; an assumed endpoint or locally implemented consumer is not treated as an approved provider contract.

## Status legend

- **Complete**: the decision is approved, implemented, documented, and locally verified to the extent the environment permits.
- **Approved design**: the owner and contract direction are agreed, but implementation and verification remain open.
- **Partial**: useful implementation exists, but required external agreement, provider behavior, or deployment verification is missing.
- **Decision required**: the codebase contains an explicit implementation choice that still needs owner or assessor approval.
- **Blocked — external input**: Account Management cannot safely finish the item from this repository alone.
- **Pending verification**: implementation exists, but the authoritative environment has not run it.

## Progress summary

| Item | Topic | Status | Current result |
|---|---|---|---|
| 1 | Client integration direction | **Complete** | Account uses Client's implemented eligibility, reservation, and access-decision contracts with machine OAuth. |
| 2 | Transaction Management source | **Blocked — external input** | No provider repository or approved Account-ID reference contract is available. |
| 3 | Shared Audit owner | **Implementation complete locally** | User owner, Account and Client producers, Client filtered read, shared IaC, observability, and cross-service emulator verification are done. Cognito scope grants (`scripts/grant-shared-audit-scopes.sh`) and every AWS-only check remain. |
| 4 | Account deletion policy | **Decision required** | Current behavior is an idempotent soft-deletion tombstone; the brief can be read as requiring physical deletion. |
| 5 | Service-to-service authentication | **Partial** | Account → Client and Account/Client → shared Audit are implemented; Cognito provisioning and staging verification remain. Account → Transaction remains undefined. |
| 6 | Supplementary requirements | **Blocked — external input** | The main project brief is present, but the referenced implementation request and named supplementary documents are absent. |
| 7 | Java 25 verification environment | **Local verification complete / CI pending** | All three services pass their full Java 25 suites with Docker locally; no CI run exists yet for these commits. |

## 1. Client integration direction

**Status: Complete**

Decision: Account Management adopts Client Management's implemented internal contracts and uses client-credentials OAuth with scope `client-management/internal.access`.

Implemented flow:

1. `POST /internal/v1/client-eligibility-checks`
2. `POST /internal/v1/client-lifecycle-reservations`
3. Persist Account state, audit outbox state, and the reservation-commit command atomically.
4. `POST /internal/v1/client-lifecycle-reservations/{id}/commit` through the durable dispatcher.
5. Best-effort `POST /internal/v1/client-lifecycle-reservations/{id}/release` if local persistence fails.
6. `POST /internal/v1/client-access-decisions` for reads and deletion.

The reciprocal Client deletion guard is also implemented as `GET /internal/v1/client-account-summaries/{clientId}`, protected by `account-management/internal.access` and `X-Legal-Entity-ID`.

Verification completed:

- Account and Client consumer-contract tests cover the endpoint paths, headers, and response shapes.
- Reservation tests cover late `ACQUIRED → COMMITTED`, `EXPIRED → COMMITTED`, idempotent `COMMITTED → COMMITTED`, and the `RELEASED` conflict.
- Local Account tests: 26 passed.
- Focused Client tests: 10 passed.

Remaining deployment check: provision the real Cognito clients/scopes and execute a cross-service staging test. This does not reopen the integration-direction decision.

## 2. Transaction Management source

**Status: Blocked — external input**

Current Account-side assumption:

- `GET /internal/v1/accounts/{accountId}/transaction-reference`
- Response: `{ "hasReferences": true|false }`
- A referenced account cannot be deleted.
- Dependency failure aborts deletion.

The current adapter forwards the human bearer token because no Transaction machine-client contract exists. This is explicitly not production-ready.

Required material:

- Transaction Management repository and branch, API specification, or owner-approved contract.
- A decision on whether Transaction records will store `accountId`.
- If `accountId` will not be stored, an approved alternative that unambiguously checks references for one Account. `clientId` alone is insufficient when a client can have multiple accounts.
- Provider endpoint, response/error semantics, timeout behavior, OAuth client identity, and scope.

Completion tasks:

- [ ] Obtain an owner-approved provider contract.
- [ ] Resolve the Transaction-to-Account association model.
- [ ] Replace human-token forwarding with client-credentials authentication.
- [ ] Add provider/consumer contract tests and cross-service verification.

## 3. Shared Audit consolidation

**Status: Implementation complete locally / Cognito scope grants and AWS verification pending**

Approved direction:

- User Management is the sole owner of the canonical audit contract, ingestion API, immutable DynamoDB store, and combined audit reads.
- Account Management and Client Management retain transactional PostgreSQL outboxes and deliver through machine-authenticated HTTP.
- Client Management stops writing to and reading from the audit DynamoDB table directly.
- User Management's own events use the same canonical domain and storage model without an HTTP loopback.
- Existing environments contain development data only. The audit table may be recreated using the canonical schema; no legacy migration, compatibility reader, or dual-write period is required.

Implemented locally in Account Management:

- Account mutations and successful reads append audit intents to a transactional outbox, using the authoritative CRM user ID as `actorId`.
- `HttpAuditAdapter` sends the canonical version-1 envelope to User Management through the dedicated `user-management-audit` client-credentials registration, which requests `audit-events.write` only.
- Owner responses are classified explicitly. The outbox has durable `PENDING`/`DELIVERED`/`FAILED` state (V5), three attempts with bounded exponential backoff, retained terminal failures, redrive, and low-cardinality metrics.

Current remaining gaps:

- The Cognito grants of `audit-events.write` (Account) and `audit-events.write`/`audit-events.read` (Client) must be applied per legal entity with `scripts/grant-shared-audit-scopes.sh`. The script is AWS-only and has not been run.
- Shared infrastructure deployment, production metrics/alarms, and every AWS-only check remain open.

User Management progress recorded on 2026-09-21:

- Published and parser-validated the canonical ingestion and filtered-read OpenAPI contract.
- Added route-specific write/read scopes and machine-principal source derivation.
- Added schema-versioned canonical validation, deterministic digesting, payload exclusivity, legal-entity matching, and bounded encrypted payload handling.
- Converted User-owned delivery to the canonical DynamoDB item schema while retaining conditional create-only writes and identical-replay/conflict classification.
- Added safe combined responses and a Client-source/legal-entity/client-ID filtered read.
- Full User Management local unit/architecture/controller/contract suite passed on Java 25: 742 tests.
- The latest complete Docker-backed verification report contains 134 passing LocalStack/PostgreSQL integration tests. All AWS-environment checks remain pending.

Account Management progress recorded on 2026-09-21:

- Added migration V5, which renames `actor_subject` to `actor_id` and adds delivery status, next attempt, error category, failure time, redrive count, state check constraints, and a pending index.
- Replaced the unauthenticated audit client with the OAuth-backed User Management client and mapped outbox rows to the canonical envelope. The repository-level shared-audit contract check verifies that Account's `account-created.json` fixture is byte-identical to the owner fixture without coupling Account's own test suite to User Management's source tree.
- Classified `201`/`200` as delivered, `409` as an integrity failure, other `4xx` as permanent failures, and `429`/`5xx`/transport errors as retryable. Added `SKIP LOCKED` polling, attempt/terminal/backlog metrics, and `AuditRedriveService`.
- Removed `AUDIT_SERVICE_URL` from configuration and Terraform.
- The Account suite passed on Java 25: 67 unit/adapter/contract tests. The latest complete Docker-backed report contains 6 passing Testcontainers ITs, including `AccountSchemaIT` for the V5 state constraint and `actor_id` replay uniqueness.

Client Management progress recorded on 2026-09-21:

- `UserManagementAuditAdapter` replaces `DynamoDbAuditStoreAdapter` for both delivery and the activity read, through the `user-management-audit` client-credentials registration (`audit-events.write` and `audit-events.read`).
- Business events map to the `CLIENT_*` canonical actions, and `SUCCESS` is sent as `SUCCEEDED`. The encrypted change data is forwarded as base64 of the exact ciphertext bytes plus its key ID. Authorization denials and failures are sent as `CLIENT_AUTHORIZATION_CHECKED` with a bounded `reasonCode`. The repository-level shared-audit contract check verifies that Client's `client-updated.json` fixture is byte-identical to the owner fixture without coupling Client's own test suite to User Management's source tree.
- `409` and other `4xx` responses fail the outbox row immediately, with category `INTEGRITY_CONFLICT` or `PERMANENT_REJECTION`. `429`, `5xx`, and transport failures keep the existing 3-attempt backoff. A tagged `crm.audit.dispatch.terminal{category}` counter was added.
- The activity read fails closed on any item outside the Client source, the requested client, or the caller's legal entity, and on any unknown action or outcome. The public response is unchanged.
- Removed the DynamoDB SDK, configuration, and adapter, the Client task-role DynamoDB statement, and the table-name environment variable. The payload-encryption key access is retained.
- The Client suite passed on Java 25: 273 unit tests. The latest complete Docker-backed report contains 103 passing Testcontainers ITs, with the 2 opt-in load tests skipped.

Shared infrastructure and combined verification recorded on 2026-09-21:

- Added `infra/shared-audit-stack.yaml`. It defines the canonical table and both indexes, a customer-managed KMS key, PITR, deletion protection, `Retain` policies, no TTL, a resource policy denying item rewrite and removal, and a User Management-only access policy (`PutItem`/`GetItem`/`Query`). `SharedAuditStackContractTest` holds it to the adapter.
- Added the `crm.audit.ingestion{source,outcome}` metric and safe logs to User Management ingestion. `docs/shared-audit-operations.md` covers wiring, rollout and rollback order, dev recreation, metrics, alarms, redrive and safe diagnostic fields.
- Latest local Java 25 and Docker-backed verification evidence:
  - User Management: 742 unit tests and 134 ITs. One run hit a transient Testcontainers PostgreSQL SSL connection error in `OnboardingApiIT` before any test ran; the class and the full suite passed on rerun.
  - Account: 67 unit tests and 6 ITs.
  - Client: 273 unit tests and 103 ITs, with the 2 opt-in load tests skipped.
  - `cfn-lint` 1.56.3, `terraform validate` and `terraform fmt`, JSON, YAML, fixture byte-equality and `git diff --check` all passed.

### Approved target architecture

1. A producer commits its business change and canonical audit intent in one local PostgreSQL transaction.
2. Its dispatcher obtains a client-credentials token and calls User Management's `POST /internal/v1/audit-events`.
3. User Management validates the machine identity, legal entity, source-specific event vocabulary, identifiers, occurrence time, outcome, and payload bounds.
4. User Management derives `sourceService` from the authenticated machine client instead of trusting the body.
5. User Management computes the canonical content digest and conditionally writes the event to DynamoDB.
6. The producer marks its outbox event delivered only after a new-event or identical-replay response.

Only User Management receives DynamoDB audit-table permissions. Account and Client communicate with the owner through versioned internal APIs.

### Canonical event contract

The version-one request envelope is:

```json
{
  "schemaVersion": 1,
  "eventId": "00000000-0000-0000-0000-000000000000",
  "idempotencyKey": "producer-stable-key",
  "legalEntityId": "SG",
  "correlationId": "correlation-reference",
  "actorId": "authoritative-user-or-system-reference",
  "userId": "optional-user-uuid",
  "clientId": "optional-client-uuid",
  "accountId": "optional-account-uuid",
  "action": "ACCOUNT_CREATED",
  "outcome": "SUCCEEDED",
  "reasonCode": "optional-bounded-system-reason",
  "occurredAt": "2026-09-21T00:00:00Z",
  "encryptedPayload": {
    "keyId": "optional-client-key-id",
    "ciphertext": "base64"
  }
}
```

Contract rules:

- `schemaVersion`, `eventId`, `idempotencyKey`, `legalEntityId`, `correlationId`, `actorId`, `action`, `outcome`, and `occurredAt` are required.
- `sourceService` is stored but never accepted from an external request; it is derived from the configured caller identity.
- User-owned events derive `legalEntityId` from trusted deployment configuration; external producers must send the matching value.
- System-originated events use an explicit bounded system actor reference instead of a missing or invented human identity.
- Outcomes are exactly `SUCCEEDED`, `DENIED`, or `FAILED`.
- `reasonCode` is optional, bounded, and restricted to uppercase enum-style codes. It preserves Client system authorization denial/failure evidence without accepting arbitrary plaintext and is never returned by the public Client activity API.
- Actions use bounded uppercase source-owned vocabularies so one service can add an action without forcing every producer to release simultaneously.
- `userId`, `clientId`, and `accountId` are explicit optional identifiers. Source-specific validation requires the identifiers needed by that action.
- Account records the authoritative CRM user ID returned by User Management, not the raw token subject.
- Client's encrypted change payload remains opaque ciphertext with its key ID. User Management stores and digests it but does not decrypt it.
- User Management's sanitized change payload remains internal and is stored as the canonical event's mutually exclusive sanitized-payload variant. External ingestion accepts only no payload or the encrypted-payload variant; it never accepts caller-supplied plaintext change data.
- General read APIs never return encrypted or internal sanitized payloads.
- User Management computes a deterministic digest over all immutable event content.
- A repeated `eventId` with the same digest is an identical retry. A repeated `eventId` with a different digest is a permanent conflict and never overwrites the stored event.
- Producers never dual-write to the old and new storage paths.

### Authentication and authorization

- Audit ingestion requires `user-management/audit-events.write`.
- Safe internal audit reads require `user-management/audit-events.read`.
- User Management maintains an explicit mapping of configured machine `client_id` values to `ACCOUNT_MANAGEMENT` and `CLIENT_MANAGEMENT`.
- The caller's machine identity determines the stored source service and its permitted action vocabulary.
- `legalEntityId` must match the receiving deployment and the caller's authorized deployment context.
- Account receives write permission only.
- Client receives write permission and the narrowly filtered read permission needed by `/api/v1/clients/{clientId}/activity`.
- Human tokens and unrecognized machine clients cannot call internal audit endpoints.

### Ingestion response and producer behavior

| Response | Meaning | Producer action |
|---|---|---|
| `201 Created` | New immutable event accepted | Mark the local outbox event delivered. |
| `200 OK` | Identical event already exists | Mark delivered; this is a successful idempotent replay. |
| `400 Bad Request` | Malformed or source-invalid event | Retain as a permanent failure and alert. |
| `401 Unauthorized` | Missing or invalid machine token | Retain as a permanent configuration failure and alert. |
| `403 Forbidden` | Wrong client, scope, source, or legal entity | Retain as a permanent configuration failure and alert. |
| `409 Conflict` | The event ID exists with different content | Retain as a permanent integrity failure and alert; never overwrite. |
| `429 Too Many Requests` | Owner is throttling | Retry with bounded exponential backoff. |
| `503 Service Unavailable` | Audit storage is unavailable | Retry with bounded exponential backoff. |

Network failures and other `5xx` responses are retryable. Automatic retries use the existing confirmed three-attempt policy; exhausted events remain durably `FAILED` and can be redriven. No audit intent is deleted because delivery failed.

### Combined and service-specific read paths

- User Management's administrator audit endpoints return a safe combined view across User, Client, and Account sources.
- The combined response includes source, identifiers, action, outcome, occurrence time, and correlation ID, but excludes payload content.
- Client's public `/api/v1/clients/{clientId}/activity` contract remains unchanged.
- Client replaces its DynamoDB `AuditAccessPort` implementation with a machine-authenticated User Management adapter.
- User Management exposes a paginated internal query filtered to `CLIENT_MANAGEMENT`, the caller's legal entity, and the requested `clientId`.
- Account receives no shared audit-read permission until an explicit use case is approved.

### Implementation split by microservice

#### User Management — owner

- [x] Introduce the canonical audit envelope, source-service vocabulary, digest calculation, and source-specific validation.
- [x] Add `POST /internal/v1/audit-events` with machine identity and write-scope enforcement.
- [x] Add the narrowly filtered internal Client activity query with read-scope enforcement.
- [x] Convert User-owned events and the DynamoDB adapter/read model to the canonical schema.
- [x] Expand administrator audit responses to the safe combined view.
- [x] Update canonical OpenAPI, security configuration, typed properties, metrics, and operations documentation.
- [ ] Recreate the development audit table with canonical keys and indexes. `infra/shared-audit-stack.yaml` defines it; deployment is AWS-only.

#### Account Management — producer

- [x] Replace the unauthenticated audit `RestClient` with a dedicated OAuth client-credentials registration.
- [x] Map Account outbox events to the canonical envelope using authoritative CRM user, client, and account identifiers.
- [x] Handle accepted, identical, retryable, permanent, and integrity-conflict responses explicitly.
- [x] Add bounded retry, terminal failure, redrive, metrics, and alertable status without losing existing outbox rows. Redrive runs through the `redrive-audit-event` maintenance command; alert wiring is AWS-only.
- [x] Update configuration, Terraform variables/secrets, integration docs, and tests. The Cognito scope grant is tracked with shared infrastructure.

#### Client Management — producer and filtered reader

- [x] Replace direct DynamoDB audit delivery with the authenticated ingestion adapter.
- [x] Preserve existing encrypted change ciphertext and key ID in the canonical envelope.
- [x] Replace the direct DynamoDB activity reader with the filtered User Management read adapter.
- [x] Keep the public Client activity API response unchanged.
- [x] Remove DynamoDB audit SDK configuration and direct task-role permissions after the HTTP adapters are verified.
- [x] Update CloudFormation, configuration, integration docs, and tests. The Cognito scope grant is tracked with shared infrastructure.

#### Combined verification

- [x] Add producer/consumer contract tests using the same canonical examples in all three services.
- [x] Verify Account create/read/delete and Client create/read/update/delete/verify events reach the combined read view once. Emulator evidence: `SharedAuditCrossServiceIT`; AWS evidence pending.
- [x] Verify identical delivery retries are successful and do not duplicate records.
- [x] Verify conflicting reuse of an event ID returns `409` and preserves the original event.
- [x] Verify wrong source actions, malformed identifiers, plaintext payload attempts, and oversized ciphertext are rejected.
- [x] Verify Client activity returns only its legal entity, requested client, safe fields, and no payload.
- [x] Verify DynamoDB failure leaves producer outboxes retryable and eventual recovery delivers exactly once. Local and emulator evidence; the AWS outage check remains pending.
- [x] Verify exhausted events remain retained and can be redriven.

### AWS-only verification flags

The following checks cannot be considered complete from local unit or mocked integration tests. Record the AWS environment, deployment version, commit SHA, execution date, and evidence link for each result.

| AWS verification | Why AWS is required | Status |
|---|---|---|
| Cognito machine registrations for Account and Client | Verifies real client-credentials grants, configured client IDs, issuer, token type, and custom scopes. | **Required — not run** |
| Wrong-client and wrong-scope denial | Confirms Cognito token claims and deployed User Management resource-server rules agree. | **Required — not run** |
| Legal-entity isolation | Requires separately configured legal-entity deployments and real machine tokens to prove cross-entity events and reads are denied. | **Required — not run** |
| DynamoDB canonical table and indexes | Verifies deployed key definitions, combined chronological index, conditional puts, pagination, and consistent event lookup. | **Required — not run** |
| DynamoDB immutability conflict | Confirms `attribute_not_exists` and returned existing-item behavior produce identical-replay versus conflict results in AWS. | **Required — not run** |
| DynamoDB encryption, PITR, retention, and deletion protection | Verifies customer-managed KMS encryption, point-in-time recovery, no TTL, project-lifetime retention, and deletion safeguards in the deployed table. | **Required — not run** |
| ECS task-role least privilege | Confirms User can access the audit table while Account and Client cannot call DynamoDB directly after cutover. | **Required — not run** |
| Secrets Manager and KMS access | Confirms OAuth client secrets and Client payload-encryption keys are readable only by the intended task roles. | **Required — not run** |
| Private service networking | Verifies Account and Client can reach User Management and Cognito token endpoints from deployed subnets while unapproved callers cannot reach internal routes. | **Required — not run** |
| Retry under DynamoDB outage/throttling | Exercises real AWS failure/throttle behavior and confirms producer backoff, retention, recovery, and no duplicate events. | **Required — not run** |
| CloudWatch observability | Verifies success, retry, conflict, terminal-failure, redrive, and backlog metrics, dashboards, alarms, and sanitized logs. | **Required — not run** |
| Deployment cutover | Confirms the development table recreation, removal of Client direct permissions, service ordering, health checks, and rollback procedure. | **Required — not run** |

AWS verification evidence must not include tokens, secrets, encrypted payload plaintext, or full sensitive identifiers.

Completion tasks:

- [x] Confirm User Management as the shared Audit owner.
- [x] Approve the centralized ingestion architecture and clean development-data cutover.
- [x] Approve the canonical envelope, opaque Client ciphertext, response semantics, and filtered read path.
- [x] Implement the User Management owner contract. AWS verification remains in the flags table.
- [ ] Implement the Account producer migration. Code, the redrive command, and the Docker-backed schema IT are implemented and locally tested. The Cognito scope grant and AWS checks remain.
- [ ] Implement the Client producer/read migration. Code, CloudFormation, and docs are implemented and locally tested; the Cognito scope grant and AWS checks remain.
- [x] Pass combined local contract and integration verification.
- [ ] Complete and record all AWS-only checks above.

## 4. Account deletion policy

**Status: Decision required**

Current implementation: guarded, idempotent soft deletion. The row and stable account ID remain for auditability, while active queries and active-account counts exclude records whose `deleted_at` is set.

Conflict: the project brief says the service “deletes” an account and can be interpreted as requiring physical row deletion. The current tombstone behavior is safer for audit attribution but must not be presented as assessor-approved without confirmation.

Required decision:

- Approve soft deletion as satisfying the assessment; or
- Require physical deletion and specify how audit attribution, idempotent retries, historical references, and Transaction references must be preserved.

Completion tasks:

- [ ] Record the owner/assessor decision.
- [ ] If physical deletion is required, approve a replacement design before changing persistence behavior.
- [ ] Update the OpenAPI, requirements matrix, tests, and operational documentation to match the decision.

## 5. Service-to-service authentication

**Status: Partial**

| Direction | Current state | Required production input |
|---|---|---|
| Account → Client | Implemented with OAuth client credentials and `client-management/internal.access`. | Provision and staging-verify the configured Account machine client. |
| Client → Account | Implemented for account summaries with `account-management/internal.access`; Account validates the configured Client machine `client_id`. | Provision matching client IDs and scope in Cognito, then staging-verify. |
| Account → Transaction | Missing machine registration and scope; the unresolved adapter forwards a human token. | Approved Transaction scope/client and provider contract. |
| Account → Audit | Implemented: the `user-management-audit` client-credentials registration requests `user-management/audit-events.write`; User Management maps the caller's machine `client_id` to `ACCOUNT_MANAGEMENT`. | Grant the scope with `scripts/grant-shared-audit-scopes.sh`, then staging-verify. |
| Client → Audit | Implemented: the `user-management-audit` registration requests `audit-events.write` and `audit-events.read`. | Grant both scopes with the same script, then staging-verify. |

No concrete client IDs or secrets should be recorded in this file. They belong in the deployment secret/configuration system after the registrations are approved.

Completion tasks:

- [x] Implement Account → Client client-credentials support.
- [x] Implement Client → Account caller validation.
- [ ] Define and provision Account → Transaction authentication.
- [x] Define Account → Audit authentication direction and scope.
- [ ] Implement and provision Account → Audit authentication. Implemented; provisioning is AWS-only (`scripts/grant-shared-audit-scopes.sh`).
- [ ] Run Cognito-backed negative tests for wrong client, wrong scope, issuer, expiry, and token type.

## 6. Referenced supplementary requirements

**Status: Blocked — external input**

Available in this checkout:

- `docs/1- CS301-Project-v18.0.docx`
- `docs/AUDIT.md`
- Account, Client, and User Management service documentation and source code.

Not available as source documents in this checkout:

- The numbered implementation request referred to as “User request §§3–10” in `requirements-matrix.md`.
- `CRM-base-architecture`.
- `Open Items`.
- `Weeks 1–4`.

Required material: provide these documents, their repository paths, or confirmation that they are non-binding. Until then, requirements attributed only to those sources remain unverified rather than assumed.

Completion tasks:

- [ ] Obtain each referenced source or a written non-binding decision.
- [ ] Cross-reference each source against `requirements-matrix.md`.
- [ ] Record conflicts and update implementation tasks without silently overriding the project brief.

## 7. Java 25 verification environment

**Status: Local verification complete / CI pending**

All three services declare Java 25. Homebrew `openjdk@25` (25.0.4.1) and Docker are now available locally. The historical Java 21 notes below are superseded.

Java 25 local verification on 2026-09-21 (commit `b80f861` plus working-tree changes, Docker-backed):

- User Management: 742 unit tests and 134 Testcontainers ITs (PostgreSQL and LocalStack DynamoDB), including `SharedAuditCrossServiceIT`.
- Account Management: 60 unit tests and 6 PostgreSQL ITs, plus Spotless.
- Client Management: 271 unit tests and 102 PostgreSQL ITs, with the 2 opt-in load tests skipped by design.
- `cfn-lint` 1.56.3 on `infra/*.yaml`, `terraform validate` and `fmt`, `actionlint`, JSON/YAML parsing, and `git diff --check` passed.
- User Management had no CI workflow; `.github/workflows/user-management-ci.yml` now runs its full Docker-backed suite and image build.

Historical supplementary verification (Java 21 with the version property overridden, before a Java 25 runtime was available):

Supplementary local verification completed with the Java version property overridden:

- Account unit/contract tests: 26 passed.
- Focused Client domain/contract tests: 10 passed.
- Account repository integration test: discovered but skipped because Docker was unavailable.
- Terraform validation, formatting, YAML/JSON parsing, and Git whitespace checks passed.

These results provide behavioral confidence but do not replace a Java 25 build.

Required material/action:

- Provide a local Java 25 runtime; or
- Provide the authoritative CI job/link and its result for the relevant commits.

Completion tasks:

- [x] Run the full Account and Client verification suites on Java 25. User Management was also run.
- [x] Run the PostgreSQL/Testcontainers repository integration test with Docker available.
- [ ] Record the CI run identifier, commit SHA, date, and result here.
- [ ] Run Cognito-backed and cross-service staging verification when the external contracts are ready.

## Current blocking order

1. Transaction provider and Account-ID association contract.
2. Owner/assessor decision on soft versus physical Account deletion.
3. Missing supplementary requirement sources or confirmation that they are non-binding.
4. Cognito scope grants and AWS-only verification of the shared Audit consolidation.
5. Authoritative CI runs for these commits (push the branch; all three service workflows run on push).

Client integration direction is no longer a functional blocker; only its real-environment provisioning and staging verification remain.
