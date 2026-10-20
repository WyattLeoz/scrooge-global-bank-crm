# Scrooge CRM frontend

A static React + TypeScript + Vite application for the CRM staff interface. Agents work clients,
accounts and read-only transactions. Administrators and the Root Administrator can read clients, accounts
and transactions across Agents in their legal entity, manage staff and read the audit log. In the service-backed flow, staff sign in with a real account through the identity provider;
identity presets are reserved for the separate mock preview.

The frontend is an immutable static build with no application server. See runtime configuration
and hosting requirements below for deployment details.

## Core service-backed workflows

- **Real authentication.** A Cognito public-client authorization-code + PKCE flow
  (`src/auth/provider.ts`), driven by the authoritative `GET /api/v1/me` profile. Role, account
  status and session validity come from that profile and the backend decision, never from storage or
  token claims.
- **Role-aware shell** (`src/lib/navigation.ts`, `src/App.tsx`). Menus and direct URLs follow the
  same policy the backend enforces; an unknown role never falls back to Agent access.
- **Staff administration** (`src/pages/team`, `src/pages/audit`) on the real User Management
  contracts, including invitations, lifecycle/security actions and the Root-only promotion handover.
- **Self-service** (`src/pages/profile`, `src/pages/security`): own name, password and recovery.
- **Agent workflows** (`src/pages/clients`, `src/pages/accounts`, `src/pages/transactions`).

The service-backed interface exposes no Validation Workspace, identity presets, service-check tabs,
seed/reset buttons, raw request explorer, request inspector, or browser calls to `/internal/v1/**`.

## Roles and sections

| Role | Workspace access | Administration |
| --- | --- | --- |
| `AGENT` | Client requests, Clients, Meeting prep, Outreach queue, Outreach clients, Campaigns | No staff administration |
| `ADMIN` / `ROOT_ADMIN` | The same workspace pages with read-only access | Team and Audit log, subject to the existing role hierarchy |

Overview remains role-specific. All roles have their own Profile and Security pages. Outreach pages
remain fictional previews. Administrator case and meeting views display stored records; mailbox,
connector, messaging, AI generation, document changes and outreach mutations remain Agent-only.

Roles are exclusive: Admin and Root cannot own clients or perform client business writes, and only a signed-in administrator sees the
role selector, which appears once — in **Invite staff**, listing only the roles that administrator may
assign. Root is created by the bootstrap process, never from the application.

## Local startup and modes

Use Node.js 24 to match CI. Run these commands from `frontend/` for initial setup; the copy step
preserves an existing `.env.local`:

```sh
npm ci
npm ci --prefix tools/openapi
test -f .env.local || cp .env.example .env.local
```

`.env.local` is ignored by Git. Stop the current Vite process with **Ctrl+C** before switching modes.
The commands below override the mode in `.env.local` for that run, so they also work when the file
already selects the other mode. Keep port 5173 fixed to match the Cognito callback configuration.

### Demo mode

```sh
VITE_API_MODE=mock npm run dev -- --port 5173 --strictPort
```

Open `http://localhost:5173/login`. Sign in as the demo Agent `maya.lim@precisionledger.sg`, enter
any nonempty password, then enter a six-digit demo authenticator code such as `123456`.

Client, account and transaction demos run entirely in the browser without Docker, backend services
or an AWS session. Client-request/case API calls still use their real service, even in mock mode.
Core mock records persist locally; case/outreach previews reset on refresh. Uploaded NRIC images
and analysis results remain in memory and are cleared when leaving the workspace. Use sample data
and credentials in this mode.

Transaction fixtures are defined alongside clients and accounts in `src/mock/seed.ts`: 144 fictional
records across all 12 existing accounts, covering deposits, withdrawals and all transaction statuses.
The mock API supports client/account history, detail links, filters, sorting and pagination. Older
saved demos receive the new records without resetting client edits; newly opened accounts start
without transaction history. Open **Amelia Tan → Transactions** to view seeded history.
See [transaction scenario coverage](TRANSACTION-SCENARIOS.md) for the project-brief cases and verification.

### Cognito and real-service mode

Start User Management and Client Management using their existing `.env` files and local launchers
in separate terminals. From the repository root, run `bash services/user-management/start-local.sh`
and then `bash services/client-management/start-local.sh`, with Java 25 and your authenticated AWS
profile configured in each terminal. The launchers start their PostgreSQL containers and run the
Java services locally.

Then, from `frontend/`, run:

```sh
VITE_API_MODE=gateway \
USER_MANAGEMENT_URL=http://localhost:8081 \
CLIENT_MANAGEMENT_URL=http://localhost:8080 \
npm run dev -- --port 5173 --strictPort
```

These targets match the local service `.env.example` ports. The Vite proxy otherwise defaults
Client Management to `http://localhost:8082`; change the override if your service uses another port.
To make gateway mode the default, save these three environment settings in `.env.local`, then use
`npm run dev -- --port 5173 --strictPort` without the inline overrides.

Keep public Cognito settings in `public/runtime-config.json`; see [Runtime configuration](#runtime-configuration).
With `cognitoDomain` configured, open `http://localhost:5173/sign-in`, click **Continue to sign in**,
and use a real CRM user's Cognito credentials and authenticator. The Cognito public app client must
have no secret and allow callback `http://localhost:5173/sign-in/callback` and sign-out URL
`http://localhost:5173/signed-out`. Invited users complete their password, MFA and CRM onboarding
before entering the app. Gateway mode uses the password-login flow when `cognitoDomain` is empty;
that flow requires public-client password authentication.

Gateway mode reads the services' PostgreSQL data. Browser demo clients and the 144 mock transactions
are separate and are not copied into those databases. For real local transaction imports, use the
[existing bootstrap and scenario pack](../services/client-management/demo/transaction-scenarios/README.md).

| Setting | Destination |
| --- | --- |
| `USER_MANAGEMENT_URL` | User Management; default `http://localhost:8081` |
| `CLIENT_MANAGEMENT_URL` | Consolidated Client Management: clients, accounts and transactions |
| `CLIENT_REQUEST_URL` | Client Request / Case Management; main defaults to `http://localhost:8085` |
| `ACCOUNT_MANAGEMENT_URL` | Optional account-only override; otherwise accounts use `CLIENT_MANAGEMENT_URL` |
| `MEETING_COPILOT_URL` | Meeting Copilot; default `http://localhost:8084` |
| `DOCUMENT_ANALYSIS_URL` | Document Verification; default `http://localhost:8080` |

The development proxy routes same-origin API requests to the owning service. The branch's route
mapping is in `scripts/service-routing.mjs`: identity/staff/audit/password-reset requests go to User
Management, client/account/transaction requests go to Client Management, and `/actuator/**` goes to
Client Management for local operations. Main additionally routes case/mailbox, meeting/connector,
Copilot document and document-analysis requests. Vite preserves these specific routes ahead of the
Client Management fallback.

## Runtime configuration

`public/runtime-config.json` is replaced by the deployment. Fields:

| Field | Purpose |
| --- | --- |
| `environment` | Display/label only |
| `apiBaseUrl` | Origin-relative base for public APIs (default `/api`) |
| `awsRegion`, `cognitoUserPoolId` | Resolve the token issuer |
| `cognitoClientId` | Public app client id (no client secret) |
| `cognitoDomain` | Hosted-UI domain, e.g. `https://<prefix>.auth.<region>.amazoncognito.com`. Empty disables sign-in |
| `cognitoScopes` | Space-separated scopes the client requests |

An invalid configuration shows a startup error instead of silently falling back. When the provider is
not configured, protected routes send the visitor to the sign-in screen, which explains that sign-in
is unavailable rather than showing protected content.

## Authentication and session behaviour

- Credentials (access/refresh tokens) live **in memory only** — never in localStorage, the URL, logs or
  saved results. Short-lived, non-sensitive PKCE transaction state is stored in `sessionStorage`,
  and it is consumed the moment a callback is processed.
- A full reload has no durable token to restore. A same-tab, non-sensitive session hint can start a
  silent provider authorization-code exchange (`prompt=none`), then the backend profile determines access and the
  role's permitted landing page. The hint stores no token or role, grants no access, and is cleared
  on sign-out or session rejection. Visitors without the hint see sign-in. An expired provider session
  returns to app sign-in once. Silent checks require Cognito Managed Login; classic hosted UI does not support `prompt`.
- Invalid sessions clear cached queries and credentials and return to sign-in. A dependency outage is
  distinguished from a genuine `401`, and a `403` from both.
- A `403` that names a pending credential transition is not a pending account: the app keeps the token,
  drops protected data and offers **Finish credential transition** at `/credential-transition`, since
  settling that marker is the only way back in. A newer sign-in may be required first.
- Sign-out calls `POST /api/v1/me/logout` and the provider logout. Local access is cleared regardless;
  if the server logout cannot be confirmed, the app says so instead of claiming every session ended.
- Cross-tab sign-out and identity changes re-check the session without exposing the previous user's
  cached data.

## Staff administration notes

- The directory uses **server pagination**; the service exposes no server-side staff search or
  role/status filter, so the directory's filter is labelled as filtering the loaded page only.
- `POST /api/v1/users` returns `202`: the UI says **invitation accepted**, never "account active" or
  "email delivered", and shows the command reference.
- Disable, delete, password reset and MFA recovery state their real, session-ending or irreversible
  effects before running.
- Promotion is a Root-only Agent-to-Admin handover (start → complete/cancel), not an editable role
  field. There is no client-reassignment API; the transition reference is kept only for the current
  session because the contract exposes no transition-read endpoint.

## Password resets

Password resets requested by an administrator are completed at `/reset-password`, which is accessible
without signing in. The app sign-in page and Forgot password page link directly to code entry, so an
already received code can be used without requesting another one. The administrator's confirmation
shows the URL to share. Once Cognito accepts an administrator reset, User Management revokes the
recipient's sessions and rejects older tokens. Open authenticated tabs check session validity every
five seconds while visible and on return to the tab, then clear local data and redirect to sign-in if
revoked. These background checks do not extend the inactivity deadline. Completion clears local credentials and cached data; the next sign-in requests
fresh provider authentication with the new password. Code validation and old-session invalidation
remain backend decisions. Real Cognito email delivery and completion still require manual acceptance.

## Email changes

An administrator requests a login-email change from Team and receives a shareable `/email-change`
link. The account owner signs in with their current account and opens the link or **My profile →
Confirm new email**. The page retrieves only the signed-in account's pending request through
`GET /api/v1/me/email-change-request`; no user or request IDs need to be entered. The owner enters
the actual eight-digit code sent to the new inbox. Administrators cannot verify another account's
code. The administrator confirmation and notification email explain this handoff.

Accepted verification clears local access and shows **Email change submitted**. The provider change
is asynchronous, so this result does not claim the new address is already active. After processing,
the owner signs in freshly with their updated email and existing password/authenticator. Invalid,
expired and exhausted codes receive distinct guidance. Actual SES delivery and Cognito activation
remain manual acceptance checks.

## Authenticator recovery

An administrator starts recovery by confirming identity verification; the server returns an automatic
recovery reference and records the authorization in the audit log. An Agent in recovery is routed to
`/mfa-recovery`, which automatically verifies the sign-in and completes recovery. Its initial
**Confirming your authenticator** message does not ask the Agent to repeat provider setup. Only a
specific backend rejection offers the matching next step: wait for a pending reset, sign in freshly,
or continue an unverified authenticator setup. Provider outages offer retry. A token-bound status endpoint reveals only the recovery
requirement; it grants neither a user profile nor business access. Truly disabled accounts remain
blocked. Completion requires the provider reset command to have succeeded, newer authentication,
and a provider-verified replacement authenticator. As in onboarding, the backend finalizes a registered
authenticator's active preference and reads the provider state back before accepting recovery.
Completion clears local access and requires one
final fresh sign-in. Actual Cognito enrollment remains a manual acceptance check.

## Client verification

Client detail supports manual reviewer attestation. The owning Agent records an actual review,
non-sensitive check reference and explicit findings; a passing review atomically approves the client.
Failed reviews remain in history without approving it. Profile edits invalidate approval, and stale
submissions require a fresh review. The CRM collects no identity images or identification numbers.
The reviewer's attestation is the trust anchor; there is no external verification-provider integration.
See [manual verification](../services/client-management/docs/manual-verification.md) for product steps
and the API contract. The synthetic marker and standalone approval actions have been retired.

## Additional feature areas from main

- **Meeting Copilot:** prep lists, chats, sources/citations, editable and versioned documents,
  approval, PDF export and connectors. Backend endpoints are wired; live checks remain pending.
  Gmail/Calendar use OAuth redirects; Google Docs export is disabled in gateway mode. Copilot's
  transaction integration remains deferred independently of this branch's transaction screens.
- **Client requests:** the inbox, case decisions and specialist handover are described as previews
  in the original frontend notes. Main now includes case-service API wiring; verify the current
  backend before relying on those older preview labels.
- **Outreach:** queue, client views, interaction recording, campaigns and dashboards are previews;
  they do not demonstrate actual messaging or model scoring.

[FEATURE_STATUS.md](FEATURE_STATUS.md) records the original frontend integration checklist. Its
claims that transaction screens and promotion handover are absent predate this branch's work;
use the core workflow sections above for those features. Review navigation and role access after
combining both interfaces.

## NRIC analysis

Main's `/app/cases` workspace accepts JPEG/PNG images within backend byte/dimension limits. Select a
client, upload a sample image, then review progress, optional OCR fields/raw text, partial/failure
states and a tampering mask. Personal text starts masked, and the original preview remains visible.
Jobs can be reopened by reference without another upload. Scores are evidence, not authenticity
probabilities; analysis never automatically verifies a client. Manual reviewer attestation remains
the separate workflow described above.

Set `VITE_DOCUMENT_ANALYSIS_MODE` in `.env.local`:

| Mode | Behavior |
| --- | --- |
| `mock` | Browser fixtures for success, partial and failure; no upload leaves the browser |
| `dev` | Service dev profile with simulated OCR/model results; enter the local-reviewer password on the page |
| `tester` | Real AWS processing for one configured client; enter the document-tester password on the page |
| `crm` | CRM bearer token; requires the service's client-access integration |

For tester mode, set `VITE_DOCUMENT_TEST_CLIENT_ID` to the service's configured client UUID.
`VITE_DOCUMENT_ANALYSIS_URL` optionally selects a direct browser URL only when that target permits
the browser origin; otherwise use the same-origin proxy. Passwords are entered at runtime, never
compiled in or stored. Selecting a frontend mode does not start the backend profile. See
[the tester guide](../services/document-verification/TESTER.md) for prerequisites. Service job states
are `QUEUED`, `RUNNING`, `COMPLETED`, `PARTIAL` and `FAILED`; normal CRM access, model storage and
processing infrastructure must be verified separately.

## Building, testing and contracts

| Command | Purpose |
| --- | --- |
| `npm run dev` | Dev server with the API proxy |
| `npm run typecheck` | `tsc --noEmit` |
| `npm run lint` | Biome |
| `npm test` | Node test-runner unit tests (`tests/`) |
| `npm run generate:types` | Regenerate Client and User Management schemas from the canonical OpenAPI contracts |
| `npm run check:types` | Drift check: regenerate and fail on a diff |
| `npm run validate` | Generated-type drift, lint, unit tests and immutable build |
| `npm run build` | Immutable static build into `dist/` |
| `npm run host:static` | Static-host harness (SPA rewriting + API proxy) |
| `npm run test:e2e` | Main's mock-backed Playwright desktop/mobile journeys |
| `PLAYWRIGHT_STATIC_HOST=true npm run test:e2e` | Access-control specs against the built-app static host; build `dist/` first |
| `npm run test:e2e:ui` | Interactive Playwright runner for the selected mode |
| `npm run test:review-ui` | Isolated browser checks in `tests/browser/` with mocked API responses |

Deployable builds must select gateway mode:

```sh
VITE_API_MODE=gateway npm run build
```

For a local demo build only, use `VITE_ALLOW_MOCK_BUILD=true npm run build`. Never publish that
mock-enabled artifact as a live CRM. The main Vite build guard enforces this distinction.
Playwright starts a fresh server for each run to avoid accidentally reusing the other mode's server.
The static host accepts `USER_MANAGEMENT_URL` and `CLIENT_MANAGEMENT_URL` from the environment.

The generated types under `src/api/generated/` are type-only dependencies; never hand-edit them.
`src/api/operations.ts` is the single source of truth for the public Client Management operations and
deliberately excludes the `/internal/v1` machine operations.

## Static hosting requirements

The S3/CloudFront hosting must:

- rewrite SPA navigation routes to `index.html` so refreshed deep links work;
- **exclude** `/api/*`, `/actuator/*`, `/assets/*`, `/runtime-config.json` and any path with a file
  extension from the SPA fallback so a failed API call keeps its real status/body rather than
  returning HTML;
- serve one immutable artifact and supply `/runtime-config.json` at deployment;
- terminate HTTPS and forward `/api/*` to the gateway that splits User Management and Client
  Management paths the same way `scripts/service-routing.mjs` does.

`scripts/static-host.mjs` implements exactly these rules locally and is the executable reference for
the hosting requirement.

## Acceptance limits

- **Manual verification acceptance** still needs real-account click-through evidence in the approved
  environment; focused component tests and controlled service authorization are identified separately.
- **Operator seed/reset tooling** under `scripts/` and **authenticated end-to-end coverage** against a
  seeded environment with real provider sign-in are separate, scoped work. The access-control specs
  shipped here are not evidence that a real login journey works.
- Mock tests and isolated component checks do not prove real provider sign-in, service permissions,
  deployed routing, external integrations or email delivery. Several inherited prototype assertions
  use older labels/routes and need review before the complete suite becomes a release gate.
- A successful build does not establish production readiness. Infrastructure provisioning belongs
  outside the frontend; no setup or test command above provisions infrastructure.
