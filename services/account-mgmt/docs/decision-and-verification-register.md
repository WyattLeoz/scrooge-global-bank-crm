# Account Management decision and verification register

Status date: 2026-09-21

This register tracks the decisions, external contracts, and verification material needed to make Account Management production-ready. A status is based only on artifacts and code present in this checkout; an assumed endpoint or locally implemented consumer is not treated as an approved provider contract.

## Status legend

- **Complete**: the decision is approved, implemented, documented, and locally verified to the extent the environment permits.
- **Partial**: useful implementation exists, but required external agreement, provider behavior, or deployment verification is missing.
- **Decision required**: the codebase contains an explicit implementation choice that still needs owner or assessor approval.
- **Blocked — external input**: Account Management cannot safely finish the item from this repository alone.
- **Pending verification**: implementation exists, but the authoritative environment has not run it.

## Progress summary

| Item | Topic | Status | Current result |
|---|---|---|---|
| 1 | Client integration direction | **Complete** | Account uses Client's implemented eligibility, reservation, and access-decision contracts with machine OAuth. |
| 2 | Transaction Management source | **Blocked — external input** | No provider repository or approved Account-ID reference contract is available. |
| 3 | Shared Audit owner | **Partial / owner approval required** | Account has a transactional outbox and assumed HTTP delivery shape; no approved shared ingestion/auth contract exists. |
| 4 | Account deletion policy | **Decision required** | Current behavior is an idempotent soft-deletion tombstone; the brief can be read as requiring physical deletion. |
| 5 | Service-to-service authentication | **Partial** | Account → Client is implemented; Account → Transaction and Account → Audit machine identities/scopes are missing. |
| 6 | Supplementary requirements | **Blocked — external input** | The main project brief is present, but the referenced implementation request and named supplementary documents are absent. |
| 7 | Java 25 verification environment | **Pending verification** | Local behavioral tests pass with a Java-version override, but Java 25 and authoritative CI results are unavailable locally. |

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

## 3. Shared Audit owner

**Status: Partial / owner approval required**

Implemented locally in Account Management:

- Account mutations and successful reads append sanitized audit events to a transactional outbox.
- Delivery is retried by `AuditOutboxDispatcher`.
- `HttpAuditAdapter` currently assumes `POST /internal/v1/audit-events`.
- It sends the event ID as `Idempotency-Key` and a payload containing event, operation, correlation, actor, client, account, action, outcome, and occurrence-time fields.

What the checkout does not prove:

- User Management exposes audit read endpoints and its own immutable audit-store implementation, but it does not expose the assumed cross-service ingestion endpoint.
- Account's audit HTTP client has no machine OAuth registration or scope.
- The assumed Account payload has not been accepted by a shared Audit owner.
- Cross-service deduplication, conflict behavior, retention, immutability, encryption, and service-principal restrictions have not been verified.

Required decision/material:

- Confirm whether User Management owns shared audit ingestion or identify the actual Audit service owner.
- Approve the ingestion endpoint and payload schema.
- Approve the machine OAuth client and scope.
- Define identical-retry and conflicting-reuse behavior for the idempotency key.
- Define retention, immutability/object-lock, encryption, and update/delete restrictions.
- Decide whether denied Account requests must be audit events and, if so, approve their event shape and volume policy.

Completion tasks:

- [ ] Obtain owner approval for the provider contract.
- [ ] Add Account → Audit client-credentials authentication.
- [ ] Align the adapter payload and error handling with the approved contract.
- [ ] Add provider/consumer contract tests and end-to-end delivery verification.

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
| Account → Audit | Missing machine registration and scope; the current audit client is unauthenticated. | Approved Audit scope/client and ingestion contract. |

No concrete client IDs or secrets should be recorded in this file. They belong in the deployment secret/configuration system after the registrations are approved.

Completion tasks:

- [x] Implement Account → Client client-credentials support.
- [x] Implement Client → Account caller validation.
- [ ] Define and provision Account → Transaction authentication.
- [ ] Define and provision Account → Audit authentication.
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

**Status: Pending verification**

Both Account Management and Client Management declare Java 25. The current machine exposes Java 21, so the normal Maven lifecycle correctly stops at the Java-version enforcer rule.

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

- [ ] Run the full Account and Client verification suites on Java 25.
- [ ] Run the PostgreSQL/Testcontainers repository integration test with Docker available.
- [ ] Record the CI run identifier, commit SHA, date, and result here.
- [ ] Run Cognito-backed and cross-service staging verification when the external contracts are ready.

## Current blocking order

1. Transaction provider and Account-ID association contract.
2. Shared Audit owner, ingestion contract, and machine authentication.
3. Owner/assessor decision on soft versus physical Account deletion.
4. Missing supplementary requirement sources or confirmation that they are non-binding.
5. Java 25 and Docker-backed authoritative verification.

Client integration direction is no longer a functional blocker; only its real-environment provisioning and staging verification remain.
