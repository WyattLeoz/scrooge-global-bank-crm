# ADR 0001: Machine-token service calls and authority boundaries

Status: Accepted, 2026-09-20

## Context

Account Management previously forwarded a human bearer token to a Client endpoint that does not exist. Client Management already defines machine-authenticated eligibility and lifecycle-reservation operations, while User Management defines the authoritative current-session check.

## Decision

Account validates the human JWT locally, then calls User Management and Client Management with distinct OAuth client-credentials registrations. User Management owns current CRM user/session/role/status authority. Client Management owns client existence, legal entity, ownership, lifecycle, eligibility, and reservation state. Account owns bank-account persistence and its local audit and coordination outboxes.

No caller-provided actor ID or role is trusted. The authoritative CRM user UUID returned by User Management is sent to Client Management. Human bearer tokens do not cross either boundary.

## Consequences

Each protected request has two fail-closed authorization layers: local JWT/scope validation and a fresh User decision, followed by Client authorization where client state matters. Creation coordinates with a timed Client reservation and records its commit intent durably in the Account transaction.

Transaction Management remains an exception because its provider contract and machine scope are absent. Client Management's reciprocal Account-summary dependency is implemented from the existing consumer contract using a dedicated machine scope and zero-PII count response.
