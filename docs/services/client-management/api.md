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

### Client field rules

The backend checks these itself; the frontend's checks are for convenience only. A breach gets `400 validation-error` naming the field.

- **Phone number:** `+` and 10 to 15 digits, nothing else (`^\+\d{10,15}$`). `+6591234567` passes; `91234567`, `+65 9123 4567` and `+65-9123-4567` don't. Stored numbers already have this form, so existing rows are unaffected.
- **Postal code:** checked against the format of the deployment's country (`crm.region.country`). `RegionPolicy.POSTAL_CODE_FORMATS` maps each country to its pattern, and the frontend's `src/lib/postalCodes.ts` holds the same map. Singapore (six digits) is the only enabled country; the service refuses to start with a country that has no format.
- **Account type and status** (`POST /api/v1/accounts`): `accountType` is `Savings`, `Checking` or `Business`; `accountStatus` is `Active`, `Inactive` or `Pending`, exactly as written. Anything else gets `400 invalid-request`. The database has the same lists as `CHECK … NOT VALID` constraints (V35): new rows are checked, existing rows are not scanned. A later release runs `VALIDATE CONSTRAINT` once dev data has been checked.

### NRIC/FIN on clients

- `POST /api/v1/clients` requires `nric`. Spaces and case don't matter. A missing value gets `400` with field error "nric is required"; a bad format or check letter gets "nric must be a valid NRIC or FIN".
- `PUT /api/v1/clients/{clientId}` takes an optional `nric`. Absent or null keeps the recorded one, so an older frontend's edit can't wipe it. A different valid number replaces it and resets verification, like any profile change.
- A number already held by a client in the legal entity, deleted clients included, gets `409` "a client with this NRIC/FIN already exists in this legal entity".
- Client responses and lists carry `nricMasked`: `*****567D`, or `null` when none is recorded. No response, error or audit record carries the full number. See [NRIC/FIN handling](README.md#nricfin-handling).

### Identity verification link

```http
POST /api/v1/clients/{clientId}/verification-link
POST /api/v1/clients/{clientId}/verify
```

`/verify` is the brief's name for the same call and behaves identically; `/verification-link` stays for existing callers. Neither approves the client: approval comes from the automatic document checks or an Agent's manual review (`POST /api/v1/clients/{clientId}/verification-reviews`).

The owning Agent sends the client a 48-hour link to upload their identity document and proof of address. Any earlier unused link stops working, earlier uploads are set aside, and the client becomes `PENDING_SUBMISSION`. The token, the client's status, the email and a `VERIFICATION_LINK_SENT` audit event (`CLIENT_VERIFICATION_LINK_SENT` in the shared log) commit together. The audit names the client only, never the token or the email address. Another Agent's client gets `404` and no audit. The emailed link always starts with the configured portal URL, which the service checks at start-up is public HTTPS ([onboarding link URL](setup.md#onboarding-link-url)).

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
- **What the Agent did:** each reminder has a key naming one occurrence, such as `BIRTHDAY:2026-11-05`, `ANNIVERSARY:2026-11-03`, `CALLBACK:<queue item>` or `NOTE:<note id>`. `PUT` with `DONE`, `SNOOZED` (with a `snoozedUntil` day after today, within a year) or `OPEN` (clears it). `GET` also returns the Agent's states: everything snoozed, and anything changed in the last 400 days. Giving a note a new `remindOn` date opens its `NOTE:<note id>` reminder again in the same transaction, so a reminder marked done or snoozed for the old date doesn't hide the new one; changing only the text leaves it as it is. The Calendar shows a reminder marked done on its day, dimmed, rather than hiding it.
- **Who:** Agents only. An Admin gets `403`. Another Agent gets `404` for a client that isn't theirs.
- **Audit:** a change is audited as `REMINDER_COMPLETED` (marked done), `REMINDER_SNOOZED` or `REMINDER_REOPENED` (done or snoozed taken off), published as `CLIENT_REMINDER_COMPLETED`, `CLIENT_REMINDER_SNOOZED` and `CLIENT_REMINDER_REOPENED`. Each carries the client and the Agent, with the reminder key and the before and after state in the encrypted payload. A save that changes nothing is not audited. A note's reminder date is audited with the note, and a new date that opens the reminder again is also audited as `REMINDER_REOPENED`. V37 adds them to `audit_event`'s allowed actions.

### Client erasure (Admins)

```http
POST /api/v1/clients/{clientId}/erasure
```

GDPR erasure (Art. 17) for a client's right-to-erasure request. Only an Admin of the client's legal entity may call it; it is the one client change an Admin makes, so it has its own live check (`authorizeErasure`): an Agent gets `403`. It works on active, inactive and soft-deleted clients. In one transaction:

- **The client row** becomes a soft-deleted tombstone (`lifecycle = DELETED`, `erased_at` set). Name, date of birth, gender, email, phone, address and NRIC/FIN are replaced by placeholders that still satisfy the table's checks: `Erased`, 1900-01-01, `PREFER_NOT_TO_SAY`, `erased-<clientId>@erased.invalid`, `+00` and 13 digits from the client ID (no real number starts with `+0`), `Erased`, `Singapore`, `000000`; the NRIC/FIN columns are cleared. The IDs, owner, verification outcome and times stay.
- **Deleted:** notes, reminder states, onboarding documents (rows, and every S3 version under `onboarding/<clientId>/`, before the commit) and verification links.
- **Kept with their values replaced:** the client's audit events keep who, what, when and the client ID, and their encrypted before/after values become `{"clientId": …}`; the emails sent to the client keep their rows, with the encrypted address and its fingerprint replaced. V38's triggers allow exactly that, only inside the erasure's transaction (`SET LOCAL crm.client_erasure`); both tables stay append-only otherwise. Queued emails to the client are not sent.
- **Kept as they are:** accounts and transactions, which the bank must keep. So a client with an open account, or one being opened, gets `409` until it is closed.
- **Recorded:** a `CLIENT_ERASED` audit event with IDs only (`ERASE` here), and a `client.erased` business event (`{clientId, legalEntityId, erasedAt}`), which EventBridge routes to the case service and Engagement & Outreach ([client-erasure.tf](../../../terraform/environments/dev/client-erasure.tf)). They blank their own copies; the lake export leaves soft-deleted clients out.
- **Idempotent:** erasing an erased client changes nothing, writes no audit or event, and returns `200` with the first erasure's time and `alreadyErased: true`.
- **Failures:** if User Management, the audit store or S3 can't be reached, the answer is `503` and nothing is committed; trying again finishes the job.

The audit trail keeping IDs only is the GDPR Art. 17(3)(b) and (e) exemption: records the bank must keep for its legal obligations. That is documented here, not coded around.

## Transaction import

The bank writes transaction files to an external file store; Client Management
imports each one. In dev that store is an S3 bucket filled by the synthetic file
producer ([transaction simulator](transaction-simulator.md)); locally and in tests
it is a directory with the same layout:

```text
inbound/                     files waiting to be imported
processing/<runId>/<name>    a file being imported by that run
processed/yyyy/MM/dd/<name>  imported (and skipped duplicates, with <name>.result.json)
failed/yyyy/MM/dd/<name>     refused, all records rejected, or out of retries, with <name>.result.json
```

Amazon EventBridge Scheduler starts the headless importer every 5 minutes in dev, as
a task apart from the website (`terraform/environments/dev/transaction-import.tf`).
One invocation takes the import lock, recovers anything a dead runner left in
`processing/`, then imports up to `CRM_BANK_FILES_MAX_FILES_PER_RUN` (20) files from
`inbound/` in name order, each as its own run:

1. The run is recorded (`RUNNING`, with the file name and listed size) and the file
   moves to `processing/<runId>/`.
2. The whole file is read and checked before anything is saved: size (10 MiB),
   the stored SHA-256 (S3 checksum mode), what the content is (a spreadsheet, XML,
   JSON or binary file is refused whatever its name), the `.csv` name, UTF-8,
   the exact header, and a `TRAILER,<n>` last line whose count matches.
3. A file with the SHA-256 of one already imported is `SKIPPED` (`DUPLICATE_FILE`)
   and writes nothing. A different file reusing an imported name fails
   (`FILE_NAME_REUSED`).
4. Each data line is checked by itself. A bad line is rejected with its line
   number and the column at fault; the others are imported. Lines are saved in chunks of
   `CRM_BANK_FILES_CHUNK_SIZE` (500); each chunk commits its transactions,
   rejections, counts and `TransactionsImported` event together.
5. The run completes and the file is filed away.

CSV v1 has exactly these columns, no quoting, LF or CRLF line ends, and an optional
UTF-8 BOM:

```text
bank_transaction_id,client_id,account_id,legal_entity_id,type,amount,currency,occurred_at,status,source_updated_at
BTX-1,<client uuid>,<account uuid>,SG-TEST-ENTITY,DEPOSIT,125.50,SGD,2026-10-01T02:00:00Z,COMPLETED,2026-10-01T02:05:00Z
TRAILER,1
```

Amounts are plain positive decimals (at most four places); instants are ISO 8601
UTC. A record goes through the existing upsert on `(source_system,
bank_transaction_id)`: an identical record counts as read, a newer
`source_updated_at` updates the transaction without changing its `transactionId`,
`clientId` or `accountId`, and an older one is rejected as `STALE_SOURCE_CHANGE`.
Rejections and import-run records are retained 30 days and then purged; immutable
audit records are not affected.

A run ends:

| Status | When | File goes to |
| --- | --- | --- |
| `SUCCEEDED` | Every line imported (an empty file with `TRAILER,0` too) | `processed/` |
| `PARTIALLY_SUCCESSFUL` | Some lines rejected; or a chunk failed after earlier chunks committed | `processed/`; `inbound/` to try again after a chunk failure |
| `FAILED` | The file failed a check (stage `VALIDATE`), every line was rejected, it could not be read, or its first chunk failed | `failed/`; `inbound/` to try again after a read, save or internal failure |
| `SKIPPED` | Same SHA-256 as a file already imported | `processed/` |

A file that stopped for a transient reason (stage `FETCH` or `SAVE`,
`INTERNAL_FAILURE`, `INTERRUPTED`) goes back to `inbound/` until it has stopped
`CRM_BANK_FILES_MAX_ATTEMPTS` (3) times with that name and content, then to `failed/`.
Records are idempotent, so trying again is safe. A failed run keeps why on its
`import_run` row: the stage (`FETCH`, `VALIDATE` or `SAVE`), the category
(`EMPTY_FILE`, `UNSUPPORTED_FORMAT`, `INVALID_ENCODING`, `INVALID_HEADER`,
`MISSING_TRAILER`, `RECORD_COUNT_MISMATCH`, `CHECKSUM_MISMATCH`, `FILE_TOO_LARGE`,
`FILE_NAME_REUSED`, `DUPLICATE_FILE`, `SOURCE_UNAVAILABLE`, `TIMEOUT`,
`SOURCE_ACCESS_DENIED`, `SOURCE_NOT_FOUND`, `INTERRUPTED` or `INTERNAL_FAILURE`), the
line when one line made the file fail, and a short detail. Details, results and logs
name categories, counts, line numbers, field names, exception types and code
locations only; no value from a file is kept or logged. A store that cannot be
listed is one `FAILED` run with no file. An empty inbox records nothing. The task
exits 1 when any run in it `FAILED`; `SKIPPED` does not fail it.

Bank files are the only source. The transitional JSON change stream
(`CRM_TRANSACTION_IMPORT_SOURCE=api`), its cursor checkpoint and the
`POST /internal/v1/import-maintenance/cursor` reset were removed in the release
after the file import; the variable is now ignored. Neither the web service nor the
importer needs a core-banking URL or OAuth identity. The settings are:

| Variable | Default | Meaning |
| --- | --- | --- |
| `CRM_BANK_FILES_STORE` | `directory` | `s3` or `directory` |
| `CRM_BANK_FILES_BUCKET` | | Bucket, required for `s3` when an import starts |
| `CRM_BANK_FILES_DIRECTORY` | | Root folder, required for `directory` when an import starts |
| `CRM_CORE_BANKING_SOURCE_SYSTEM` | `CORE-BANK` | Source system the transactions are recorded under |
| `CRM_LEGAL_ENTITY_ID` | | Whose files these are |
| `CRM_BANK_FILES_MAX_FILE_BYTES`, `_MAX_RECORDS`, `_MAX_LINE_BYTES` | 10485760, 100000, 4096 | Limits for one file |
| `CRM_BANK_FILES_MAX_FILES_PER_RUN`, `_CHUNK_SIZE`, `_MAX_ATTEMPTS` | 20, 500, 3 | Limits for one invocation |

### Import runs (Admins)

```http
GET /api/v1/import-runs?page=0&size=20
GET /api/v1/import-runs/{runId}
GET /api/v1/import-runs/{runId}/rejections?page=0&size=50
```

Newest runs first, each with its status, times, processed/accepted/rejected counts,
its bank file (`file`: name, size, SHA-256, recognised format and the trailer's
record count; null when the store could not be listed) and, when it stopped early
or was skipped, its failure (stage, category, detail, and `lineNumber`, which may be
null). Runs of the retired change stream stay readable until they are purged: they
have no `file`, and their failure may carry the `pageIndex` it stopped on. Rejections list each
rejected record's source key, reason, `lineNumber` and `fieldName`, ordered by line,
those without a line last. The object key in the store is never shown. Admins and
Root Admins in the legal entity only: Agents get `403`, and a run in another entity
or one already purged gets `404`. Reading runs is not audited: they hold no client
details. The frontend shows them under **Import runs**.

Each run writes a start and a completion import audit. The completion evidence of a
file run carries the file name and SHA-256, the trailer count, rejections by reason
and the first 100 rejected lines as line, field and reason. Local outcomes are
`SUCCEEDED`, `PARTIALLY_SUCCESSFUL`, `FAILED` and `SKIPPED`. The shared audit store
keeps `PARTIALLY_SUCCESSFUL` as its own outcome and has no `SKIPPED`, so delivery
sends `SKIPPED` as `SUCCEEDED` with reason `DUPLICATE_FILE`. Releases before this one
sent a partial run as `FAILED` with reason `PARTIALLY_SUCCESSFUL`; those records stay
as they are.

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
start/end and outcomes, rejections, and bank file failures are recorded as sanitized
intent — no payloads, amounts, tokens, or unnecessary identifiers. A successful
read returns only after its audit intent is durably committed. The audit dispatcher
publishes metadata to EventBridge (see [shared audit operations](../user-management/audit.md)) and the SES
dispatcher delivers email; both provide retries and redrive, and the local outboxes
guarantee durable local capture.

A request whose User Management check fails, rather than being denied, gets `503`
`dependency-unavailable`. The service also logs a warning with the failure reason
(`DEPENDENCY_TIMEOUT`, `DEPENDENCY_UNAVAILABLE` or `INVALID_RESPONSE`) and the error
type, under the request's correlation ID, never the token or the caller.

### Circuit breaker on User Management

Calls to User Management go through one Resilience4j circuit breaker, `user-management`:
the authorization check on every request, and the reads of a transfer target and of
Root's promotion handover (`DelegatedAgentEligibilityAdapter`,
`DelegatedPromotionIntentAdapter`). Each call keeps its own timeout
(`CRM_USER_MANAGEMENT_TIMEOUT`, default 250 ms, at most 5 s; dev sets 250 ms), and a timeout counts as a failure.

- **Opens** when half of the last 100 calls failed, judged once at least 50 were made.
  A 4xx from the delegated reads is User Management answering, so it doesn't count.
- **While open** (5 s), the call fails at once without a request. The authorization
  check fails as `DEPENDENCY_UNAVAILABLE`, so the request gets `503`
  `dependency-unavailable` and a `FAILED` authorization audit intent, as when User
  Management is down. A transfer or promotion read gets `503` too. Nothing is
  allowed while the breaker is open.
- **Then** it lets 10 calls through. If they succeed it closes; otherwise it opens again.

The settings were 20 calls, 10 minimum and 30 s open until November 2026. Then a burst of first sign-ins on a just-started User Management made 34 checks time out, and the breaker turned that into 414 refusals over the following seconds of the test. A real outage still opens it within 50 calls.

Settings live under `crm.circuit-breakers` (`CRM_CIRCUIT_BREAKER_SLIDING_WINDOW`,
`_MINIMUM_CALLS`, `_FAILURE_RATE_PERCENT`, `_OPEN_FOR`, `_HALF_OPEN_CALLS`). Shared
audit delivery is not behind the breaker: its outboxes keep their own retry and
redrive.

### Audit records (Admins)

```http
GET /api/v1/audit-records/{eventId}
```

The shared audit log keeps who did what and when, never field values. Client
Management keeps each client event's values encrypted in its own `audit_event`
table, under the same `eventId` as the shared log. This endpoint shows one event to
an Admin or Root Admin in its legal entity, in the brief's Appendix 2 shape, and
records the look as a `CLIENT_READ`:

| Operation | `attributeName` | `beforeValue` | `afterValue` |
| --- | --- | --- | --- |
| `UPDATE` | each changed field's label, e.g. `First Name\|Address` | `LEE\|ABC` | `TAN\|XX` |
| `VERIFY` | the review's fields, e.g. `Verification Status` | before, where known | after |
| `CREATE` | `Client ID` | empty | the client ID |
| `READ` | `Client ID` | the client ID | the client ID (a read changes nothing) |
| `DELETE` | `Client ID` | the client ID | empty |

Every record also has `operation`, `agentId`, `clientId` and `dateTime`.
Attribute names and values are `|`-joined lists with `\` and `|` backslash-escaped.
A create or delete still stores every profile field's value, encrypted, but the
endpoint shows only the Client ID; this is a read-time view, so records written by
earlier releases come out in the same shape and a previous release still reads
what this one writes. Agents get `403`; account events, notes, erasures and unknown IDs get
`404`. Updates recorded before values were kept return an empty `attributeName`. After a
[client erasure](#client-erasure-admins) every event of that client shows no field values: they
were replaced with the client ID.

## Authorization

Human APIs validate access tokens and obtain current authorization from User Management. Agents operate on their own clients. Admins and Root Admins can read clients/accounts/transactions across Agents within their legal entity, and cannot perform client business writes, except [erasing a client](#client-erasure-admins). Identity, session, ownership and entity checks must remain enforced by the backend.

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

## Public onboarding upload limits

`POST /api/v1/public/onboarding/{token}/documents` accepts an identity document and proof of address. Each PDF may contain at most 4,500,000 bytes (4.5 decimal MB); each PNG, JPEG, WebP or GIF at most 3,750,000 bytes (3.75 decimal MB), matching the document reader. Exact limits are accepted.

Spring's multipart parser admits at most 4,500,000 bytes per part and 10,000,000 bytes per request, allowing two maximum-sized PDFs plus multipart overhead. Domain validation enforces the smaller image limit. Both the primary HTTP connector and the additional ALB HTTPS connector drain up to 11,000,000 bytes of an aborted upload so near-limit requests can receive the 413 response instead of a connection reset; substantially larger abusive requests can still be disconnected. Parser-limit failures return HTTP 413 with problem code `upload-too-large`, an actionable size warning and a correlation ID. Other document validation retains the existing malformed-request response.
