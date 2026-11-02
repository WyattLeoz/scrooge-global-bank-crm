# Engagement & Outreach: architecture decision records

Decisions behind the service. The original [build spec](../history/spec.md) is kept as history.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-fail-closed-authorization.md) | Fail-closed authorization on every request | Accepted, amended |
| [0002](0002-local-client-snapshot.md) | Local client snapshot; snapshot ownership for reads | Superseded by 0006 |
| [0003](0003-derived-engagement-state.md) | Engagement state derived from facts | Superseded |
| [0004](0004-rules-based-priority-score.md) | Rules-based priority score instead of a model | Superseded |
| [0005](0005-hard-and-soft-contact-rules.md) | Hard block for Closed; acknowledged overrides; no replay for backdated logs | Accepted, amended |
| [0006](0006-per-request-client-access.md) | No copy of client facts; Client Management decides access per request | Accepted |
