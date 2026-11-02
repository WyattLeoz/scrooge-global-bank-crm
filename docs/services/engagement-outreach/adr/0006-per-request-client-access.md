# ADR 0006: No copy of client facts; Client Management decides access per request

Status: Accepted, 2026-11-02

## Context

Outreach kept a published copy of Client Management's client and account facts (ADR 0002) so it
could target campaigns, derive engagement states and score priority. Campaigns and check-in
workflows left the app in #131. What remains in use is recording contacts, booking callbacks, a
queue of due callbacks and a client's contact history. None of these needs client facts, but the
copy still cost a 15-minute sync, freshness failures, an export contract and a maintenance seed.

## Decision

- Outreach keeps no client facts. Its rows (attempts, callbacks, closures) name clients by id.
- Before reading a client's history Outreach asks Client Management
  `POST /internal/v1/client-access-decisions` with `READ_OUTREACH_HISTORY`, and before recording an
  attempt with `RECORD_OUTREACH`, for the calling Agent in the configured legal entity. A refusal
  is `404 client-not-found`; no answer, a timeout or an answer that does not echo the request is
  `503` and nothing is read or written (ADR 0001).
- The queue and the home-page counts read only the Agent's own rows and never call Client
  Management.
- The contact rules use only Outreach's rows (ADR 0005). A per-client advisory lock serializes
  writes for one client.
- Rows carry the legal entity. V8 fills it in for existing rows from the snapshot; rows the
  previous release writes during a rollout have none and count as the configured entity until a
  later release backfills them and makes the column required.
- Campaigns, memberships, engagement states, priority scoring, the nightly job, snapshot sync,
  check-in workflows and the development seed command are removed. Their tables stay until a later
  release drops them (V8 only drops their foreign keys to the snapshot).

## Consequences

Access follows Client Management immediately: a reassigned or deleted client is refused on the
next request instead of after the next sync. History reads and writes depend on Client
Management's availability; the queue does not. The queue names clients by id only, so names come from
Client Management, not from Outreach. Demo mode stands in for Client Management with the seed's
client owners.
