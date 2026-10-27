# Shared audit operations

User Management owns the shared audit store and authenticated audit-ingestion API. Client Management and other business services send audit intent through their existing integration, rather than bypassing that owner. Administrators use the audit log UI subject to current authorization.

## Delivery and failure handling

Business changes must durably capture their audit intent. Operational logs are not a replacement. For services using an outbox, distinguish immutable event content from mutable delivery/retry state. Retry through the existing dispatcher/redrive controls and preserve event identity to avoid duplicate business actions.

When investigating missing audit records, trace the business action, local persisted intent, dispatcher result, receiving API and final store. Check machine identity/scopes, configured audit source, encryption configuration and destination availability. A successful HTTP business response or local fake receiver alone does not prove final shared-store delivery.

Use sanitized identifiers/correlation information; never publish bearer tokens, encrypted envelopes, document content or customer data. Do not delete event history, reset keys or replay business mutations as a delivery repair.

## References

- [User Management API contract](../../../services/user-management/openapi/user-management-v1.yaml)
- [Scope maintenance tool](../../../scripts/grant-shared-audit-scopes.sh): review its changes and obtain infrastructure approval before execution.
