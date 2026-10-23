# ADR 0005: Hard block for Closed clients, acknowledged overrides for other rules, no replay for backdated logs

Status: Accepted, 2026-10-13

## Context

An outbound attempt can break a contact rule. Refusing to record a call that already happened hides a compliance event. But contacting a deceased or opted-out client must never be treated as routine. Replaying the rules at a past moment for backdated logs added significant complexity for little benefit.

## Decision

- **Hard blocks (`422`, never overridable):** an outbound attempt on a client whose closure took effect at or before `occurredAt`, or a client not active and verified in Client Management. Inbound attempts are never blocked.
- **Soft violations (`409`):** contact limits, cooldown, campaign cap, pending callback and channel suppression. The agent may resend with `acknowledgedViolations`; the attempt is stored with `rule_override_codes` and an extra audit event.
- **Backdating:** rules are always checked against the current state. Attempts dated more than 24 h in the past skip the limit checks, but are still flagged as backdated in the record and the audit trail.

## Consequences

"No recorded outbound contact after closure" becomes an enforced invariant, not just a monitored KPI. Agents can still record genuine pre-closure calls and real limit breaches truthfully. Late logging is visible in audits without blocking it. A limit breach committed days ago and logged late isn't flagged as a violation, only as backdated: an accepted gap.
