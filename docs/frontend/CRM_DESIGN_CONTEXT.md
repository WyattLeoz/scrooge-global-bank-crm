# Scrooge CRM — Complete Product and UI Design Context

Use this document as the source context for designing the Scrooge CRM frontend. It describes the current codebase and versioned API contracts. Do not invent banking capabilities, permissions, workflows, or dashboard data that are not listed here.

## 1. Product summary

Scrooge CRM is an internal bank operations system for managing:

- CRM staff identities, roles, sessions, onboarding, credentials, and lifecycle.
- Bank client profiles, manual client verification, contact details, and client activity.
- Bank account records linked to eligible clients.
- Immutable, sanitized audit history across all three services.

It is not a customer-facing online bank. It does not implement payments, transfers, transaction entry, balances, statements, cards, lending, a financial ledger, or KYC document upload. An account's `initialDeposit` is recorded opening data; creating an account does not move money.

The deployment represented by the code is Singapore-specific and legal-entity-scoped. Client data is isolated by legal entity and ownership.

## 2. Chosen visual direction

The selected direction is **Design B: Precision Ledger**.

Visual characteristics:

- White data surfaces on a very light gray/green background.
- Dark forest-green brand and navigation accents.
- Compact rectangular geometry with restrained corner radii, typically 4–6 px.
- Persistent left sidebar on desktop and a compact top header.
- Table-first layouts for high-volume operational work.
- Subtle borders instead of heavy shadows.
- Clear status labels with text and a small indicator; never communicate state by color alone.
- Professional, calm, trustworthy, and operational. Avoid decorative banking imagery, gradients, glass effects, oversized KPI cards, and crowded dashboards.

Three related variants remain under consideration:

1. **Registry command:** table-first client directory with filters, paging, and summary totals.
2. **Client workbench:** persistent client list beside a selected client record.
3. **Daily operations:** action queue followed by recent records and activity. The current backend does not provide a unified action-queue API, so this requires derived frontend rules or a future backend endpoint.

## 3. System architecture

The repository is a Java 25 / Spring Boot microservice system with three independently deployed services:

| Service | Responsibility | Main persistence |
|---|---|---|
| User Management | CRM users, roles, sessions, onboarding, credential workflows, current-state authorization, and shared audit read store | PostgreSQL plus DynamoDB for shared audit records; Cognito for identity |
| Client Management | Agent-owned client profiles, verification, lifecycle, client activity, eligibility, and client-scoped access decisions | PostgreSQL |
| Account Management | Bank-account records, guarded creation/read/list/deletion, and account audit delivery | PostgreSQL |

The shared frontend uses only public `/api/v1/...` endpoints. `/internal/v1/...` endpoints are service-to-service contracts and must never appear as direct user actions or browser calls.

Production topology expects a frontend server or gateway inside the same VPC as backend services. User browsers must not directly call the private Client Management service. The UI should therefore assume a gateway/BFF that routes public API calls and handles environment-specific service base URLs.

## 4. Identity, roles, and visibility

Each CRM user has exactly one role:

- `AGENT`
- `ADMIN`
- `ROOT_ADMIN`

Roles are exclusive. An administrator is not also an agent.

### Agent

An Agent performs client and account work.

- May read and edit their own user name and profile.
- May change their own password and log out.
- May create, search, read, update, verify, and soft-delete only clients owned by that agent and legal entity.
- May create, read, list, and delete account records only for accessible clients owned by that agent.
- Cannot list or manage other CRM users.
- Cannot read the administrator audit directory.

### Admin

An Admin manages Agents and governance functions.

- May list non-deleted users, including disabled users.
- May view Agent profiles.
- May invite Agents.
- May update Agent names.
- May resend pending Agent invitations.
- May initiate Agent password reset and MFA recovery.
- May initiate Agent email changes.
- May disable, enable, and irreversibly soft-delete Agents.
- May read the sanitized audit event directory.
- Cannot manage another Admin, manage Root Admin, promote users, or perform client/account operations.
- Cannot disable, delete, reset, or recover themselves through administrative routes.

### Root Admin

There is at most one Root Admin, created only by a bootstrap process. It cannot be created, promoted to, demoted from, disabled, or deleted through the API.

- Has all Admin governance access.
- May invite non-root Admins and Agents.
- May manage non-root Admins and Agents.
- Is the only role allowed to start, complete, or cancel Agent-to-Admin promotion transitions.
- May change its own email through the fresh-authentication workflow.
- Cannot perform Agent client/account work because the Client Management API requires the current role to be exactly `AGENT`.

### Navigation by role

Agent navigation should expose:

- Overview or recent work
- Clients
- Client detail and activity
- Accounts within client context
- My profile
- Security/password
- Log out

Admin navigation should expose:

- Team directory
- User detail and lifecycle actions
- Invitations
- Audit events
- My profile
- Security/password
- Log out

Root Admin navigation should add:

- Admin creation
- Agent-to-Admin promotion transitions
- Root-appropriate email change

Do not show inaccessible sections as active controls. If the product wants users to understand unavailable capabilities, show a clear permission explanation instead of a dead control.

## 5. User and session lifecycle

User account states:

- `PENDING`: invited but password setup and verified TOTP enrollment are incomplete.
- `ACTIVE`: the only state permitted to access protected CRM functionality.
- `DISABLED`: access withdrawn; may be re-enabled.
- `DELETED`: terminal soft-deleted state; cannot be restored, re-enabled, or recreated against the same identity/email reservation.

Only non-deleted users appear in the normal user directory. Disabled users remain visible.

### Session rules

- Inactivity timeout: 30 minutes.
- Absolute session lifetime: 8 hours from initial authentication.
- The earliest deadline wins.
- The server is authoritative. A browser countdown is informational only.
- Only a qualifying, user-initiated request may advance the inactivity deadline.
- Background polling and token refresh must not extend the session.
- Logout terminates only the current `origin_jti` session family.
- Disabling or deleting a user terminates every session for that user.
- Re-enabling a user does not restore old sessions; the user must sign in again with password and TOTP.

On HTTP `401` with `SESSION_INVALID`, the UI must clear protected state and return to sign-in with an explanation. On `403`, keep the session and show that the action is not permitted.

## 6. User Management pages and actions

### Sign-in and onboarding

Authentication is backed by Amazon Cognito. The frontend must support Cognito-driven password and TOTP challenge flows.

After a pending user completes new-password setup and verified TOTP enrollment, call:

- `POST /api/v1/me/onboarding-completions`
- Requires `Idempotency-Key`.
- No user ID or request body is accepted; the authenticated token identifies the user.
- Can fail when onboarding is incomplete or Cognito is unavailable.

### My profile

- `GET /api/v1/me`: read current profile.
- `PATCH /api/v1/me`: update only `firstName` and `lastName`; requires `Idempotency-Key`.
- `POST /api/v1/me/logout`: end current session family; requires `Idempotency-Key`.

User response fields:

- `id`
- `firstName`
- `lastName`
- `email`
- `role`
- `status`
- `createdAt`
- `onboardingCompletedAt`, null while pending

### Team directory

- `GET /api/v1/users?page=0&size=20`
- Admin and Root Admin only.
- Page size is 1–100.
- Response: `items`, `page`, `size`, `totalItems`.
- The API currently has no search, role filter, or status filter parameters. A design may include client-side filtering for a loaded page, but must not imply server-side filtering unless the API is extended.

### Invite user

- `POST /api/v1/users`
- Requires `Idempotency-Key`.
- Returns `202 Accepted` with `commandId` and `status`.
- Fields: `firstName`, `lastName`, `email`, `role`.
- Assignable roles are `AGENT` and `ADMIN`; only Root Admin may create an Admin.
- Root Admin is never assignable.
- The UI must describe this as an accepted asynchronous command, not immediate completion.

### User detail and lifecycle

- `GET /api/v1/users/{userId}`
- `PATCH /api/v1/users/{userId}` with first and last name only; requires `Idempotency-Key`.
- `POST /api/v1/users/{userId}/invitation-resends`; pending users only; requires `Idempotency-Key`.
- `POST /api/v1/users/{userId}/disable`; requires `Idempotency-Key`.
- `POST /api/v1/users/{userId}/enable`; requires `Idempotency-Key`.
- `DELETE /api/v1/users/{userId}`; irreversible soft deletion; requires `Idempotency-Key`.
- `POST /api/v1/users/{userId}/password-resets`; requires `Idempotency-Key`.
- `POST /api/v1/users/{userId}/mfa-recoveries`; body is `{identityVerified: true}`; requires `Idempotency-Key`; returns a server-generated `recoveryReference`.

Destructive and session-ending actions must explain their effect before submission. User deletion is terminal, retains audit attribution and the email reservation, ends sessions, and disables rather than deletes the external identity-provider profile.

### Agent-to-Admin promotion

Root Admin only:

- `POST /api/v1/users/{userId}/promotion-transitions`
- `POST /api/v1/users/{userId}/promotion-transitions/{transitionId}/complete`
- `DELETE /api/v1/users/{userId}/promotion-transitions/{transitionId}`

Promotion is a handover workflow rather than a direct role edit. Completion is allowed only after Client Management reports zero client assignments. The UI needs an in-progress state, a transition ID, completion action, cancellation action, and conflict handling if assignments remain.

### Email change

- Administrator starts: `POST /api/v1/users/{userId}/email-change-requests` with `email`; requires `Idempotency-Key`.
- Response contains `requestId`, `status`, and `expiresAt`.
- Target user verifies possession: `POST /api/v1/users/{userId}/email-change-requests/{requestId}/verifications` with `code`.
- Verification codes are single-use and expiring.

### Password change and reset

Authenticated self-service password change:

- `POST /api/v1/me/password-changes` with `newPassword` after fresh Cognito password-and-TOTP authentication.
- `POST /api/v1/me/credential-transition-completions` after a newer authentication settles the transition.

Anonymous forgot-password flow:

- `POST /api/v1/password-reset-requests` with `email`.
- Always present a non-enumerating result; do not reveal whether an email exists.
- `POST /api/v1/password-reset-completions` with `email`, `code`, and `newPassword`.

MFA recovery completion:

- `POST /api/v1/me/mfa-recovery-completions` after newer verified authentication.

## 7. Client Management domain and pages

Only active Agents use Client Management. Every public request performs a live current-state authorization check against User Management. Access requires:

- A valid Cognito access token, never an ID token.
- Active session.
- Current CRM account status `ACTIVE`.
- Current role exactly `AGENT`.
- Matching legal entity.
- For record access, the client must belong to the requesting Agent.

### Client state

Lifecycle:

- `INACTIVE`
- `ACTIVE`
- `DELETED`

Verification:

- `UNVERIFIED`
- `APPROVED`

Creating a client produces an Agent-owned client record. Manual verification approves onboarding and activates the profile. Soft-deleted clients are hidden and cannot be queried through the public list.

### Client fields

Client response fields:

- `clientId`
- `legalEntityId`
- `owningAgentId`
- `firstName`
- `lastName`
- `dateOfBirth`
- `gender`
- `email`
- `phoneNumber`
- `address`
- `city`
- `state`
- `country`
- `postalCode`
- `lifecycle`
- `verificationStatus`
- `recordVersion`
- `createdAt`
- `updatedAt`

Create and edit validation:

- First and last name: required, 2–50 characters.
- Date of birth: required, in the past, age 18–100.
- Gender values displayed by the API: Male, Female, Non-binary, Prefer not to say.
- Email: required, normalized, unique within legal-entity scope.
- Phone: required, canonical country-code form, unique within legal-entity scope.
- Address: required, 5–100 characters.
- City: required, 2–50 characters.
- State: required and must be Singapore for this deployment.
- Country: required and must be Singapore for this deployment.
- Postal code: exactly six digits in Singapore.

### Client registry

- `GET /api/v1/clients`
- Query: `search`, `lifecycle`, `verificationStatus`, `page`, `size`.
- `search` is a case-insensitive substring across name, email, or phone; maximum 100 characters.
- Allowed lifecycle filters: `INACTIVE`, `ACTIVE`. `DELETED` is explicitly forbidden.
- Allowed verification filters: `UNVERIFIED`, `APPROVED`.
- Page size: 1–100; default 20.
- Sort order: newest `createdAt` first, then `clientId` ascending.
- Response: `items` plus page metadata with `page`, `size`, `totalElements`, `totalPages`, `hasNext`, and `hasPrevious`.

### Create client

- `POST /api/v1/clients`
- Returns `201` with the complete client record.
- The record is assigned to the current Agent and legal entity; ownership is never selected in the form.
- Conflicts can occur for duplicate normalized email or phone.

### Client detail

- `GET /api/v1/clients/{clientId}`
- The detail page should show profile, verification, lifecycle, record version, timestamps, linked accounts, and activity.
- A `404` can intentionally cover not found, another owner/entity, or soft-deleted state. Do not reveal which protected case occurred.

### Edit client

- `PUT /api/v1/clients/{clientId}`
- Sends the full editable profile plus one version alias: `recordVersion`, `expectedVersion`, or `profileVersion`.
- Use `recordVersion` from the last read.
- The service uses optimistic concurrency. On `stale-version`, explain that another request changed the profile and offer reload/review; do not silently overwrite.
- Verification approval is preserved by ordinary profile edits.
- A normalized no-op update may return success without changing data.

### Verify client

- `POST /api/v1/clients/{clientId}/verify`
- Body contains `profileVersion` or `expectedVersion`.
- Successful manual verification changes the profile to approved/active and records audit and email-notification intent.
- Require a confirmation that the Agent has reviewed the client details.

### Client activity

- `GET /api/v1/clients/{clientId}/activity?page=0&size=20`
- Page size: 1–100.
- Safe activity fields: `eventId`, `clientId`, `actorId`, `action`, `outcome`, `description`, `occurredAt`, `correlationId`.
- Actions are `CREATE`, `READ`, `UPDATE`, `VERIFY`, and `DELETE`.
- Descriptions are sanitized summaries such as “Created client profile” and “Verified client onboarding.”

### Delete client

- `DELETE /api/v1/clients/{clientId}`
- Soft deletion only.
- Allowed only for an active client owned by the Agent.
- Blocked while account-creation reservations are in flight.
- Blocked while Account Management reports any non-deleted account.
- The UI should first direct the Agent to resolve/delete linked accounts, then retry client deletion.
- A downstream Account Management outage returns `503`; do not imply deletion succeeded.

## 8. Account Management domain and pages

Account Management owns account records and their lifecycle. It deliberately does not own balances, transactions, or a ledger.

### Account fields

- `accountId`
- `clientId`
- `accountType`
- `accountStatus`
- `openingDate`
- `initialDeposit`
- `currency`
- `branchId`
- `createdAt`
- `recordVersion`

Creation validation:

- `clientId`: required UUID.
- `accountType`: required, max 40 characters, starts with a letter and allows letters, spaces, and hyphens.
- `accountStatus`: required, max 30 characters, same character rule.
- `openingDate`: required.
- `initialDeposit`: zero or positive, up to 15 integer digits and 4 fractional digits.
- `currency`: exactly `SGD`.
- `branchId`: required, max 40 characters, letters, digits, underscore, or hyphen.

### Account list and detail

- `GET /api/v1/clients/{clientId}/accounts?page=0&size=20`
- Returns only active/non-deleted account records.
- `GET /api/v1/accounts/{accountId}` reads one active account.
- Access is authorized through User Management and Client Management. A protected or inaccessible record may appear as `404 resource-unavailable` to avoid disclosing its existence.

### Open account

- `POST /api/v1/accounts`
- Requires `Idempotency-Key`.
- The client must be eligible, accessible, active, and verified according to Client Management.
- Account Management acquires a short-lived client lifecycle reservation, persists the account, and later commits that reservation. This prevents a race between account creation and client deletion.
- Replaying the same idempotency key for the same actor/client returns the prior result. Reusing it for conflicting data returns `409 idempotency-conflict`.
- The UI should display one submit operation with a loading state and prevent duplicate clicks.

### Delete account

- `DELETE /api/v1/accounts/{accountId}`
- Requires `Idempotency-Key`.
- Soft deletion is idempotent.
- Blocked with `409 dependent-transactions` if transaction references exist.
- The UI must state that an account with transaction references cannot be deleted.
- After all non-deleted accounts are removed, client deletion may proceed.

## 9. Audit experience

Audit events are immutable and sanitized. User Management owns the shared read store; Client and Account Management publish audit intent through durable outboxes.

Admin and Root Admin may use:

- `GET /api/v1/audit-events?page=0&size=20`
- `GET /api/v1/audit-events/{eventId}`

Page size is 1–100. The current public endpoint supports pagination only; it does not expose search or filters.

Safe displayed fields:

- `eventId`
- `sourceService`
- `legalEntityId`
- `actorId`
- `userId`
- `clientId`
- `accountId`
- `action`
- `outcome`
- `reasonCode`
- `occurredAt`
- `correlationId`

Never display encrypted payloads, content digests, bearer tokens, Cognito subjects, session-family identifiers, secrets, raw database errors, or stack traces.

## 10. Request conventions the UI integration must preserve

Protected requests:

- `Authorization: Bearer <Cognito access token>`.
- The token must have `token_use=access`; ID tokens are rejected.
- Use the relevant service scopes.

For direct user actions:

- Generate and send `X-Correlation-ID` when supported.
- Send `X-CRM-User-Initiated: true` only for an actual user-initiated eligible action. Background refreshes must not claim user activity.
- Generate a stable `Idempotency-Key` for each logical mutation that requires one. Reuse it only when retrying the same logical action after an uncertain response.
- Disable the submit button during the request and show progress.

Internal service headers and machine credentials must be handled by the gateway/services, never exposed in the browser UI.

## 11. Error and recovery design

All services use RFC 9457-style problem responses with a safe `code`, title/detail, and often a correlation ID.

Design explicit states for:

| Status/code | Meaning | UI behavior |
|---|---|---|
| `400 validation-error` | Field validation failed | Show field-level messages next to inputs and focus the first invalid field |
| `400 malformed-request` / `invalid-request` | Body, parameter, or header is invalid | Show a concise form-level error and retain user input |
| `401 SESSION_INVALID` | Session expired, terminated, or rejected | Clear protected state and require sign-in |
| `403 FORBIDDEN` / `operation-forbidden` | Current role, account state, or entity cannot perform action | Keep session, explain permission failure, remove unavailable action after refresh |
| `404 client-not-found` / `resource-unavailable` | Missing, deleted, inaccessible, or intentionally concealed resource | Show neutral unavailable state; do not reveal protected existence |
| `409 stale-version` | Concurrent client edit | Offer reload and review changes; never overwrite silently |
| `409 resource-conflict` | Duplicate email/phone or lifecycle conflict | Explain the safe conflict details returned by the API |
| `409 dependent-transactions` | Account deletion is blocked | Explain that transaction references must be resolved |
| `409 idempotency-conflict` | Key reused for different operation data | Stop automatic retry and let the user restart the action |
| `409 client-lifecycle-conflict` | Client changed during account workflow | Reload client and account state |
| `409 USER_STATUS_CONFLICT` | User lifecycle action invalid for current state | Refresh user record and show current available actions |
| `409 USER_NOT_PENDING` | Invitation resend used on non-pending user | Refresh user record; hide resend action |
| `409 EMAIL_UNAVAILABLE` | Login email cannot be assigned | Keep the form and ask for another email |
| `409 RESET_CODE_INVALID` | Reset code invalid or expired | Let the user request a new code |
| `409 ONBOARDING_INCOMPLETE` | Password/TOTP setup incomplete | Return to the missing onboarding step |
| `503 dependency-unavailable` | Required service is down or timed out | Preserve input, show retry, and do not show optimistic success |
| `503 IDENTITY_PROVIDER_UNAVAILABLE` | Cognito cannot be verified | Show temporary outage and retry path |
| `500 internal-error` | Unexpected server failure | Show generic failure plus correlation ID if supplied |

Never display raw exception text or infer protected information from different error handling.

## 12. Supported information architecture

Recommended route model:

- `/login`
- `/onboarding`
- `/forgot-password`
- `/reset-password`
- `/app`
- `/app/clients`
- `/app/clients/new`
- `/app/clients/:clientId`
- `/app/clients/:clientId/edit`
- `/app/clients/:clientId/accounts/new`
- `/app/accounts/:accountId`
- `/app/team`
- `/app/team/invite`
- `/app/team/:userId`
- `/app/audit`
- `/app/audit/:eventId`
- `/app/profile`
- `/app/profile/security`

Route guards must use current server authorization, not only token claims. Preserve list filters, page, and scroll position when returning from detail pages.

## 13. What the current APIs do not support

Do not present the following as functional without backend changes:

- Unified task/work queue.
- System health or “all systems operational” dashboard.
- Cross-service notification center.
- Global search across clients, accounts, users, and audit events.
- User-directory search, role filters, or status filters at the API level.
- Audit search or audit filters beyond pagination.
- Reassigning a client to another Agent through a public API.
- Listing all accounts globally across clients.
- Editing an account record after creation.
- Restoring deleted clients, accounts, or users.
- Viewing deleted records through public APIs.
- Viewing balances, financial transactions, statements, cards, loans, or payments.
- Custom configurable roles or permissions.
- Combining Agent and Admin capabilities in one user.

Some dashboard totals can be derived from paginated response metadata:

- Client total from `ClientPageResponse.page.totalElements` for the current Agent.
- User total from `UserPage.totalItems` for Admin/Root.
- Account total only within one client's `AccountPage.totalElements`.

Avoid showing fabricated trends such as “+8 this month” unless the backend gains an analytics endpoint.

## 14. UX and accessibility requirements

- Keep each page focused on one primary action.
- Use progressive disclosure for dangerous or rare operations.
- Use real labels, not placeholder-only fields.
- Minimum interactive target: 44 × 44 px.
- All actions must have hover, pressed, focus-visible, loading, disabled, success, and error states.
- Meet WCAG AA contrast; text and icon meaning cannot rely on color alone.
- Tables need semantic headers, keyboard operation, readable responsive behavior, and pagination labels.
- At narrow widths, transform dense tables into record cards rather than forcing horizontal page scroll.
- Dialogs require a clear title, close/cancel route, focus trap, Escape handling, and focus restoration.
- Destructive confirmations must name the exact record and explain the consequence.
- Toasts should use `aria-live=polite`; blocking errors should appear near the source.
- Respect `prefers-reduced-motion`.
- Use locale-aware Singapore dates, times, numbers, and SGD formatting.
- Use tabular figures for IDs, counts, dates, and monetary values.
- Do not expose full UUIDs in primary scanning columns; show a shortened form with copy/reveal access to the complete value.
- Preserve the complete correlation ID in error details with a copy control for support.

## 15. Suggested page composition for Precision Ledger

### Client registry

- Page title and one primary “Create client” action.
- Compact search and two supported filters: lifecycle and verification.
- Table columns: client, verification, lifecycle, account summary if fetched, last updated, and detail action.
- Use real pagination metadata.
- Do not show owner as a selectable filter because Agents only see their own clients.

### Client detail

- Identity and state summary at top.
- Primary actions determined by lifecycle/verification: edit, verify, open account.
- Tabs or clear sections for profile, accounts, and activity.
- Show version-conflict recovery in edit mode.
- Put client deletion in a separated danger section.

### Team directory

- Available only to Admin/Root.
- Columns: name, email, role, status, onboarding completion, created date.
- Status-sensitive row actions.
- “Invite user” is the primary action.
- Root sees Admin invitation and promotion controls; ordinary Admin does not.

### User detail

- Identity and account state.
- Invitation state and onboarding completion.
- Allowed lifecycle actions only.
- Email change, password reset, MFA recovery, and promotion as separate guided flows.
- Deletion in a danger section with irreversible consequences stated explicitly.

### Audit directory

- Admin/Root only.
- Pagination-first immutable event table.
- Columns: time, source service, action, outcome, actor, affected resource, correlation ID.
- Event detail shows all safe canonical fields.
- Do not include nonexistent filtering controls unless marked as a future concept.

## 16. Sample content for mockups

Use realistic Singapore banking operations data, clearly fictional:

- Agent: Maya Lim
- Admin: Alex Lee
- Clients: Amelia Tan, Rahul Krishnan, Charlotte Lee, Nadia Salleh
- Legal entity: Singapore
- Currency: SGD
- Example account types: Everyday Savings, Current Account, Term Deposit
- Example branch IDs: `SG-CBD-01`, `SG-TAM-02`
- Client statuses: `INACTIVE / UNVERIFIED`, `ACTIVE / APPROVED`
- User statuses: `PENDING`, `ACTIVE`, `DISABLED`

Avoid fake balance figures, transaction charts, and revenue metrics because those concepts are outside this system.

## 17. Success criteria for the final design

The design is successful when:

1. Every visible action maps to an existing public API or is explicitly labeled as future work.
2. Agent, Admin, and Root Admin receive distinct navigation and actions.
3. Client and account operations respect Agent ownership and legal-entity isolation.
4. User lifecycle, client lifecycle, verification, concurrency, asynchronous commands, and service failures have clear UI states.
5. The interface remains compact and efficient without becoming crowded.
6. Destructive actions are explicit, guarded, and recoverable where the domain permits recovery.
7. The frontend never exposes internal endpoints, secrets, unsafe payloads, or protected resource existence.
8. The desktop experience follows the Precision Ledger visual direction and degrades cleanly to accessible mobile record cards.
