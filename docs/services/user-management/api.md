# User Management API

The human API covers current profile/security, invitations, account lifecycle, password reset, email changes, MFA recovery and promotion handover. Promotion from Agent to Admin hands clients to other Agents first. Root is bootstrapped rather than created through a public role selector.

## Brief operations and their endpoints

The brief names operations without a version prefix; every path here starts with `/api/v1/`.

| Brief operation | Endpoint |
| --- | --- |
| Create user | `POST /api/v1/users`. It invites the user, who sets a password and an authenticator app at first sign-in; `POST /api/v1/me/onboarding-completions` then activates the account. |
| Update user | `PATCH /api/v1/users/{userId}` (first and last name). Role changes are `POST /api/v1/users/{userId}/promotion-transitions` (Agent to Admin, after handing over clients) and `POST /api/v1/users/{userId}/demotions` (Root only). An Admin changes a user's email with `POST /api/v1/users/{userId}/email-change-requests`. |
| Disable user | `POST /api/v1/users/{userId}/disable`, undone by `/enable`. `DELETE /api/v1/users/{userId}` is the irreversible soft delete. Neither applies to a Root Admin. |
| Reset password | `POST /api/v1/users/{userId}/password-resets` (an Admin starts it), `POST /api/v1/password-reset-requests` and `/password-reset-completions` (a forgotten password), and `POST /api/v1/me/password-changes` (a signed-in user). Cognito sends the code and stores the password. |
| Authenticate user | No CRM endpoint. The browser calls Cognito `InitiateAuth` with `USER_PASSWORD_AUTH`, then answers the `SOFTWARE_TOKEN_MFA` challenge with `RespondToAuthChallenge`. Its first protected request, `GET /api/v1/me`, opens the CRM session and records `LOGIN_SUCCEEDED`. `POST /api/v1/me/logout` ends the session. |
| Audit log | `GET /api/v1/audit-events` and `GET /api/v1/audit-events/{eventId}`, Admins only. |

**OAuth 2.0.** Cognito issues OAuth 2.0 access tokens, and every service validates them on every request: only access tokens from the CRM's known app clients are accepted. Staff sign in with Cognito's `USER_PASSWORD_AUTH` flow, which is a Cognito API call rather than an OAuth 2.0 grant; the tokens it returns are the same OAuth 2.0 access tokens. Services call each other with tokens from the OAuth 2.0 `client_credentials` grant, limited by scopes.

`POST /api/v1/me/session/page-hidden` is the browser's best-effort report that the page holding a session went away. It returns 204 whether or not anything was marked, needs no `Idempotency-Key`, bypasses the entry authorization check (so it never establishes or extends a session) and is not activity. It marks a valid session only; any later request on the session clears the mark. See [session ends](audit.md#session-ends) for how the mark is used and what it does not guarantee.

Audit reads return a `reasonCode` for User Management's own `LOGIN_FAILED` and `SESSION_ENDED` events; see [failed sign-ins](audit.md#failed-sign-ins).

Internal authorization checks evaluate the current caller/session, rather than trusting stale role claims. Each calling service has its own Cognito machine client: Client Management, Outreach, Smart Case Desk (`case-service`) and the Ask the Lake agent (`lake-agent`); the last three are optional settings (`COGNITO_*_CLIENT_ID`), and an unset one is not admitted. The case service and the lake agent may only ask for authorization checks, never write audit or use `/api/**`. The internal audit-ingestion API authenticates its machine caller and validates its permitted source/actions. The frontend must not call internal machine endpoints.

Canonical human and machine payloads are defined by the [OpenAPI contract](../../../services/user-management/openapi/user-management-v1.yaml). Internal endpoints are for authenticated service callers, not direct browser use.
