# ADR 0001: Fail-closed authorization on every outreach request

Status: Accepted, 2026-10-13; amended 2026-11-02 for history reads ([ADR 0006](0006-per-request-client-access.md))

## Context

Every outreach endpoint exposes client-level data or changes contact state. The shared security model ([User Management contract](../../user-management/api.md), "Boundaries") requires a fresh User Management decision per request and forbids caching positive answers. User Management is therefore a hard runtime dependency on every request (QA-A1, QA-S1).

## Decision

The service validates the Cognito access token locally, then calls `POST /internal/v1/authorization-checks` with a machine token, a 250 ms read timeout and a circuit breaker. A timeout, error or open circuit returns `503` with `Retry-After` and never grants access. Reading a client's history needs a fresh Client Management `READ_OUTREACH_HISTORY` decision, and recording an attempt a `RECORD_OUTREACH` decision, under the same fail-closed policy. Readiness does not include User Management, so an outage gives fast `503`s instead of every replica being drained at once.

## Consequences

Security is chosen over availability: a User Management outage stops all outreach API traffic. Agents see a clear, quick error rather than hanging requests. Retries are safe because writes are idempotent. Availability of outreach is bounded by User Management's availability, and for a client's history and writes by Client Management's.
