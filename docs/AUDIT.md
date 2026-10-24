# User Management audit and project handover

## Purpose and source of truth

This is the maintained handover for the User Management service. It records what the
service implements, its observable contract, material operational requirements and
known gaps. It replaces the former working plans, source copies, conventions and
traceability files.

The executable API source of truth is
[`services/user-management/openapi/user-management-v1.yaml`](../services/user-management/openapi/user-management-v1.yaml).
Route and schema contract tests prevent the controllers from drifting from it.

The service is a Java 25 / Spring Boot 4.1 Maven application in
`services/user-management`. It owns CRM user identity *state* (stable ID, role,
status, names, login-email reservation and CRM-session validity), not credentials.
Amazon Cognito owns credentials, password challenges, TOTP challenges and JWT
issuance. Aurora PostgreSQL stores service state; DynamoDB is the final immutable
audit store, shared with Account Management and Client Management, which deliver to it only
through the internal audit API (see [`shared-audit-operations.md`](shared-audit-operations.md)). External effects are issued through durable transactional outboxes.

## Boundaries other teams must respect

- There is one global CRM entity. Do not introduce tenant/entity fields or
  entity-scoped permissions.
- Roles are exactly `ROOT_ADMIN`, `ADMIN` and `AGENT`; every user has one role.
  Root is created only by the private bootstrap command and cannot be supplied to
  any public create request.
- User Management does **not** store, return or authorize access to client
  profiles, ownership assignments, bank accounts, balances or transactions.
  Client Service owns client identity verification and agent-assignment/reassignment;
  Account and Transaction services own their respective data.
- Other protected CRM services must obtain a fresh decision from the internal
  authorization endpoint for every request. They must fail closed on timeout,
  unavailable service or any non-successful authorization check; they must not cache
  a positive decision.
- The frontend must send `X-CRM-User-Initiated: true` only for an action initiated
  by a human. It must omit it for polling, prefetch and token refresh. The header
  alone is insufficient: the server must also classify the endpoint as eligible.

## Security and authorization model

### Authentication

Public API routes accept only Cognito human access tokens. JWT validation checks the
configured issuer, `token_use=access`, audience/client identity and the claims needed
to derive the caller. The public service does not issue tokens and never accepts a
browser-provided CRM session ID.

Internal routes accept a distinct Cognito client-credentials token. Each calling
service has its own machine client and must present the scope
`user-management/authorization.check`. A human token, a machine token with the
wrong client, or a token without that scope is rejected.

### Current-state authorization

Tokens are not the authority for current CRM permissions. For every protected
request, User Management evaluates the committed user role/status and the CRM session
bound to Cognito `sub`, `origin_jti` and original `auth_time`.

- The first valid request for an `origin_jti` creates exactly one CRM session and
  one `LOGIN_SUCCEEDED` audit event, even under concurrent first requests.
- A session expires at the earlier of 30 minutes after qualifying activity and
  eight hours after original authentication. Boundaries are inclusive: at exactly
  30 minutes or eight hours the session is expired.
- Only an activity-eligible endpoint with the explicit user-initiated signal moves
  `last_activity_at`. Polling, prefetch, health probes and refresh are not activity.
- The update is a conditional database update: it cannot move time backwards,
  revive an expired/terminated session, or overwrite a concurrent logout.
- A disabled user, deleted user, unknown subject, pending credential transition,
  mismatched token family, terminated session or expired session is denied.

The accepted operational target is 100 concurrent users / 100 requests per second;
authorization-check instrumentation records result, denial reason and latency.
Consuming services use a bounded 250 ms call timeout.

### Permission rules

| Operation | ROOT_ADMIN | ADMIN | AGENT |
| --- | --- | --- | --- |
| Read directory / audit | Yes | Yes | Own profile only; no audit |
| Invite Agent | Yes | Yes | No |
| Invite Admin | Yes | No | No |
| Edit names | Managed users and self | Managed users and self | Self only |
| Disable / enable / delete | Authorized non-root users, never self where prohibited | Agents only as policy permits | No |
| Start Agent-to-Admin promotion | Yes | No | No |
| Password / MFA helpdesk recovery | Authorized target only; root emergency recovery is private/deferred | Authorized Agent target | Self flows only |

Root is never normally deleted, disabled, demoted, replaced or created through HTTP.
All normal deletion is a terminal soft delete: the stable ID and email reservation
remain, direct normal reads hide the deleted record, and Cognito is disabled rather
than deleted. Re-enabling a user never revives old sessions.

## Implemented business workflows

### User lifecycle and onboarding

1. An authorized administrator creates an Agent; only root may create a non-root
   Admin. Input accepts names, email and role only. Email is case-insensitively
   reserved, including after disable/delete, so it cannot be reused.
2. The local `crm_user` row is created as `PENDING`; an idempotent `CREATE_USER`
   command is stored in the identity-command outbox with the audit record.
3. A dispatcher invokes Cognito. Cognito sends the temporary credential directly;
   no password is stored or logged by the service.
4. After Cognito confirms both password setup and TOTP enrollment, the token-bound
   onboarding completion route makes the user `ACTIVE`. Partial provider state leaves
   the account pending. Repeated completion is safe.
5. Invitation resend is valid only for a pending user and is idempotent. A Cognito
   temporary credential expires after its configured one-day lifecycle.

Disable terminates every live CRM session in the same local transaction and queues
provider global-sign-out/disable commands. Enable preserves the same identity but
requires a fresh password-and-TOTP sign-in. Delete is a soft delete, queues provider
disable rather than Cognito deletion, and retains history and email reservation.

### Profile and login-email changes

Generic profile PATCH accepts first and last name only. It cannot alter role, status
or email through an over-posted field. Login email changes are administrator-started,
idempotent, and require proof of possession of the target address via a single-use
8-digit code. Codes are stored one-way. The workflow reserves former and new emails,
requires fresh root authentication where required, applies Cognito email activation
through an outbox, ends all sessions on success, and notifies the former address.

### Password and MFA workflows

- Self password change requires a newer Cognito password-and-TOTP authentication;
  success ends every CRM session.
- Anonymous reset initiation is deliberately non-enumerating: it always returns
  `202`, regardless of whether the email exists. Completion gives the reset code and
  new password only to Cognito; it does not expose provider state.
- An authorized administrator may initiate a reset for permitted non-root targets.
- An uncertain provider call creates a credential-transition marker that blocks new
  sessions. Only a fresh, newer same-user Cognito authentication can settle an
  uncertain password-change transition. A stale uncertain reset remains blocked and
  can only be requeued through the private reconciliation workflow.
- Lost-TOTP recovery requires an explicit administrator attestation of identity verification.
  The backend generates a stable recovery reference and records it with the attestation, actor,
  target and timestamp, never MFA material. It removes Cognito software-token state through the provider,
  terminates CRM sessions and requires a newer verified authentication to complete.
  Root emergency recovery is intentionally a separate private workflow and remains
  deferred.

### Promotion

Only root may start an Agent-to-Admin transition. User Management asks Client Service
to block new assignments and waits until Client Service confirms zero assignments.
Only then can the role change complete. The transition can be cancelled before
completion; it never selects a replacement Agent automatically.

### Audit and external reliability

Every material local workflow appends a sanitized audit event in the same transaction
as the domain change. The event contains stable IDs, action, outcome, server time and
correlation ID; it never contains passwords, reset codes, TOTP material, JWTs or
client/business data. A durable audit outbox dispatches to DynamoDB with claim-based
concurrency, three automatic attempts, 30-second backoff and no duplicate final
records. Account and Client events arrive through `POST /internal/v1/audit-events` and are
stored in the same canonical, digest-checked, create-only schema. An identical replay returns
`200`; different content under an existing event ID returns `409` and never overwrites. The
source service is derived from the machine identity, never from the body, and
`crm.audit.ingestion{source,outcome}` counts every attempt. The DynamoDB audit-list GSI is newest-first; page-number traversal uses
`LastEvaluatedKey` and is capped at 100 pages to prevent deep scans. Reads return
sanitized projections only.

Identity-provider commands and notification delivery use separate durable outboxes.
They commit before external calls, retry transient failures and use idempotency keys
to converge after a crash or replay. Dispatchers are disabled by default and must be
enabled only in dedicated worker tasks; backlog/overdue metrics must be alerted on.

Final audit records, email reservations and minimal deleted-user references are
project-lifetime data: do not add DynamoDB TTL or deletion jobs. Operational logs are
separate and have a 30-day ECS/CloudWatch lifecycle configured by deployment.

## HTTP API

Base URL in the contract is `https://api.scrooge.example`; deployments provide the
actual host. All bodies are JSON. Unknown request properties are rejected. Unless a
route is anonymous or internal, send a human Cognito bearer token. `Idempotency-Key`
is required on command routes shown below (1–128 characters); replay returns the
original accepted result without repeating local/provider effects.

`UserResponse` is `{id, firstName, lastName, email, role, status, createdAt,
onboardingCompletedAt}` where the stable `id` is a UUID, role is one of the three
roles and status is `PENDING`, `ACTIVE`, `DISABLED` or `DELETED` (deleted users are
not returned by ordinary reads). `UserCommandResponse` is
`{commandId: UUID, status: ACCEPTED|COMPLETED}`.

| Method and path | Caller / input | Success output and behavior |
| --- | --- | --- |
| `GET /api/v1/users?page=0&size=20` | Admin/root | `200 UserPage {items,page,size,totalItems}`. Excludes deleted users; includes disabled users; ordered last name, first name, ID. |
| `POST /api/v1/users` | Admin/root, idempotency key; `{firstName,lastName,email,role}` | `202 UserCommandResponse`. Invites Agent; root may invite Admin. |
| `GET /api/v1/users/{userId}` | Admin/root, or Agent for self | `200 UserResponse`; deleted/unknown target is `404`. |
| `PATCH /api/v1/users/{userId}` | Authorized actor, idempotency key; `{firstName,lastName}` | `200 UserResponse`; names only. |
| `DELETE /api/v1/users/{userId}` | Authorized administrator/root, idempotency key | `202 UserCommandResponse`; terminal soft delete; root refused. |
| `POST /api/v1/users/{userId}/invitation-resends` | Authorized actor, idempotency key | `202 UserCommandResponse`; only pending accounts. |
| `POST /api/v1/users/{userId}/password-resets` | Authorized administrator/root, idempotency key | `202 UserCommandResponse`; queues Cognito reset for permitted target. |
| `POST /api/v1/users/{userId}/disable` | Authorized administrator/root, idempotency key | `202 UserCommandResponse`; ends all target sessions; root/self protections apply. |
| `POST /api/v1/users/{userId}/enable` | Authorized administrator/root, idempotency key | `202 UserCommandResponse`; fresh login required afterwards. |
| `POST /api/v1/users/{userId}/promotion-transitions` | Root, idempotency key | `202 {transitionId,status:PENDING|BLOCKED|READY|COMPLETED|CANCELLED}`. |
| `POST /api/v1/users/{userId}/promotion-transitions/{transitionId}/complete` | Root | `200` same transition shape; only after Client Service zero-assignment confirmation. |
| `DELETE /api/v1/users/{userId}/promotion-transitions/{transitionId}` | Root | `200` cancelled transition shape if not completed. |
| `POST /api/v1/users/{userId}/email-change-requests` | Authorized administrator/root, idempotency key; `{email}` | `202 {requestId,status,expiresAt}`. |
| `POST /api/v1/users/{userId}/email-change-requests/{requestId}/verifications` | Token-bound target; `{code}` | `202 {requestId,status,expiresAt}`; code is exactly eight digits. |
| `POST /api/v1/users/{userId}/mfa-recoveries` | Authorized administrator/root, idempotency key; `{identityVerified: true}` | `202 MfaRecoveryResponse` with a server-generated `recoveryReference`; starts lost-TOTP recovery. |
| `GET /api/v1/me` | Authenticated user | `200 UserResponse` for own account. |
| `PATCH /api/v1/me` | Authenticated user, idempotency key; `{firstName,lastName}` | `200 UserResponse`. |
| `POST /api/v1/me/onboarding-completions` | Token-bound pending user, idempotency key | `200 UserResponse` now active only after Cognito password+TOTP verification. |
| `POST /api/v1/me/logout` | Authenticated user, idempotency key | `204`; ends current `origin_jti` family only. |
| `POST /api/v1/me/password-changes` | Authenticated user; `{newPassword}` | `204`; requires fresh provider authentication and ends all sessions. |
| `POST /api/v1/me/credential-transition-completions` | Token-bound user | `204` when a pending password-change transition can be settled. |
| `POST /api/v1/me/mfa-recovery-completions` | Token-bound user | `204`; recovery completes and a clean login is required. |
| `POST /api/v1/password-reset-requests` | Anonymous; `{email}` | Always `202`; does not reveal whether the account exists. |
| `POST /api/v1/password-reset-completions` | Anonymous; `{email,code,newPassword}` | `204` on accepted provider-owned reset completion. |
| `GET /api/v1/audit-events?page=0&size=20` | Admin/root | `200 AuditEventPage`; sanitized newest-first audit entries. |
| `GET /api/v1/audit-events/{eventId}` | Admin/root | `200 AuditEventResponse` or `404`; only IDs/action/outcome/time/correlation fields are returned. |
| `POST /internal/v1/audit-events` | Account/Client machine bearer with `user-management/audit-events.write` | `201` new, `200` identical replay, `400` invalid, `403` wrong caller/legal entity, `409` conflicting content, `503` store unavailable. |
| `GET /internal/v1/clients/{clientId}/audit-events` | Client machine bearer with `user-management/audit-events.read` | `200 AuditEventPage`; Client-source events for that client in this legal entity only, with no payload. |
| `POST /internal/v1/authorization-checks` | Machine bearer with required scope; `{subject,originJti,authTime,activityEligible,userInitiated}` | `200 AuthorizationCheckResponse`; an authoritative denial is also `200`, with `granted:false` and a stable reason. |

Authorization response fields are `granted`, nullable `userId`, `role`,
`accountStatus`, nullable `denialReason`, and `checkedAt`. Denial reasons are
`SESSION_UNKNOWN`, `SESSION_TERMINATED`, `SESSION_EXPIRED_INACTIVITY`,
`SESSION_EXPIRED_ABSOLUTE`, `SESSION_IDENTITY_MISMATCH`, `ACCOUNT_UNKNOWN`,
`ACCOUNT_NOT_ACTIVE` and `CREDENTIAL_TRANSITION_ACTIVE`.

### JSON response examples

The following are the actual output shapes for the table above. UUIDs and timestamps
are illustrative. `204 No Content` endpoints deliberately return no JSON body.

**A single-user response** — returned by `GET /api/v1/me`, `GET /api/v1/users/{userId}`
and successful name updates; onboarding completion returns this same shape after the
status becomes `ACTIVE`.

```json
{
  "id": "e648bd22-30c8-4ca7-9071-61867509e160",
  "firstName": "Ada",
  "lastName": "Lovelace",
  "email": "ada.lovelace@example.com",
  "role": "AGENT",
  "status": "ACTIVE",
  "createdAt": "2026-09-18T09:00:00Z",
  "onboardingCompletedAt": "2026-09-18T09:05:00Z"
}
```

**A directory page** — returned by `GET /api/v1/users`.

```json
{
  "items": [
    {
      "id": "e648bd22-30c8-4ca7-9071-61867509e160",
      "firstName": "Ada",
      "lastName": "Lovelace",
      "email": "ada.lovelace@example.com",
      "role": "AGENT",
      "status": "ACTIVE",
      "createdAt": "2026-09-18T09:00:00Z",
      "onboardingCompletedAt": "2026-09-18T09:05:00Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalItems": 1
}
```

**An accepted asynchronous command** — returned with `202` by create, resend,
admin-reset, disable, enable, delete and MFA-recovery initiation. The stable
`commandId` is also returned when the same `Idempotency-Key` is replayed.

```json
{
  "commandId": "87e37fd1-9f7e-46a0-bc91-b786ffcebb1f",
  "status": "ACCEPTED"
}
```

**An email-change request** — returned with `202` both when it is created and when
the target user submits its verification code. `status` progresses through `PENDING`,
`APPLYING`, `COMPLETED`, `FAILED` or `EXPIRED`.

```json
{
  "requestId": "ac7f52cf-c2ef-472b-a054-5d412b74b5e5",
  "status": "PENDING",
  "expiresAt": "2026-09-18T09:20:00Z"
}
```

**An Agent-to-Admin promotion transition** — returned by start, complete and cancel.

```json
{
  "transitionId": "5d1513e3-92cb-4daa-8f15-e6b8ad93ca5a",
  "status": "READY"
}
```

The transition status is one of `PENDING`, `BLOCKED`, `READY`, `COMPLETED` or
`CANCELLED`. `READY` means Client Service has confirmed there are no remaining
assignments; it is not itself a role change.

**A sanitized audit event** — returned by `GET /api/v1/audit-events/{eventId}`.
No password, verification code, JWT, TOTP material, client data or free-form audit
payload is returned.

```json
{
  "eventId": "3a20fe3d-6f8f-4de7-96e2-d8f34d760ddc",
  "actorUserId": "2a6c1626-46c2-4792-b33b-04a46b3d2f1e",
  "targetUserId": "e648bd22-30c8-4ca7-9071-61867509e160",
  "action": "USER_DISABLED",
  "outcome": "SUCCEEDED",
  "occurredAt": "2026-09-18T10:00:00Z",
  "correlationId": "91632a2a-f793-4978-964a-84b4fb2daac5"
}
```

**A sanitized audit page** — returned by `GET /api/v1/audit-events`. `items` uses
the exact event shape above and is ordered newest first.

```json
{
  "items": [
    {
      "eventId": "3a20fe3d-6f8f-4de7-96e2-d8f34d760ddc",
      "actorUserId": "2a6c1626-46c2-4792-b33b-04a46b3d2f1e",
      "targetUserId": "e648bd22-30c8-4ca7-9071-61867509e160",
      "action": "USER_DISABLED",
      "outcome": "SUCCEEDED",
      "occurredAt": "2026-09-18T10:00:00Z",
      "correlationId": "91632a2a-f793-4978-964a-84b4fb2daac5"
    }
  ],
  "page": 0,
  "size": 20,
  "totalItems": 1
}
```

**An internal authorization allow decision** — returned with `200` by
`POST /internal/v1/authorization-checks`.

```json
{
  "granted": true,
  "userId": "e648bd22-30c8-4ca7-9071-61867509e160",
  "role": "AGENT",
  "accountStatus": "ACTIVE",
  "denialReason": null,
  "checkedAt": "2026-09-18T10:00:00Z"
}
```

**An internal authorization deny decision** — also `200`, because the caller
successfully received an authoritative decision. The consuming service maps this to
its end-user denial response; it must not treat this as an authorization-service
outage.

```json
{
  "granted": false,
  "userId": null,
  "role": null,
  "accountStatus": null,
  "denialReason": "SESSION_EXPIRED_INACTIVITY",
  "checkedAt": "2026-09-18T10:00:00Z"
}
```

**An RFC 9457 error response** — the common JSON format for `400`, `401`, `403`,
`404`, `409` and fail-closed `503` responses. `detail`, `instance` and `code` vary
by error and may be omitted where disclosure would be unsafe.

```json
{
  "type": "https://api.scrooge.example/problems/user-status-conflict",
  "title": "User status conflict",
  "status": 409,
  "detail": "Only an active user can be disabled.",
  "instance": "/api/v1/users/e648bd22-30c8-4ca7-9071-61867509e160/disable",
  "code": "USER_STATUS_CONFLICT"
}
```

Malformed bodies/parameters and missing/blank idempotency keys yield `400` RFC 9457
problem responses. Missing/invalid/expired tokens yield `401`; an authenticated but
unauthorized caller or missing machine scope yields `403`; unavailable provider reads
that make a decision unsafe yield `503` with no state change; invalid state or a
conflicting idempotency key yields `409` with a stable problem code. The exact schema
is `{type,title,status,detail?,instance?,code?}`.

## Persistence, deployment and operations

### Service-owned PostgreSQL tables

PostgreSQL is exclusively owned by User Management. No other service may read or
write these tables directly. Schema migrations are in
`services/user-management/src/main/resources/db/migration`; Flyway applies them in
order and Hibernate runs in validation-only mode. All timestamps are UTC
`TIMESTAMPTZ`; IDs are UUIDs. Credentials, passwords, reset codes, JWTs and TOTP
secrets are intentionally absent.

| Physical table name | Purpose | Primary key and key relationships | Important invariants |
| --- | --- | --- | --- |
| `crm_user` | Authoritative CRM user: name, display email and normalized email, `role`, `status`, lifecycle times, `onboarding_completed_at`, credential-transition marker, identity-command sequence and optimistic-lock `version`. | `id`; unique nullable `cognito_sub`. | Roles restricted to `ROOT_ADMIN`, `ADMIN`, `AGENT`; statuses restricted to `PENDING`, `ACTIVE`, `DISABLED`, `DELETED`; exactly one `ROOT_ADMIN`; deleted status and `deleted_at` must agree; normalized email is unique. |
| `crm_session` | Server-side validity of one Cognito refresh-token family: `cognito_sub`, original `authenticated_at`, `last_activity_at`, status and termination fields. | `id`; `user_id → crm_user.id`; unique `origin_jti` where present. | Only `ACTIVE`/`TERMINATED`; a terminated session has `terminated_at`; absolute lifetime is anchored to immutable `authenticated_at`; never trust a browser session ID. |
| `crm_email_reservation` | Permanent ledger of all current/former login addresses and temporary claims made during email change. | `email_normalized`; `user_id → crm_user.id`; optional `pending_request_id → email_change_request.id`. | Primary key prevents address reuse across active, disabled or deleted users; retained reservations are never released. |
| `email_change_request` | Authorized login-email change: proposed normalized address, one-way verification-code hash, expiry, status, bounded failure count and initiation idempotency key. | `id`; `user_id` and `initiated_by_user_id → crm_user.id`. | At most one pending/applying request per user and per proposed email; status is `PENDING`, `APPLYING`, `COMPLETED`, `FAILED` or `EXPIRED`; code is never stored in clear text. |
| `promotion_transition` | Root-authorized Agent-to-Admin handover with idempotency key, Client Service block state, remaining-assignment count, status and completion time. | `id`; target and initiator each → `crm_user.id`. | Status is `PENDING`, `BLOCKED`, `READY`, `COMPLETED` or `CANCELLED`; remaining count cannot be negative; role changes only after zero-assignment confirmation. |
| `audit_outbox` | Durable audit-delivery journal: action, outcome, time, correlation ID, sanitized JSON payload, claim/retry/failure/delivery bookkeeping. | `id`; unique `event_id`, unique idempotency key; optional actor/target → `crm_user.id`. | Status is `PENDING`, `CLAIMED`, `DELIVERED` or `FAILED`; claim fields must appear together; terminal timestamps agree with status; outcome is `SUCCEEDED`, `DENIED` or `FAILED`. |
| `identity_command_outbox` | Durable Cognito command journal: command type, per-user commit sequence, retry/claim/failure/completion bookkeeping. | `id`; `user_id → crm_user.id`; unique idempotency key and `(user_id,user_sequence)`. | Commands for one user dispatch in committed sequence order; status is `PENDING`, `CLAIMED`, `COMPLETED` or `FAILED`; a claimed/terminal row must have matching claim/terminal metadata. |
| `notification_outbox` | Durable notification-delivery journal. It stores only the email-change request reference, not an address or a verification code. | `id`; `email_change_request_id → email_change_request.id`; unique idempotency key. | Status is `PENDING`, `CLAIMED`, `DELIVERED`, `SUPERSEDED` or `FAILED`; claim and terminal-state checks prevent stranded/ambiguous delivery. |

The final DynamoDB audit table is not a PostgreSQL relation. It receives immutable,
idempotent records from `audit_outbox`, supports direct event lookup, and has the
projected audit-list GSI used for newest-first, bounded-page read access. It has no
TTL because final audit history is retained for the project lifetime.

### Database relationship diagram

![User Management PostgreSQL schema diagram](user-management-schema.png)

The PNG above is a deterministic render of
[`user-management-schema.mmd`](user-management-schema.mmd), not an AI-generated
approximation. The Mermaid source below mirrors that checked-in render source and is
the easier version to update with a schema migration.

```mermaid
erDiagram
    CRM_USER {
        uuid id PK
        varchar cognito_sub UK
        varchar email_normalized UK
        varchar role
        varchar status
        timestamptz onboarding_completed_at
        uuid credential_transition_id
        bigint identity_command_sequence
        bigint version
    }
    CRM_SESSION {
        uuid id PK
        uuid user_id FK
        varchar origin_jti UK
        varchar cognito_sub
        timestamptz authenticated_at
        timestamptz last_activity_at
        varchar status
        varchar termination_reason
    }
    CRM_EMAIL_RESERVATION {
        varchar email_normalized PK
        uuid user_id FK
        uuid pending_request_id FK
        timestamptz reserved_at
    }
    EMAIL_CHANGE_REQUEST {
        uuid id PK
        uuid user_id FK
        uuid initiated_by_user_id FK
        varchar proposed_email_normalized
        varchar verification_code_hash
        varchar status
        timestamptz expires_at
    }
    PROMOTION_TRANSITION {
        uuid id PK
        uuid target_user_id FK
        uuid initiated_by_user_id FK
        varchar status
        boolean block_active
        integer remaining_assignment_count
    }
    AUDIT_OUTBOX {
        uuid id PK
        uuid event_id UK
        uuid actor_user_id FK
        uuid target_user_id FK
        varchar action
        varchar outcome
        varchar status
    }
    IDENTITY_COMMAND_OUTBOX {
        uuid id PK
        uuid user_id FK
        bigint user_sequence
        varchar command_type
        varchar status
    }
    NOTIFICATION_OUTBOX {
        uuid id PK
        uuid email_change_request_id FK
        varchar notification_type
        varchar status
    }

    CRM_USER ||--o{ CRM_SESSION : owns
    CRM_USER ||--o{ CRM_EMAIL_RESERVATION : reserves
    CRM_USER ||--o{ EMAIL_CHANGE_REQUEST : target
    CRM_USER ||--o{ EMAIL_CHANGE_REQUEST : initiates
    CRM_USER ||--o{ PROMOTION_TRANSITION : target
    CRM_USER ||--o{ PROMOTION_TRANSITION : initiates
    CRM_USER ||--o{ AUDIT_OUTBOX : acts_or_targets
    CRM_USER ||--o{ IDENTITY_COMMAND_OUTBOX : receives
    EMAIL_CHANGE_REQUEST ||--o{ CRM_EMAIL_RESERVATION : claims
    EMAIL_CHANGE_REQUEST ||--o{ NOTIFICATION_OUTBOX : drives
```

### HTTP payload schemas

The OpenAPI document is the normative schema. The compact schema map below helps
integrators select the correct response body; all objects reject unspecified input
properties and all response identifiers/timestamps are UUID/date-time strings.

| Schema | Required JSON properties | Notes |
| --- | --- | --- |
| `UserResponse` | `id`, `firstName`, `lastName`, `email`, `role`, `status`, `createdAt` | `onboardingCompletedAt` may be `null`; role/status vocabularies are listed in the HTTP section. |
| `UserPage` | `items`, `page`, `size`, `totalItems` | `items` is an array of `UserResponse`; page is zero-based. |
| `UserCommandResponse` | `commandId`, `status` | Status is `ACCEPTED` or `COMPLETED`. |
| `PromotionTransitionResponse` | `transitionId`, `status` | Status vocabulary is `PENDING`, `BLOCKED`, `READY`, `COMPLETED`, `CANCELLED`. |
| `EmailChangeRequestResponse` | `requestId`, `status`, `expiresAt` | Status vocabulary is `PENDING`, `APPLYING`, `COMPLETED`, `FAILED`, `EXPIRED`. |
| `AuditEventResponse` | `eventId`, `action`, `outcome`, `occurredAt` | Actor/target IDs may be `null`; no unfiltered payload is exposed. |
| `AuditEventPage` | `items`, `page`, `size`, `totalItems` | `items` is an array of sanitized `AuditEventResponse`. |
| `AuthorizationCheckResponse` | `granted`, `checkedAt` | Allow returns user/role/status; deny returns nullable fields plus a stable denial reason. Both are HTTP `200`. |
| `Problem` | `type`, `title`, `status` | Optional `detail`, `instance`, `code`; used for non-success HTTP responses. |

- Flyway exclusively owns schema evolution (`V1`–`V9`); Hibernate validates but never
  changes schema. Primary tables cover users, normalized email reservations, sessions,
  promotion transitions, email-change state and three outboxes.
- Aurora connection settings are environment supplied (`DB_URL`, `DB_USERNAME`,
  `DB_PASSWORD`) with a deliberately bounded pool. No production secret or static AWS
  credential is committed. ECS task roles access Cognito, DynamoDB, SES and Secrets
  Manager; SDK types remain in their corresponding infrastructure adapter packages.
- Required environment configuration includes Cognito issuer/pool/client IDs (including the
  Account and Client machine client IDs), database values, AWS region, `LEGAL_ENTITY_ID`, the
  audit table (`AUDIT_TABLE_NAME`, created by `terraform/environments/dev/storage.tf`), verification/root-email secret IDs and notification
  sender. Human and machine client IDs are identifiers, not secrets.
- Actuator exposes only `health` and `info`; unauthenticated health responses never
  expose dependency details. Graceful shutdown is enabled.
- Metrics include authorization decisions/latency, Cognito operation latency and
  OpenTelemetry spans. Cognito latency is measured, not guessed. OTLP export, ECS
  task topology, Aurora capacity, DynamoDB index/IAM policy, log-retention wiring,
  alarms, backups and restore exercises are deployment responsibilities.

## Verification status and remaining work

The full Java 25 Docker-backed suite most recently passed with no failures, errors or
skips. It includes unit, MVC/security, ArchUnit, OpenAPI, PostgreSQL Testcontainers
and LocalStack coverage. The contract is validated both structurally and against
controller routes.

Implemented and verified in code/test: role/schema constraints; API OpenAPI route and
schema parity; package/AWS SDK boundaries; root bootstrap workflow unit coverage;
audit DynamoDB list/read behavior including GSI traversal, bounded depth, unavailable
store and sanitized output; retention guardrails; password workflow PostgreSQL crash
and permission cases; authorization and Cognito metrics/tracing.

The following need environment/other-team evidence before the project can claim full
deployment verification: Cognito invitation/onboarding/reset/MFA behavior; IAM least
privilege and absence of Cognito delete-user permission; real DynamoDB GSI/table and
audit dispatch configuration; SES delivery; dedicated Aurora/ECS/IaC deployment,
multi-AZ, alarms, backups and restore; Client Service authenticated promotion
contract; consuming-service 250 ms timeout/fail-closed behavior; frontend accessibility
and browser five-second response measurement. A concurrent qualifying-activity
PostgreSQL test is also absent: behavior is protected by the conditional update and
existing expiry/non-revival tests, but trace evidence should not describe it as
executed concurrency coverage until that test is added.

No public root registration or maintenance redrive API exists. Root emergency MFA
recovery and authenticated operational redrive ownership remain deliberate deferred
decisions. Do not expose either casually: each needs a separately authorized,
audited maintenance design.
