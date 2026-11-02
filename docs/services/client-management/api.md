# Client Management: api

Working directory for component commands and source paths: `services/client-management/`, unless stated otherwise.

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

### Client notes

```http
GET    /api/v1/clients/{clientId}/notes
POST   /api/v1/clients/{clientId}/notes
PATCH  /api/v1/clients/{clientId}/notes/{noteId}
DELETE /api/v1/clients/{clientId}/notes/{noteId}
```

An Agent's notes about their client, and the short facts they pin to keep in view.

- **Who:** the owning Agent writes, edits, pins and deletes notes. An Admin or Root Admin in the legal entity reads them. Another Agent gets `404`.
- **Pinned facts:** a pinned note is at most 160 characters, and a client has at most 8 (`409` for a ninth). Other notes are at most 2000 characters, with an optional type: `PERSONAL`, `FAMILY`, `PREFERENCE` or `FOLLOW_UP`.
- **Listing:** pinned facts first, then the newest notes, at most 200.
- **Edits:** `PATCH` changes only the fields it sends and needs the note's `recordVersion` (`409 stale-version` otherwise). Deletion is soft.
- **Ownership:** notes belong to the client, not to the Agent who wrote them, so they move with the client when it is reassigned.
- **Audit:** every change is audited as `CLIENT_NOTE_ADDED`, `CLIENT_NOTE_UPDATED` or `CLIENT_NOTE_DELETED`, with the before and after text in the encrypted payload, like a profile change. Reading notes is not audited separately. Opening the client already records `CLIENT_READ`.
- **Not exported:** notes are free text about a person. The lake exporter does not copy them.
- **Remind me on:** a note can carry a `remindOn` date. `PATCH` sets it with `remindOn` and removes it with `clearRemindOn: true`. The change is audited with the note.

### Reminders

```http
GET /api/v1/clients/reminders?from=2026-11-01&to=2026-11-30
PUT /api/v1/clients/{clientId}/reminders/{key}
```

An Agent's reminders. Birthdays, ages 55 and 65 and years with the bank are worked out by the frontend from client records, as the Calendar does. This API holds the two things that need storing.

- **Note reminders:** `GET` returns notes on the Agent's own clients with a `remindOn` date in the range (at most 400 days), with the client's name.
- **What the Agent did:** each reminder has a key naming one occurrence, such as `BIRTHDAY:2026-11-05`, `ANNIVERSARY:2026-11-03`, `CALLBACK:<queue item>` or `NOTE:<note id>`. `PUT` with `DONE`, `SNOOZED` (with a `snoozedUntil` day after today, within a year) or `OPEN` (clears it). `GET` also returns the Agent's states: everything snoozed, and anything changed in the last 400 days.
- **Who:** Agents only. An Admin gets `403`. Another Agent gets `404` for a client that isn't theirs.
- **Not audited:** done and snoozed are the Agent's own workflow state, not client data. A note's reminder date is client data and is audited with the note.

## Transaction import

The external core-banking source is a separately runnable simulator under
`services/client-management/simulator/`: `GET /transactions/changes` with a
bounded page size and an opaque cursor, protected by OAuth 2.0 client
credentials. It is a dummy external HTTP process, not a bank system.

Amazon EventBridge Scheduler starts one import run every 5 minutes in dev, as a
task apart from the website (`terraform/environments/dev/transaction-import.tf`). For each page the
worker loads the committed cursor, fetches the next page, validates the envelope
and every record, resolves the client/account relationship, idempotently
inserts or updates accepted transactions, stores sanitized rejection evidence,
and commits accepted rows, rejections, counts, and the next cursor atomically.
The cursor advances only with the page transaction, so a crash replays the same
page safely and no source change is skipped or duplicated. A newer source change
updates source-owned fields without changing `transactionId`, `clientId`, or
`accountId`. Rejected payloads and import-run records are retained 30 days and
then purged; immutable audit records are not affected.

A run ends `SUCCEEDED`, `PARTIALLY_SUCCESSFUL` (some records rejected, a later page
failed after earlier pages were read, or the page bound left changes for the next
run) or `FAILED` (its first page failed, or every record it read was rejected).
Records already imported count as read, so a replay that finds nothing new does not
fail. A run that stops early keeps why on its `import_run` row: the stage
(`FETCH` from core banking or `SAVE`), the category (a core-banking category such
as `MALFORMED_ENVELOPE`, or `INTERNAL_FAILURE`), the page, and a short detail. For an
internal failure the detail and the log name exception types and the code location
only, because database messages can quote the row.

### Import runs (Admins)

```http
GET /api/v1/import-runs?page=0&size=20
GET /api/v1/import-runs/{runId}
GET /api/v1/import-runs/{runId}/rejections?page=0&size=50
```

Newest runs first, each with its status, times, processed/accepted/rejected counts
and, when it stopped early, its failure. Rejections list each rejected record's
source key and reason. Admins and Root Admins in the legal entity only: Agents get
`403`, and a run in another entity or one already purged gets `404`. Reading runs is
not audited: they hold no client details. The frontend shows them under **Import runs**.

## Audit

```text
Client Management audit outbox -> EventBridge -> SQS -> audit Lambda -> DynamoDB
```

Client Management never writes DynamoDB or SQS directly. Business transactions append encrypted/minimized audit intent and encrypted
notification recipients to PostgreSQL through provider-neutral domain ports; denied
and dependency-failed current-state authorization checks append a separate minimal
event containing no bearer token, refresh-family identifier, authentication time,
role, or account-status snapshot. Immutable event history is separated from mutable
delivery state. Successful and denied client/account/transaction reads, import
start/end and outcomes, rejections, and simulator failures are recorded as sanitized
intent — no payloads, amounts, tokens, or unnecessary identifiers. A successful
read returns only after its audit intent is durably committed. The audit dispatcher
publishes metadata to EventBridge (see [shared audit operations](../user-management/audit.md)) and the SES
dispatcher delivers email; both provide retries and redrive, and the local outboxes
guarantee durable local capture.

A request whose User Management check fails, rather than being denied, gets `503`
`dependency-unavailable`. The service also logs a warning with the failure reason
(`DEPENDENCY_TIMEOUT`, `DEPENDENCY_UNAVAILABLE` or `INVALID_RESPONSE`) and the error
type, under the request's correlation ID, never the token or the caller.

### Audit records (Admins)

```http
GET /api/v1/audit-records/{eventId}
```

The shared audit log keeps who did what and when, never field values. Client
Management keeps each client create, update, delete and verification event's
values encrypted in its own `audit_event` table: create records every profile
field's value after, delete every value before, update each changed field before and
after. This endpoint decrypts one event for an Admin or Root Admin in its legal
entity, with the same `eventId` as the shared log, and records the look as a
`CLIENT_READ`. Attribute names and values are `|`-joined lists with `\` and `|`
backslash-escaped. Agents get `403`; account events, reads, notes and unknown IDs
get `404`. Events recorded before values were kept return an empty `attributeName`.

## Authorization

Human APIs validate access tokens and obtain current authorization from User Management. Agents operate on their own clients. Admins and Root Admins can read clients/accounts/transactions across Agents within their legal entity, and cannot perform client business writes. Identity, session, ownership and entity checks must remain enforced by the backend.

Machine integrations use dedicated authenticated internal contracts; do not expose them through the public frontend or substitute machine scopes for human authorization. Consult the [canonical API](../../../services/client-management/openapi/client-management-v1.json) and current security configuration for exact endpoints and scopes.

### Outreach access decisions

```http
POST /internal/v1/client-access-decisions
```

Engagement & Outreach asks here whether an Agent may record a contact attempt for a client (`RECORD_OUTREACH`) or read the client's contact history (`READ_OUTREACH_HISTORY`).

- **Who may ask:** only the Outreach machine identity, the Cognito app client named by `crm.cognito.outreach-client-id`, with the `client-management/internal.access` scope. It may ask for those two actions in its own legal entity and nothing else; any other action or legal entity gets `403`, and it can reach no other route. No other caller may ask for either action (`403`).
- **Decision:** both actions are decided the same way. `allowed` is `true` only when `requestingActorId` is the Agent who owns the client in that legal entity and the client is not deleted. Otherwise it is `false` with reason `CLIENT_UNAVAILABLE`, the same for absent, foreign, reassigned and deleted clients. Admins are not allowed through it.
- **Shape:** the request is `{clientId, requestingActorId, legalEntityId, action}`; the response is `{allowed, clientId, legalEntityId, action, reason, checkedAt}`, with no client details.
- **Audit:** a decision writes no audit record and logs no client details.

Client Management no longer exports client facts to Outreach: the `/internal/v1/outreach-client-snapshots` routes are gone, and so is the `client-management/outreach-facts.read` scope. Migration V28 deleted every export's client facts, and V29 drops the export's tables.
