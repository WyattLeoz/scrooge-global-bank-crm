# Client Management — Consumer Integration Guide

This document defines the complete integration contract, security rules, protocol conventions, lifecycle states, and error handling for all consumers of the **Client Management microservice**.

Target consumers:
1. **Shared CRM Frontend** (calls `/api/v1/...` for agent workflows)
2. **Approved machine clients** using the retained `/internal/v1/...` compatibility contracts

Account and Transaction behavior is executed inside this application. There is no active remote
Account Management caller.

---

## 1. OpenAPI 3.1 Contracts & Swagger UI

### 1.1 Endpoints and Artifacts

| Resource | Path | Description | Profiles Enabled |
|---|---|---|---|
| **Swagger UI** | `/swagger-ui.html` | Interactive API documentation (redirects to `/swagger-ui/index.html`) | `local`, `test` |
| **Combined OpenAPI 3.1 JSON** | `/v3/api-docs` | Machine-readable OpenAPI 3.1.1 specification in JSON | `local`, `test` |
| **Combined OpenAPI 3.1 YAML** | `/v3/api-docs.yaml` | Machine-readable OpenAPI 3.1.1 specification in YAML | `local`, `test` |
| **Public API Group** | `/v3/api-docs/public` | OpenAPI 3.1.1 specification for `/api/**` (agent-facing) | `local`, `test` |
| **Internal API Group** | `/v3/api-docs/internal` | OpenAPI 3.1.1 specification for `/internal/**` (service-to-service) | `local`, `test` |
| **Version-Controlled Artifact** | `openapi/client-management-v1.json` | Canonical version-controlled OpenAPI 3.1 artifact | Tracked in Git |

### 1.2 Production Exposure Controls

In accordance with project security requirements (NF05, LCC07, CONVENTIONS.md):
- **Disabled by default**: SpringDoc OpenAPI generation and Swagger UI are disabled by default in `application.yml` (`springdoc.api-docs.enabled: false`, `springdoc.swagger-ui.enabled: false`).
- **Explicitly disabled in production**: `application-prod.yml` enforces `springdoc.api-docs.enabled: false` and `springdoc.swagger-ui.enabled: false`. Documentation endpoints are never anonymously exposed on public ingress.
- **Production inspection**: In production environments, OpenAPI contracts are reviewed through the version-controlled artifact or via internal bastion host/management VPC tunnels with authenticated access.
- **Interactive Swagger UI security**: When enabled locally or in test environments, Swagger UI "Try it out" executes against real bearer-token authentication using Cognito access tokens; it never bypasses authorization.

---

## 2. Security and Authorization

### 2.1 Identity Provider and Token Verification

The service functions as an **OAuth 2.0 Resource Server** backed by **Amazon Cognito User Pools**:
- **Token Type**: Must be a Cognito access token (`token_use = "access"`). ID tokens (`token_use = "id"`) are rejected with `401 Unauthorized`.
- **Authorization Header**: `Authorization: Bearer <JWT>`
- **Live Current-State Authorization**: Every `/api/**` request performs an authoritative live check against User Management (`POST /internal/v1/authorization-checks`) using token-derived `sub`, `origin_jti`, and `auth_time`. Machine credentials use cached machine tokens and authorization checks never forward the human bearer token. Only the Root-only `/internal/v1/promotion-transitions/**` handover routes forward the validated Root bearer to User Management's public promotion-read and user-read APIs (the latter to confirm a receiving Agent is current and active).
- **Role Enforcement**: Public endpoints require an authoritative `ACTIVE` `AGENT` status. Mutating operations verify that the target client belongs to the agent's assigned legal entity and that the requesting agent is the assigned owner.

### 2.2 OAuth Scopes

| Scope | Category | Granted Endpoints |
|---|---|---|
| `client-management/clients.read` | Public / Agent | `GET /api/v1/clients`<br>`GET /api/v1/clients/{clientId}`<br>`GET /api/v1/clients/{clientId}/activity` |
| `client-management/clients.write` | Public / Agent | `POST /api/v1/clients`<br>`PUT /api/v1/clients/{clientId}`<br>`DELETE /api/v1/clients/{clientId}`<br>`POST /api/v1/clients/{clientId}/verify` |
| `client-management/internal.access` | Internal / Machine | `POST /internal/v1/client-access-decisions`<br>`POST /internal/v1/client-eligibility-checks`<br>`POST /internal/v1/client-lifecycle-reservations`<br>`POST /internal/v1/client-lifecycle-reservations/{reservationId}/commit`<br>`POST /internal/v1/client-lifecycle-reservations/{reservationId}/release` |

---

## 3. Protocol Conventions & Request Headers

### 3.1 Standard Headers

| Header | Type | Required | Description |
|---|---|---|---|
| `Authorization` | String | **Yes** | `Bearer <Cognito-Access-Token>` |
| `Content-Type` | String | **Yes** (on POST/PUT) | Must be `application/json` |
| `Accept` | String | Recommended | `application/json, application/problem+json` |
| `X-Correlation-ID` | String | Optional | Caller-supplied correlation ID (max 64 characters, alphanumeric/dashes). Propagated to SLF4J MDC, audit records, and RFC 9457 error responses. Generated automatically if omitted. |
| `X-CRM-User-Initiated` | Boolean | **Conditional** | Sent by the shared CRM frontend as `true` exclusively for explicit human agent actions (e.g. form submissions, button clicks). **Must be omitted or false for background polling, data prefetching, or token refresh** to avoid erroneously extending session inactivity timeouts. |
| `Idempotency-Key` | String | Optional | Supported on `POST /internal/v1/client-lifecycle-reservations` (max 128 characters) to guarantee safe retries. |

### 3.2 CORS Deployment Architecture

Cross-Origin Resource Sharing (CORS) is terminated at the **Application Load Balancer (ALB) / API Gateway reverse proxy layer**:
- In production, the shared CRM frontend and backend services share a domain or route through a reverse proxy, eliminating preflight overhead and preventing cross-origin credential leakage.
- The microservice container does not permit arbitrary origins and never relaxes authentication or role authorization for CORS preflight requests.

### 3.3 Correlation & End-to-End Latency Tracking (NF02, LCC07)

- **Measurement Ownership**: The separate shared CRM frontend owns the 5-second end-to-end user input/event-to-render measurement described in LCC07 and NF02.
- **Backend Responsibility**: Client Management provides sub-second endpoint response times (p50 < 10ms, p99 < 1.5s under 100 rps load) and includes `X-Correlation-ID` in logs and problem responses so that frontend and backend spans can be correlated.
- **Browser Rendering & E2E Tests**: Assigned strictly to the shared CRM frontend repository. Client Management verifies backend contracts, Spring MVC controller boundaries, and mock/container integration.

---

## 4. Client Lifecycle and Verification State Machine

```
               [ POST /api/v1/clients ]
                          │
                          ▼
            ┌───────────────────────────┐
            │   INACTIVE / UNVERIFIED   │
            │ (Created, pending KYC/ID) │
            └─────────────┬─────────────┘
                          │
                          │ POST /api/v1/clients/{clientId}/verify
                          ▼
            ┌───────────────────────────┐
            │     ACTIVE / APPROVED     │ ◄─── Eligible for Bank Account Creation
            │  (Fully onboarded client) │      (Acquires 30s timed reservation lease)
            └─────────────┬─────────────┘
                          │
                          │ DELETE /api/v1/clients/{clientId}
                          │ (Permitted ONLY if no active accounts & no in-flight leases)
                          ▼
            ┌───────────────────────────┐
            │     DELETED / APPROVED    │
            │  (Soft-deleted, retained) │
            └───────────────────────────┘
```

### State Definitions

1. **`INACTIVE` + `UNVERIFIED`**:
   - Initial state upon creation via `POST /api/v1/clients`.
   - Visible in agent client lists with `lifecycle=INACTIVE` or `verificationStatus=UNVERIFIED`.
   - **Cannot open bank accounts**: `POST /internal/v1/client-eligibility-checks` returns `eligible: false`, `reason: "CLIENT_UNVERIFIED"`.
2. **`ACTIVE` + `APPROVED`**:
   - Transitioned via `POST /api/v1/clients/{clientId}/verify` when the owning agent verifies client documents during onboarding (CPM04, CPM10, CPM13).
   - Only active, approved clients may open bank accounts. Subsequent profile edits via `PUT /api/v1/clients/{clientId}` do NOT invalidate onboarding approval (validate, audit, and notify instead).
3. **`DELETED` + `APPROVED`**:
   - Soft-deleted via `DELETE /api/v1/clients/{clientId}`.
   - **Guarded deletion**: Deletion is blocked (`409 Conflict`) if the client has locally stored active bank accounts or in-flight account-creation reservations.
   - Excluded from standard client searches and listings. Retained for 30+ day compliance/audit history.

---

## 5. Account Coordination Compatibility Protocol

The combined application coordinates account creation and client deletion in-process. The internal
HTTP shapes below remain as compatibility contracts and test evidence; no standalone Account
Management deployment calls them in the target architecture.

### Step 1: Pre-check Eligibility
```http
POST /internal/v1/client-eligibility-checks HTTP/1.1
Host: client-management:8080
Authorization: Bearer <machine-token>
Content-Type: application/json

{
  "clientId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "requestingActorId": "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
  "legalEntityId": "SG-TEST-ENTITY"
}
```
*Zero PII is returned.* Response indicates `eligible: true/false`, current `lifecycle`, `verificationStatus`, and optional `reason`.

### Step 2: Acquire Exclusive Timed Reservation Lease
```http
POST /internal/v1/client-lifecycle-reservations HTTP/1.1
Host: client-management:8080
Authorization: Bearer <machine-token>
Idempotency-Key: 01J7EXAMPLE8V7A2X4K9Q
Content-Type: application/json

{
  "clientId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "requestingActorId": "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
  "legalEntityId": "SG-TEST-ENTITY",
  "leaseDurationSeconds": 30
}
```
*Guarantees*: While an `ACQUIRED` reservation exists, `DELETE /api/v1/clients/{clientId}` is blocked with `409 Conflict`. Leases automatically expire after `leaseDurationSeconds` (default: 30s, max: 60s) if neither committed nor released. Acquisition and deletion both lock the client row, so they never interleave. A reservation requested while a deletion is in progress waits for it (bounded by the deletion's Account summary call, at most 250 ms) and then fails with `409` because the client is deleted. A deletion requested while an acquisition is in progress waits and then sees the reservation.

### Step 3a: Commit Reservation (Success)
```http
POST /internal/v1/client-lifecycle-reservations/{reservationId}/commit HTTP/1.1
Host: client-management:8080
Authorization: Bearer <machine-token>
```
Called after the combined application has persisted the new bank account. Transitions `ACQUIRED` or `EXPIRED` to `COMMITTED`; repeated commits are idempotent. Lease expiry only ends the temporary deletion lock and does not invalidate a later trusted confirmation. A reservation explicitly released after failed Account persistence cannot be committed.

### Step 3b: Release Reservation (Failure / Abort)
```http
POST /internal/v1/client-lifecycle-reservations/{reservationId}/release HTTP/1.1
Host: client-management:8080
Authorization: Bearer <machine-token>
Content-Type: application/json

{
  "reason": "ACCOUNT_CREATION_FAILED"
}
```
Releases the lease immediately so subsequent operations are unblocked without waiting for timeout expiration.

### Account read and deletion access decisions

The compatibility endpoint returns a fresh client-scoped decision. Active Account operations use
the same policy locally before listing, retrieving, or deleting an account:

```http
POST /internal/v1/client-access-decisions HTTP/1.1
Host: client-management:8080
Authorization: Bearer <machine-token>
Content-Type: application/json

{
  "clientId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "requestingActorId": "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
  "legalEntityId": "SG-TEST-ENTITY",
  "action": "READ_ACCOUNTS"
}
```

The only supported actions are `READ_ACCOUNTS` and `DELETE_ACCOUNT`. The response contains identifiers, the action, the decision, an optional denial reason, and `checkedAt`; it returns no client PII. Missing clients, ownership mismatch, entity mismatch, and deleted clients all use the same `CLIENT_UNAVAILABLE` denial reason.

---

## 6. Shared Audit Integration

User Management owns the shared audit store. Client Management has no DynamoDB access and talks to the owner only through `UserManagementAuditAdapter`. It uses the `user-management-audit` client-credentials registration, with the same machine client as authorization checks, requesting `user-management/audit-events.write` and `user-management/audit-events.read`.

### Delivery

`AuditOutboxDispatcher` posts each outbox event to `POST /internal/v1/audit-events` as the canonical version-1 envelope (`src/test/resources/contracts/audit/client-updated.json`, byte-identical to User Management's fixture):

- Business events map `CREATE`, `READ`, `UPDATE`, `DELETE`, and `VERIFY` to `CLIENT_CREATED`, `CLIENT_READ`, `CLIENT_UPDATED`, `CLIENT_DELETED`, and `CLIENT_VERIFIED`. The outcome `SUCCESS` is sent as `SUCCEEDED`. The encrypted change data is forwarded as `encryptedPayload` (key ID plus base64 of the exact ciphertext bytes) and is never decrypted.
- Denied or failed authorization checks are sent as `CLIENT_AUTHORIZATION_CHECKED`, with `DENIED`/`FAILED` and the bounded reason as `reasonCode`. They carry no client ID and no payload.
- The deduplication key is the `idempotencyKey`. User Management derives the source service from the machine identity.

| Owner response | Outbox result |
|---|---|
| `201`, `200` (identical replay) | `DELIVERED` |
| `409` | `FAILED` immediately, category `INTEGRITY_CONFLICT` |
| other `4xx` (`400`, `401`, `403`) | `FAILED` immediately, category `PERMANENT_REJECTION` |
| `429`, `5xx`, transport or token failure | retry with exponential backoff; `FAILED` with `RETRY_EXHAUSTED` after 3 attempts |

### Activity read

`GET /api/v1/clients/{clientId}/activity` is unchanged. It still performs the agent-ownership check and then reads `GET /internal/v1/clients/{clientId}/audit-events?page=&size=`. Every returned item must be a `CLIENT_MANAGEMENT` business event for the requested client in the caller's legal entity, with a known action and outcome. The canonical vocabulary is mapped back to the public one. Any other item, or an owner or transport failure, fails closed as `503 dependency-unavailable`.

## 7. Error Handling Contract (RFC 9457)

All non-2xx responses return `Content-Type: application/problem+json` conforming to RFC 9457 with stable service extensions:

```json
{
  "type": "https://api.scrooge.example/problems/validation-error",
  "title": "Bad Request",
  "status": 400,
  "detail": "Request validation failed",
  "instance": "/api/v1/clients",
  "code": "validation-error",
  "correlationId": "req-01J7EXAMPLE",
  "errors": [
    {
      "field": "email",
      "message": "email must be a well-formed email address"
    }
  ]
}
```

### Standard Error Code Reference

| Status | Code | Meaning | Consumer Action |
|---|---|---|---|
| `400` | `validation-error` | Request payload failed field constraints | Display field-level errors to user using the `errors` array |
| `400` | `malformed-request` | JSON syntax invalid, parameter out of range, or type mismatch | Correct request format or parameter value |
| `401` | `unauthorized` | Missing, expired, or rejected bearer token | Redirect user to login or refresh Cognito access token |
| `403` | `operation-forbidden` | Role not AGENT, account not active, or cross-entity access | Display access denied message; user cannot perform this action |
| `404` | `client-not-found` | Client does not exist, belongs to another agent/entity, or is deleted | Notify user that profile was not found |
| `404` | `resource-not-found` | Route or reservation ID not found | Check identifier or URL path |
| `409` | `resource-conflict` | Contact uniqueness violation (email/phone) or deletion blocked by accounts | Prompt user to change contact info or close accounts before deletion |
| `409` | `stale-version` | Optimistic locking collision (`recordVersion` mismatch) | Prompt user to reload client profile and re-apply changes |
| `503` | `dependency-unavailable` | User Management authorization/audit dependency or local audit persistence unavailable | Display temporary service unavailable banner; retry with backoff |

---

## 8. Endpoint Catalog & Operation IDs

All operations define a stable `operationId` that can be used for client SDK generation.

| Method | Path | `operationId` | Scope | Summary |
|---|---|---|---|---|
| `POST` | `/api/v1/clients` | `createClient` | `clients.write` | Create client profile |
| `GET` | `/api/v1/clients` | `listClients` | `clients.read` | List & search client profiles |
| `GET` | `/api/v1/clients/{clientId}` | `getClient` | `clients.read` | Retrieve client profile |
| `PUT` | `/api/v1/clients/{clientId}` | `updateClient` | `clients.write` | Update client profile (optimistic locking) |
| `DELETE` | `/api/v1/clients/{clientId}` | `deleteClient` | `clients.write` | Soft-delete client profile (guarded) |
| `POST` | `/api/v1/clients/{clientId}/verify` | `verifyClient` | `clients.write` | Onboarding manual verification approval |
| `GET` | `/api/v1/clients/{clientId}/activity` | `getClientActivity` | `clients.read` | Safe client activity log |
| `POST` | `/internal/v1/client-eligibility-checks` | `checkClientEligibility` | `internal.access` | Check account-opening eligibility |
| `POST` | `/internal/v1/client-access-decisions` | `decideClientAccess` | `internal.access` | Decide Account read/delete access without PII |
| `POST` | `/internal/v1/client-lifecycle-reservations` | `acquireLifecycleReservation` | `internal.access` | Acquire exclusive reservation lease |
| `POST` | `/internal/v1/client-lifecycle-reservations/{reservationId}/commit` | `commitLifecycleReservation` | `internal.access` | Commit reservation after account creation |
| `POST` | `/internal/v1/client-lifecycle-reservations/{reservationId}/release` | `releaseLifecycleReservation` | `internal.access` | Release reservation on abort/failure |
| `POST` | `/internal/v1/promotion-transitions/{transitionId}` | `blockPromotionAssignments` | Root bearer | Establish the per-Agent promotion block and report remaining assignments |
| `GET` | `/internal/v1/promotion-transitions/{transitionId}` | `getPromotionTransition` | Root bearer | Report the persisted block and remaining assignment count |
| `POST` | `/internal/v1/promotion-transitions/{transitionId}/client-transfers` | `transferPromotionClients` | Root bearer | Move every non-deleted client to a receiving active Agent |
| `DELETE` | `/internal/v1/promotion-transitions/{transitionId}` | `cancelPromotionTransition` | Root bearer | Release the block for a persisted cancellation |


Promotion ownership transfer requires a persisted UM `TRANSFERRING` intent bound to the source,
receiving Agent and `operationId`. UM supplies that stable operation UUID in the internal request
and forwards the initiating correlation ID as `X-Correlation-ID`. CM commits a successful or refused
receipt under the assignment guard locks; retries return the saved result and never move clients
again for a refused attempt. A timeout may follow a committed move: UM retains its reservation and
recovers the receipt through promotion refresh before permitting completion or cancellation.
