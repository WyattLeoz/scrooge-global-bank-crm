# Checkpoint 2: accepted client-facts contract

> Historical. The client-facts export this contract describes has been removed: Outreach keeps no copy of client facts and asks Client Management for an access decision on each request. See the [service overview](../README.md).

Accepted 21 October 2026, including stale pause/end rejection and permanent compact export
receipts. The source, consumer, access safeguards and bounded local browser integration have
since been implemented and reviewed. See [verification](verification.md) for results and limits.

This document defines the accepted application contract. Synchronization remains disabled by
default; live acceptance and the infrastructure owner's transport/configuration decisions remain
separate. Acceptance requirements below do not themselves claim executed tests.

## Confirmed decisions and boundaries

- Client Management owns clients, accounts and transactions. Outreach calls its APIs and stores
  its own minimal read model; it never connects to Client Management's database.
- Outreach owns campaigns, attempts, callbacks, closures and derived engagement/membership.
  Recording a conversion does not create an account or transaction.
- Previously accepted: consistent full snapshots every 15 minutes; sum original deposits of
  non-deleted SGD accounts, without FX or substitution of current balances.
- Confirmed 21 October: `activeAccountCount` means accounts with `deleted_at IS NULL`, regardless
  of `accountStatus`, filtered by both client ID and legal entity. Preserve existing Client
  Management account-status and deletion behavior.
- Previously accepted: snapshot ownership for reads, live Client Management ownership decisions
  for writes, and fail-closed client-data reads once source capture is one hour old.
- Reassignment/deletion can remain visible to the former agent until the next publication:
  normally up to 15 minutes **plus export, transfer, refresh and publication time**. Failures can
  extend this until the one-hour source-capture cutoff. This is delayed read revocation, not
  immediate revocation. User/session authorization remains live on every request.
- The shared platform's checked-in private HTTP URLs are confirmed repository configuration;
  HTTPS availability is not confirmed by the infrastructure owner. Outreach's existing HTTPS /
  loopback-only HTTP validation stays intact. Transport resolution is a deployment dependency.

The sections below define the approved design. Implementation status must be assessed separately: Stage A covers source export. Stage B adds consumer synchronization and atomic publication;
Stage C implements campaign entity configuration, request consistency and freshness enforcement;
its evidence is recorded separately in [verification](verification.md).

## Inspected source and field mapping

Evidence: Client Management `ClientResponse`, `AccountResponse`, `Client`, `Account`, migrations
V1/V5, `AccountRepository`, `RepositoryActiveAccountQuery`, public controllers and security chain;
Outreach `ClientProfileSnapshot`, `ClientAttributes`, `EngagementCalculator`,
`JdbcEngagementFactsAdapter`, `MembershipService` and V1 schema.

| Export field | Source / meaning | Missing or invalid handling approved |
| --- | --- | --- |
| `clientId` | Client Management `client.client_id`, UUID | Required; unique within the entity/export. Reject duplicate IDs. |
| `legalEntityId` | Trusted deployment entity, identical to client and account entity | Required and must match authenticated deployment; reject mismatch. |
| `owningAgentId` | `client.owning_agent_id`, the same User Management user ID used by Outreach | Required, nonblank, at most 100 characters. Never substitute a Cognito subject. |
| `displayName` | Existing `firstName + " " + lastName` | Required, maximum 101 characters; no email/phone fallback. |
| `dateOfBirth` | `client.date_of_birth` | Required, valid date; reject future DOB. |
| `relationshipStart` | `client.created_at` converted to Asia/Singapore date | Required; never use account opening date or migration execution time. |
| `clientLifecycle` | `INACTIVE`, `ACTIVE`, `DELETED` | Preserve exact source value, including tombstones. Unknown values reject the export. |
| `verificationStatus` | Source supports `UNVERIFIED`, `APPROVED`; document verification also emits `PENDING_SUBMISSION`, `PROCESSING`, `MANUAL_REVIEW_REQUIRED` | Preserve `UNVERIFIED`/`APPROVED`. Project the three known pending/review states to Outreach's `UNVERIFIED` read model; never manufacture approval or the historical `REJECTED` value. Unknown values fail validation. |
| `accountTypes` | Approved: sorted distinct exact `bank_account.account_type` for non-deleted accounts in the same entity/client | Empty array only when no matching accounts. Preserve unfamiliar valid values, without guessing their product mapping. |
| `activeAccountCount` | **Confirmed:** count accounts with `deleted_at IS NULL`, regardless of `accountStatus`, matching both `client_id` and `legal_entity_id` | Nonnegative integer; zero only for no matching non-deleted accounts. Do not change existing account-status or deletion behavior. |
| `totalInitialDeposit` | Exact sum of `initial_deposit` where account is non-deleted and currency is `SGD`, same entity/client | Zero is valid for an empty qualifying set **or qualifying accounts whose deposits are zero**. Missing, negative or otherwise invalid monetary data fails export. Decimal string, four fractional digits, never floating point. |

All account aggregates are computed by Client Management from its own database in the **same
source transaction** as client capture. The SGD restriction applies to the deposit metric; account
types/count reflect all non-deleted accounts. Current schema and create validation require SGD.
Do not synthesize account IDs, balances, transactions, prior conversations or marketing consent.

A valid account with `initialDeposit = 0.0000` still contributes to `activeAccountCount` and
`accountTypes` when non-deleted. It contributes zero to the deposit sum and maps through the
existing `BELOW_10K` deposit band normally. Do not reject it, drop it from the count/types, or
interpret zero as missing data, no account, closure or ineligibility beyond existing campaign
criteria. This preserves Client Management's nonnegative-deposit validation.

The source permits account types up to 40 characters and arbitrary alphabetic account statuses.
Outreach currently stores account types in `VARCHAR(20)[]`, so approved implementation must widen
that local column to 40 and preserve the source values. Campaign criteria still match exact
existing names; unknown types do not become Savings/Checking/Business automatically.

Individual deposits fit `NUMERIC(19,4)`, but their sum may exceed it. Approved Outreach storage
uses an exact numeric aggregate capable of holding that sum (widen current aggregate column,
no rounding or clamping). Reject unsupported ranges before publishing a generation.

Outreach derives age, tenure, deposit band and months since last contact locally from these fields
and its existing attempt history. Engagement state, converted products, failed attempts, cooldowns,
callbacks and suppression/closure records are **not** sourced from bank transactions or account
status. No upstream consent/DNC or external interaction-history feed was found in this contract;
existing Outreach rules apply only to facts it actually holds. Zero accounts does not imply that
the client is deceased, deleted or has requested no contact.

## Approved campaign legal-entity configuration and isolation

Inspected gap: `CampaignAdminService` currently hardcodes `LEGAL_ENTITY = "sg"`; campaign
repositories/catalog and preview population reads also use unfiltered lookups. Single-entity
deployment does not justify propagating that constant into real integration or trusting foreign
rows. These are application changes required by this contract, not existing guarantees.

- In integrated mode, use the existing required `CRM_OUTREACH_LEGAL_ENTITY_ID` as the one trusted
  entity for new campaigns, source manifests, snapshots, derived membership/queue data and audit
  delivery. Require exact agreement with the Client Management entity and existing authorization
  configuration. Missing/blank configuration fails startup; no `sg` default, case conversion or
  inference from currency, browser input or an unvalidated token claim. Demo retains its `sg`
  seed behavior. No new infrastructure environment variable is needed for this rule.
- Create assigns this trusted entity server-side. Campaign entity is immutable and absent from
  editable fields. Bind campaign creation deduplication to the trusted entity and caller; a
  replay must never return a campaign from a different entity. Preserve existing campaign IDs
  and history, without bulk re-keying them.
- Scope list/detail/update/status/preview/statistics, catalog/cache, counts, memberships and
  refresh queries to the trusted entity. Check both campaign and client entity before evaluating
  or joining a membership, callback, conversion history or other population input. UUID or owner
  equality alone is insufficient. Foreign campaign IDs return `404`, with no definition, counts,
  mutation or audit event. Existing admin/agent roles, live user/session checks and agent
  ownership restrictions remain in force; entity scope grants no new role permissions.
- A cache entry is entity-bound and never returns campaigns from a previous configuration.
  Treat entity configuration as immutable for the process/database deployment. On integrated
  startup, validate entity-bearing campaign/snapshot rows and publication metadata against the
  configured entity; fail closed with a non-PII diagnostic if foreign/demo data is present.
  Do not relabel existing `sg` campaigns to make an inconsistent database start. Require explicit
  owner-led data reconciliation or a correctly isolated database, without deleting user data.
  Query-time filtering remains necessary even after startup checks.

## Approved internal API and security

Existing public client/account APIs require human identity/session authorization, expose excess
contact information, and page mutable data independently. They cannot provide a consistent full
snapshot. Reuse their domain facts and validation; do not grant the machine public client access.

Use the checkpoint 1 dedicated Outreach machine ID, additionally requiring a new, approved
`client-management/outreach-facts.read` scope for **only** these routes:

| Request | Result |
| --- | --- |
| `POST /internal/v1/outreach-client-snapshots` with `Idempotency-Key: <UUID>` and empty JSON body | `201` immutable export manifest; identical retry returns `200` and the same manifest. |
| `GET /internal/v1/outreach-client-snapshots/{snapshotId}` | `200` manifest for restart/recovery. |
| `GET /internal/v1/outreach-client-snapshots/{snapshotId}/clients?cursor=…&size=100` | `200` immutable page; omit cursor for first page. |

Do not widen the machine boundary to `/internal/**`. Extend its exact route/method allowlist,
then independently require registered identity + facts scope + trusted legal entity in the
controller. Human tokens and legacy machine callers remain denied even with that scope. Existing
access-decision route still requires `client-management/internal.access` and its current action
restrictions. No caller-supplied legal entity, owner filter, redirect destination or callback URL.

Manifest: `schemaVersion: 1`, `snapshotId: UUID`, `legalEntityId`, `capturedAt: UTC instant`,
`expiresAt: UTC instant`, `totalClients: integer`. `capturedAt` is a conservative source capture
timestamp, taken before establishing the database read snapshot, never after export completion.
All retained client rows, including `DELETED`, are included, across all owners in the entity.

Page: the manifest identity/version/capture/entity fields, `items: [fields above]`,
`nextCursor: string|null`. Sort by UUID client ID using database UUID ordering, not display name.
Cursor is opaque, tied to snapshot, registered caller and entity, and validated server-side;
cursor use cannot select another export. It is not authorization by itself. Pages have no gaps,
overlap or duplicates. Stable page-size selection is persisted by the consumer.

Approved limits: page size 100, maximum 500. Materialized client payloads expire at
`expiresAt = capturedAt + 24 hours`; source time and expiry are fixed on successful creation.
Expiry and idempotency retention are deliberately separate:

- Before expiry, same-key creation retries return the same manifest/snapshot; page reads return
  the original rows. No retry extends expiry or recaptures current data.
- At or after expiry (`now >= expiresAt`), manifest/page reads for a known same-caller/entity export and creation
  retries with its original key return `410`, even if payload cleanup has not run yet. Never
  return `200` with regenerated content under an old key or ID. GETs by a foreign caller still
  return `404`, not an existence/expiry disclosure. Keys are scoped to entity and machine caller;
  an identical key in a different authorized namespace cannot replay the first caller's receipt.
- Retain a compact durable idempotency receipt (entity, machine caller, key, snapshot ID,
  schema/count/capture/expiry metadata) **without an automatic TTL**, after client payloads are
  removed. This receipt contains no client rows or contact facts. Payload cleanup never deletes
  the receipt. Permanent key non-reuse requires retaining that evidence; finite receipt retention
  would allow an old key to become a new capture and is not this proposal. Any future receipt
  purge needs a separately reviewed key-expiry protocol rather than routine cleanup.
- After `410`, the consumer durably abandons the old run and stages a fresh run/key, without
  clearing the live publication. If creation succeeded but its response was lost, the persisted
  original key resolves to the same export or `410`, including after a long restart and cleanup.

Approved receipt rules:

- Retain uniqueness evidence for **every committed creation** for the lifetime of this API's
  database/namespace. Do not introduce a seven-day, thirty-day or export-age-based purge. A key
  that never committed a creation may be used for its first successful capture; a rolled-back
  attempt is not a completed export. Receipt, immutable manifest and materialized capture are
  committed atomically, so response loss cannot leave a successful capture without its receipt.
- The receipt survives expiry, client-payload cleanup, process restart and routine maintenance.
  It is not a credential. Retain only the metadata listed above; never retain exported client
  rows, raw tokens or request/response logs inside a receipt. After expiry the API returns an
  ordinary problem+json `410` indicating a new key/run is required, not retained client counts
  or a download link. Unknown export IDs return `404`; authorization precedes receipt lookup.
- Cleanup may remove expired row payloads only. If receipt lookup/storage is unavailable, fail
  closed with `503`; never interpret a lookup error as an unseen key. A lost `410` response is
  safely retried with the old key and still returns `410`. A lost replacement-capture response
  is retried with the durably recorded replacement key, not yet another new key.

Tradeoff: permanent receipts give predictable replay safety after arbitrarily long consumer
outages with the existing opaque UUID key format. They require an ever-growing metadata index:
one receipt per successful capture (at a 15-minute cadence, roughly 35,040 per year per active
entity/caller, plus replacement captures). Monitor size and lookup latency; do not describe this
as bounded retention. A finite receipt TTL would reduce storage but permit an old UUID to become
a different capture once forgotten. A bounded design would require a separately approved,
server-verifiable key-expiry protocol that rejects old keys even after receipt deletion. That
protocol is outside this contract; no automatic receipt purge or hidden key reuse is allowed.

Unknown or foreign IDs return `404`. Invalid cursor/size returns
`400`; invalid token `401`; unauthorized caller/scope `403`; transient source failure `503`
with `Retry-After`. No partially captured export may become readable. Export creation and local
materialization commit together under repeatable-read isolation, with idempotency uniqueness
scoped to entity and caller. Concurrent same-key creation converges to one completed export.

Materialization is inside Client Management's owned application storage. It does not hold a
database transaction open across page requests. Expiry cleanup must respect in-use reads;
each page checks expiry at request admission, and an admitted read completes with its original
consistent rows even if cleanup races it. Expiry does not permit publishing stale work: Outreach's
one-hour source-age budget is stricter than the source's 24-hour download lifetime. Consumers
abandon expired runs and use new keys. Never expose these routes through public frontend
routing. Use existing problem+json/correlation conventions and do not log page payloads/tokens.

## Approved consumer, restart and publication contract

1. Integrated mode only: one worker across replicas, using a database advisory lock; poll every
   15 minutes with startup catch-up. Demo mode never polls or overwrites its seed data.
2. Persist a run ID, creation idempotency key and phase **before** requesting capture. Persist
   snapshot identity, source time, page size and cursor after validating the manifest. A lost
   creation response retries the same key, not a fresh export.
3. Fetch authenticated pages from the configured Client Management base URL. Stage each page
   and its next cursor atomically in Outreach-owned tables. Unique `(runId, clientId)` keys make
   identical page replay harmless; conflicting duplicate content invalidates the run. Restarts
   recover from committed progress. Never follow a server-supplied absolute URL or HTTP redirect.
4. Validate schema/version/entity/capture identity on every page, UUID ordering, count, required
   values, exact monetary precision and completion. Reject cursor cycles, duplicate IDs,
   inconsistent totals, malformed rows, future capture times and expired/stale exports. An empty
   full export is legitimate only with a valid zero-count manifest and terminal page.
5. Use a separate, bounded HTTP executor: approved connect timeout 500 ms, read timeout 2 seconds,
   three attempts total with 1-second then 2-second backoff plus bounded jitter. Honor bounded
   `Retry-After` on `429`/`503`; retry transport/5xx failures. Refresh an expired machine token
   once on `401`; never turn `403`, invalid content or entity mismatch into permission fallback.
   Capture duration and timeout must be measured against representative data before accepting
   these approved timeout values. An ambiguous creation timeout retains the same key.
6. Publish only after **all** pages validate. Approved initial implementation uses one atomic
   database transaction for live snapshot replacement, engagement/membership refresh, ownership,
   deletion reconciliation and published-generation marker. A crash rolls it all back; a repeated
   publication of the same snapshot is a no-op. Advance freshness only after successful commit.
   A response or staged page alone never refreshes the source clock.
7. Serialize publication with nightly/campaign refresh where necessary and acquire existing
   per-client write locks in deterministic order. Preserve attempts committed while downloading;
   recompute from current local history inside publication. Reads require a consistent generation
   within each request, so multi-query endpoints need an appropriate transaction/isolation
   boundary. Do not expose new ownership with old queue membership partway through publication.
8. Reject publication older than the current generation. If retry/recovery has already consumed
   the one-hour freshness budget, start a fresh capture rather than publishing stale work. Bound
   retries/work and report failure; the next scheduled run can resume or replace the run safely.

Atomic publication is a approved correctness-first design, not a proven scale result. Measure
transaction duration, lock contention and memory with a representative synthetic population.
If the publication cannot fit the configured transaction/latency budgets, stop for review of a
generation-indexed storage approach instead of silently publishing in partially visible batches.

## Reassignment, deletion, closure and freshness

- Reassignment updates the snapshot owner and all derived queue ownership at publication. The
  new agent sees existing history; the previous agent loses client-level reads. Attempts retain
  their original actor/agent and campaign attribution. No history or audit records are moved or
  deleted. Live write authorization continues to fail closed before publication.
- Explicit source `DELETED` rows become retained tombstones. Approved: create a system
  `CLIENT_DELETED` closure only if no closure is already open; remove callbacks/queue work from
  actionable results and refresh all relevant memberships. Preserve prior DNC/admin closures and
  history. Emit only actual new business changes through the existing durable audit outbox.
- A locally known `SYNC` client missing from a **completed validated full** export is treated as
  a retained deleted/missing tombstone, not hard-deleted. Partial exports and upstream failures
  never imply deletion. The same publication transaction performs absence reconciliation.
  A later source reappearance does not silently reopen a deletion or user/admin closure; flag
  the anomaly for reconciliation. Integrated mode must not contain `DEMO_SEED` rows: refuse
  synchronization with a clear diagnostic rather than adopting or erasing a demo database.
- Source `INACTIVE`/`UNVERIFIED` maps as-is; existing eligibility rules decide queue membership.
  No invented `ACCOUNT_CLOSED` closure follows from an empty account set or account status.
- Measure freshness as `now - published.capturedAt`, **not** time of last HTTP request, row
  update or publication. No published generation or age >= one hour returns `503` with
  `Retry-After` for integrated client-data operations; never present a misleading empty queue.
  Approved coverage includes queues, profiles/history, campaign members/counts, client-dependent
  previews/statistics and client writes. Campaign operations follow the explicit matrix below;
  existing count-returning campaign APIs are not exempt just because they edit definitions.
- Keep User Management authorization live even with fresh snapshots. A source outage retains the
  last publication until the cutoff. An already-open browser page cannot revoke information
  previously rendered; future API reads enforce the cutoff. This is not immediate UI erasure.

### Approved stale-data behavior for campaign operations

Use the same published generation and entity throughout an operation. Missing publication or
source age >= one hour is stale; this is independent of export download expiry. Authenticate and
authorize first, enforce entity boundaries, then apply freshness before client-dependent work.

| Existing operation | Freshness requirement and behavior when stale |
| --- | --- |
| Agent campaign list/detail/summary/queue and admin campaign list/detail | Require fresh data: these responses include client/membership counts. Return `503` + `Retry-After`, not stale counts, zero counts or partially populated responses. |
| Preview and campaign statistics | Require fresh data even if no membership is persisted. Return `503` + `Retry-After`; do not evaluate or return population results. |
| Create a draft, including an idempotent replay | Require fresh data: the existing response includes membership counts. Reject before creating a campaign, receipt or event when stale; an already-created campaign is retained but its replay response is also unavailable until fresh. |
| Update any campaign definition | Require fresh data: ACTIVE updates recalculate memberships and all existing update responses include counts. Reject before changing definitions/version, recalculating, evicting caches or emitting events. DRAFT/PAUSED edits are not exceptions. |
| Activate/resume | Require fresh data before the status change and membership recalculation, and before returning counts. Stale means `503` with no committed changes. |
| Pause/end, including same-status no-op requests | Require fresh data because the current response returns membership counts. Reject without status/version changes or events; a no-op must not disclose stale counts. |
| Scheduled/nightly or campaign-triggered membership refresh | Do not evaluate stale published facts or advance any freshness marker. Skip/defer with an observable stale-data outcome and retry after a fresh publication. Sync publication itself evaluates the fully validated fresh candidate atomically. |
| Health and genuinely definition-only operations | May remain available with normal security checks only if they neither return client counts/data nor recalculate memberships. Current campaign controller responses do not qualify; no new definition-only API is approved by this document. |

Approved pause/end rule: reject when there is no published generation or source age
is at least one hour, including same-status retries. Return `503` + `Retry-After` before any
status, version, membership, idempotency or outbox change. Never commit a pause/end and then
return `503` because counts could not be produced. Invalid role/session or foreign entity still
fails its normal security checks first. When data is fresh, preserve existing transition rules;
this rule does not permit an otherwise illegal transition.

Tradeoff: this preserves the existing response shape and guarantees that no successful campaign
operation discloses stale client counts. It also means an administrator **cannot pause or end a
campaign through these endpoints during a stale-data outage**. Existing status remains unchanged;
this rejection does not automatically pause campaigns. Client-dependent reads/writes are already
blocked by the same cutoff, so retained ACTIVE status does not bypass that cutoff. A dependency
outage shorter than one hour still permits pause/end against the last fresh published generation.

Allowing pause/end while stale is a reasonable alternative because those actions reduce campaign
activity and do not require recalculating eligibility. However, the existing endpoints return
counts. Supporting that alternative requires an explicit definition-only response/API or an
approved nullable/unavailable-count representation, frontend changes, and a rule preventing count
loading after commit from making success look like failure. This final proposal does not add
those changes, invent zero counts or serve stale counts. Such an outage-control API needs a
separate contract decision. Show the existing retryable dependency error in the UI, retain the
last confirmed status, and retry only after fresh publication; never show a success notification
for rejected operations.

Enforce this in the service transaction, not just in the controller. Bind checks and client queries
to one consistent generation, coordinate with publication, and recheck source age before commit /
return after a long computation. Crossing the one-hour boundary rolls back all campaign,
membership, version, idempotency and outbox writes; cache eviction runs only for committed valid
changes. Client counts must be built within that same freshness-checked transaction, not fetched
after a mutation commits. A later retry after fresh publication uses normal idempotency/version
rules, without duplicated events. Demo-mode behavior stays unchanged.

Expose the existing profile sync timestamp using **source capture time**, without renaming an
existing response field. Approved new operational metrics: published source age, last success,
run phase/page/client counts and rejected/failed runs, with no PII dimensions. Keep dependency
outages out of liveness; report synchronization separately from process health.

## Verification and staged implementation after approval

| Stage | Changes / required evidence |
| --- | --- |
| A: source | Client Management-owned export migration/repository/API; signed real production token-chain tests proving exact routes, facts scope, foreign entity/ID/cursor denial and legacy caller behavior. PostgreSQL capture tests mutate clients/accounts between page reads and prove stable paging; lost creation response, concurrent same key, expiry and zero clients. |
| B: consumer | Outreach-owned staging/run/generation migration, strict adapter and resumable job. Real PostgreSQL tests for page loss/replay, crash/resume, invalid/missing page, cursor loop, stale export, concurrency and atomic publication rollback. No live changes on an incomplete export. |
| C: rules and access | Real source-to-consumer HTTP contract fixture, exact deposit/type/count aggregates, account-only changes, ownership transfer, deletion/absence, callbacks, preserved conversions/closures/history, freshness at 59:59 and 60:00, no-generation behavior, normal user/session and live write denial. Repeated sync must not duplicate transitions/audit. |
| D: UI regression | Gateway UI with real Client Management and Outreach plus clearly identified local identity stand-ins: assigned synthetic client appears, outcome/history/queue update, reassignment removes reads on publication, outage shows stale-data error after cutoff. Preserve auth/shared-service journeys; no reset of user demos. |

Supported approved fixture: one designated synthetic client created by the real Client Management
API, assigned to a designated test agent with matching User Management ID. Use a generated UUID,
test-only contact values and synthetic identity evidence supported by the existing test harness;
do not invent government ID values or use real people. Approve it through the existing supported
verification flow; create SGD accounts with original deposits `10000.0000` and `2500.5000`, then
soft-delete the second. Expect total `12500.5000` then `10000.0000`; account type/count reflect
the approved count rule. Record any identity stand-ins separately from facts-service verification.

Required account-count cases during implementation: create multiple non-deleted accounts for the
same client/entity with different valid statuses (including `Active` and another status); all
must count. A soft-deleted account must not count, even with status `Active`. Accounts belonging
to another client or legal entity must not count. Exercise the actual source aggregate against
PostgreSQL and the source-to-consumer contract, including a status-only change that leaves the
count unchanged and soft deletion that decreases it. Preserve existing account-status validation,
account deletion and client-deletion-guard regression tests; do not redefine those behaviors.

### Required acceptance cases for this revision

These supplement stages A–D and the confirmed account-count cases above. They must execute as
real service/contract tests during implementation; no acceptance pass is claimed by this draft.

| Concern | Required cases and expected result |
| --- | --- |
| Valid zero deposits | Create a valid SGD `0.0000` account through Client Management; export and consume it. Expect count 1, its type retained, total `0.0000`, band `BELOW_10K`, no automatic closure. Cover multiple zero accounts, zero + positive deposits, no accounts, mixed non-deleted statuses and a deleted zero account. Deleted/foreign-client/foreign-entity accounts never contribute. Missing/negative deposits still reject export without publication. Preserve existing create/deletion validation tests. |
| Configured entity | With a non-`sg` configured test entity, create and replay a campaign; expect exactly that entity in stored campaign, membership evaluation and audit envelope. Missing/blank entity fails integrated startup; manifest/config mismatch rejects capture/publication. Existing foreign/demo rows cause an actionable startup failure, without relabeling or deleting data. Demo still uses its existing seed behavior. |
| Entity isolation | Test foreign campaign IDs on get/update/activate/pause/end/replay: `404`, no mutation/event. Inject foreign campaign/client/membership/history population rows after startup and confirm lists, previews, counts, statistics, queues and refresh never include them, even with the same owner ID. Exercise cached catalog results and fresh User Management role/session checks. Direct service invocation must enforce the boundary as well as HTTP. |
| Export lifetime and receipt cleanup | With a controlled clock, retry before expiry and get the identical manifest/pages; at exact expiry expect `410` for same-key creation and known export GETs. Run payload cleanup, restart the service, advance beyond 24 hours and retry the original key: still `410`, no new export and no changed capture/expiry. Receipt remains; foreign IDs/cursors still reveal nothing. Test concurrent cleanup with an admitted page and same-key creators. |
| Consumer recovery after expiry | Lose a successful creation response, restart after expiry/cleanup, and retry its persisted key. On `410`, persist old-run abandonment and a distinct new run/key before capture. Crash/restart during this transition and prove one recoverable replacement run, no publication of partial/stale rows and no loss of the last published generation. The stricter one-hour age cutoff still rejects an unexpired-but-stale export. |
| Stale campaign operations | Parameterize all matrix operations for no generation, 59:59 source age and exact 60:00. Fresh succeeds subject to normal rules; absent/stale returns `503` + `Retry-After` with no client counts or effects. Include draft create/replay, draft/paused/active edits, activate/resume, pause/end, same-status requests, admin list/detail, preview and statistics. Assert database definition/status/version, memberships, idempotency receipts, outbox and caches remain unchanged on rejection. |
| Boundary crossing and recovery | Advance the clock across 60:00 during ACTIVE editing/activation/count assembly; assert full rollback and no success/audit publication. Race a new snapshot publication with campaign operations and prove one coherent generation. Background refresh defers on stale data and resumes on fresh publication without duplicate transitions/events. UI shows a retryable error with no false success; normal fresh recovery and demo journeys still pass. |

Final pause/end acceptance details:

- With no generation, at exact 60:00 source age, and after the cutoff, test ACTIVE → PAUSED,
  ACTIVE → ENDED, PAUSED → ENDED and same-status PAUSED/ENDED retries. Expect `503` +
  `Retry-After`, no returned counts, unchanged persisted status/version/memberships, no new
  events/receipts, and no cache eviction. Verify via HTTP and direct service tests.
- At 59:59, with Client Management unavailable but a fresh publication, legal pause/end succeeds
  using that publication's counts; it must not require an additional facts download. A long
  count assembly crossing the cutoff rolls back the transition and all side effects.
- After a lost successful pause/end response, retry while stale: expect `503`, retain the
  already-committed status/event, and make no additional change. After a fresh publication,
  the same-status retry returns normal success/counts without duplicating the event. The UI
  must not infer rollback from the temporary inability to confirm the result.
- While stale, another operation cannot act on retained ACTIVE campaign/client data via a
  refresh job, cached catalog or alternate API. After recovery, valid pause/end works normally;
  illegal transitions and unauthorized/foreign callers retain normal denial behavior. Demo
  behavior remains unchanged. No automatic campaign status change occurs at the cutoff.

Final receipt-retention acceptance details:

- Using a controlled clock, test a committed key just before expiry, exactly at expiry, after
  payload cleanup and more than 30 days later across a restart. Expect the same original export
  before expiry, and `410` afterward forever within this namespace; never a new capture, extended
  expiry or retained client facts in the error response. Verify the compact receipt survives
  cleanup and uniqueness still holds for concurrent retries after expiry.
- Test a transaction rollback before capture commit: retry can produce the first successful
  export. Test a committed capture with a lost response: retry replays or returns `410` rather
  than producing another export. Inject receipt lookup/storage failure and expect `503` with no
  new capture, not fallback to a fresh key or an empty receipt set.
- Test the same key under separate authorized entity/caller namespaces without cross-replay;
  foreign manifest/page IDs remain `404`, and invalid tokens/scopes remain denied even for an
  expired known export. Verify payload cleanup removes no receipt and stores no token/client
  payload in the retained receipt.
- Lose the `410` response and retry it; then lose the new-run creation response and restart.
  Durable run/key transitions must converge to a single replacement export while preserving
  the last publication. No old-key reuse, repeated replacement-run creation or partial publish.

## Rollout dependencies for the infrastructure teammate

No infrastructure edits are approved in this checkpoint. After implementation, augment the
existing infrastructure requirements with exact bound application settings; do not treat draft
configuration names as shipped environment variables.

Approved new permission: add `client-management/outreach-facts.read` to the **dedicated** Outreach
machine client only, then obtain fresh machine tokens. Keep checkpoint 1 scopes and both optional
client-ID registrations. Human clients do not need the facts scope. No new credentials or account
service URL is needed. New routes must remain internal and use the existing configured Client
Management URL; the infrastructure owner still needs to settle private HTTP versus HTTPS.

Order: source migration and compatible source replicas; consumer migration and compatible read
freshness enforcement; permission/config rollout; enable worker; verify a successful initial
publication before opening client workflows. Disabling the worker does not disable freshness
checks. If configuration is missing, client-data operations stay unavailable rather than using
demo facts. Existing checkpoint 1 audit migration/receiver/old-dispatcher cautions still apply.
Keep the previous publication on consumer rollback; do not roll back to a reader without stale
access enforcement as a normal recovery action.

## Approval and remaining external decision

The user approved the routes/scope, page limits, receipt/expiry rules, retries, atomic publication,
account field widening, entity isolation, deletion handling and stale-operation matrix in this
contract. Future departures need review, especially any bounded receipt purge or stale pause/end
exception. The infrastructure owner still needs to confirm supported transport to private service
endpoints; this approval does not change URL validation or infrastructure.

ADR 0002 and step 21 now record this approved replacement for the former incremental/two-service
mechanism: consistent full captures every 15 minutes and a one-hour read cutoff. Their updated
implementation-status notes distinguish source work from pending consumer work.
