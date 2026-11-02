# ADR 0003: Engagement state is derived from facts, not mutated by events

Status: Superseded, 2026-11-02. Engagement states were removed with the client snapshot and campaigns ([ADR 0006](0006-per-request-client-access.md)).

## Context

The original frontend mock updated state with per-outcome counters (failed contacts +1, state = Active). Agents can now log attempts up to 30 days late, the seed loads history in bulk, and the nightly job ages clients. Counters give different answers depending on arrival order, and the mock already had a client whose state contradicted her own history.

## Decision

`EngagementCalculator` is a pure function of (closure record, bounded aggregate facts about attempts, snapshot, now, thresholds). Its output is cached in `engagement_state` and recomputed on every write for that client, nightly for everyone, and after sync changes. A transition row is written whenever the cached state changes. Closures are the only non-derived input.

## Consequences

Backdated logs, seed loading and ageing always agree. Inputs come from indexed `MAX`/`COUNT` queries, so the cost doesn't grow with a client's history. Transitions are recorded when observed, never back-dated, so the timeline shows when the system noticed a change. Rules are easy to test as table-driven pure functions.
