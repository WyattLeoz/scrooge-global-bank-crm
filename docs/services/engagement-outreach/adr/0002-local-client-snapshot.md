# ADR 0002: Consistent client snapshots and ownership for reads

Status: Superseded, 2026-11-02, by [ADR 0006](0006-per-request-client-access.md). Accepted 2026-10-13; revised and approved by the user, 2026-10-21.

> The snapshot existed for campaign targeting, which left the app in #131 and the service with ADR 0006.
> Outreach keeps no client facts now. The rest of this record describes the earlier design.

## Context

Ranked lists cover many clients per agent. Current Client Management owns clients, accounts and
transactions; Outreach may not read its database. Public human APIs do not provide an immutable,
consistent cross-page export. The user approved the final [checkpoint 2 contract](../history/checkpoint-2-contract.md),
including stale rejection of pause/end and permanent compact export-key receipts.

## Decision

- Keep only minimal client rules/ownership facts in Outreach: name, DOB, relationship start,
  lifecycle, verification, owner and account aggregates. No NRIC or contact details. Demo seed
  remains separate; integrated mode never adopts or resets a demo database.
- Client Management captures its own facts under repeatable-read isolation into immutable,
  paginated exports. A dedicated registered Outreach machine, exact routes and
  `client-management/outreach-facts.read` permission are required. The same configured legal
  entity scopes clients, accounts, campaigns, counts, membership evaluation and audit.
- Poll consistent **full captures every 15 minutes**, with startup recovery and atomic publication
  only after complete validation/derived-state refresh. This replaces incremental `updatedSince`
  polling plus a nightly reconciliation pass. Never infer deletion from partial/failed exports.
- `activeAccountCount` counts matching client/entity accounts with `deleted_at IS NULL`, regardless
  of account status. Types preserve non-deleted source values; deposit sum uses original deposits
  of non-deleted SGD accounts, including valid zero deposits. No FX or current-balance substitution.
- Reads use published snapshot ownership; client writes re-confirm current Client Management
  ownership and every human request retains live User Management/session authorization.
- Missing publication or source capture age >= one hour fails closed for integrated client-data
  operations. Campaign actions that recalculate memberships **or return client counts**, including
  existing pause/end and same-status responses, reject stale data with `503` and no new effects.
  Do not commit a status change then fail while constructing its count response.
- Export payloads expire exactly 24 hours after capture. Their compact, entity/caller/key-scoped
  idempotency receipts have no TTL. A committed expired key always returns `410`, including after
  cleanup/restart; it never creates new content. A replacement run persists a new key first.
  Cleanup removes only expired payloads. Receipt storage failure fails closed.

## Consequences and limits

A reassigned/deleted client can remain readable by the former owner until the next successful
publication: normally up to the 15-minute interval **plus capture, transfer, refresh and publication
time**. Failures can extend read access until the one-hour cutoff from published source capture;
client writes recheck ownership immediately. Already-rendered browser data cannot be erased.

Pause/end remain unavailable through their current count-returning endpoints once stale. An API
that allows outage control without counts would require a separately reviewed contract. Permanent
receipts trade growing compact metadata storage for replay safety with opaque UUID keys; no routine
purge may erase that guarantee. Neither decision is infrastructure or live Cognito acceptance.

## Implementation status

Stage A source implementation was approved by the user. Stage B implements the dedicated facts
consumer, committed request keys/page checkpoints, source expiry recovery and atomic publication;
see [Stage B review evidence](../history/verification.md). It preserves original source
capture time as the freshness timestamp and rejects partial, foreign, malformed and stale exports.

Stage B was approved by the user. Stage C implements configured campaign entities, scoped population
queries, coherent service transactions and one-hour freshness enforcement including pause/end.
See [Stage C review evidence](../history/verification.md). The `@PublishedOperation` service
boundary uses repeatable-read transactions with a shared generation lock; publication takes the
exclusive lock. Source age is checked before work, after response/count assembly and before commit.
Nested refresh inside publication evaluates only its validated candidate in a publisher-owned scope.

Integrated campaign catalog reads bypass the process cache inside these transactions, avoiding
another generation/replica's cached definitions. Demo retains its cache behavior. Cache invalidation
for integrated mutations occurs after successful commit. Existing campaign IDs/history remain;
entity-scoped creation keys also recognize legacy same-entity IDs for backward-compatible replay.

The worker remains off by default (`CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED=false`). Bounded local
browser integration is approved; see [verification](../history/verification.md). Private HTTP compatibility
still needs the infrastructure owner's decision. Local signed-token fixtures do not establish live
Cognito/shared-environment acceptance; follow the infrastructure handoff before deployment.
