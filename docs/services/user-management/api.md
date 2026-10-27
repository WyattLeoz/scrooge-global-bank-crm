# User Management API

The human API covers current profile/security, invitations, account lifecycle, password reset, email changes, MFA recovery and promotion handover. Promotion from Agent to Admin hands clients to other Agents first. Root is bootstrapped rather than created through a public role selector.

Internal authorization checks evaluate the current caller/session, rather than trusting stale role claims. The internal audit-ingestion API authenticates its machine caller and validates its permitted source/actions. The frontend must not call internal machine endpoints.

Canonical human and machine payloads are defined by the [OpenAPI contract](../../../services/user-management/openapi/user-management-v1.yaml). Internal endpoints are for authenticated service callers, not direct browser use.
