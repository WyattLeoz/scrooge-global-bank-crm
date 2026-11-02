# User Management API

The human API covers current profile/security, invitations, account lifecycle, password reset, email changes, MFA recovery and promotion handover. Promotion from Agent to Admin hands clients to other Agents first. Root is bootstrapped rather than created through a public role selector.

`POST /api/v1/me/session/page-hidden` is the browser's best-effort report that the page holding a session went away. It returns 204 whether or not anything was marked, needs no `Idempotency-Key`, bypasses the entry authorization check (so it never establishes or extends a session) and is not activity. It marks a valid session only; any later request on the session clears the mark. See [session ends](audit.md#session-ends) for how the mark is used and what it does not guarantee.

Audit reads return a `reasonCode` for User Management's own `LOGIN_FAILED` and `SESSION_ENDED` events; see [failed sign-ins](audit.md#failed-sign-ins).

Internal authorization checks evaluate the current caller/session, rather than trusting stale role claims. Each calling service has its own Cognito machine client: Client Management, Outreach, Smart Case Desk (`case-service`) and the Ask the Lake agent (`lake-agent`); the last three are optional settings (`COGNITO_*_CLIENT_ID`), and an unset one is not admitted. The case service and the lake agent may only ask for authorization checks, never write audit or use `/api/**`. The internal audit-ingestion API authenticates its machine caller and validates its permitted source/actions. The frontend must not call internal machine endpoints.

Canonical human and machine payloads are defined by the [OpenAPI contract](../../../services/user-management/openapi/user-management-v1.yaml). Internal endpoints are for authenticated service callers, not direct browser use.
