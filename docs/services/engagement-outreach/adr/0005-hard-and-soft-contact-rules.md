# ADR 0005: Hard block for Closed clients, acknowledged overrides for other rules, no replay for backdated logs

Status: Accepted, 2026-10-13; amended 2026-11-02 when the client snapshot and campaigns were removed ([ADR 0006](0006-per-request-client-access.md))

## Context

An outbound attempt can break a contact rule. Refusing to record a call that already happened hides a compliance event. But contacting a deceased or opted-out client must never be treated as routine. Replaying the rules at a past moment for backdated logs added significant complexity for little benefit.

## Decision

- **Hard block (`422`, never overridable):** an outbound attempt on a client whose closure took effect at or before `occurredAt` (`CLOSED`). Inbound attempts are never blocked. Whether the caller may record outreach for the client at all is Client Management's decision, asked before the rules run.
- **Soft violations (`409`):** a pending callback (`CALLBACK_PENDING`), the not-interested cooldown (`COOLDOWN`), the rolling limit (`ROLLING_LIMIT`) and the daily limit (`DAILY_LIMIT`). The agent may resend with `acknowledgedViolations`; the attempt is stored with `rule_override_codes` and an extra audit event.
- **Removed 2026-11-02:** the hard block for a client not active and verified, the unreachable, channel-suppression and campaign rules. They needed the client snapshot or campaigns. Earlier attempts keep the codes they were recorded with.
- **Backdating:** rules are always checked against the current state. Attempts dated more than 24 h in the past skip the limit checks, but are still flagged as backdated in the record and the audit trail.

## Consequences

"No recorded outbound contact after closure" becomes an enforced invariant, not just a monitored KPI. Agents can still record genuine pre-closure calls and real limit breaches truthfully. Late logging is visible in audits without blocking it. A limit breach committed days ago and logged late isn't flagged as a violation, only as backdated: an accepted gap.
