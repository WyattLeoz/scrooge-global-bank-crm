# Engagement & Outreach frontend

The outreach workspace uses the existing CRM shell and session. Agents have Today,
campaign dashboards and client outreach history. Administrators have campaign editing,
aggregate statistics and closure/reopen tools. Client outreach pages include the existing
read-only transaction panel from Client Management, with filters and transaction detail links.
Transactions do not change contact-based engagement, priority or campaign conversion.
The Demo controls page has been removed; local backend demo tooling remains available.

All business decisions come from `/api/v1/outreach`. The browser validates form inputs,
formats Singapore times, and renders server states, ranking explanations and summaries.

Transaction context reuses `TransactionPanel` and Client Management's existing client-scoped
transaction API. It mounts only after an accessible outreach profile loads; changing clients
resets its filters. A transaction error does not prevent authorized contact logging.

On 27 October 2026, frontend validation (125 unit tests, API type generation, lint and gateway
build) and 33 desktop/mobile Outreach and transaction browser checks passed. The transaction
checks also verify client switching, filter reset, empty/error states and denied-profile gating.
These browser results use synthetic fixtures, not AWS. See the
[final acceptance record](../docs/features/engagement-outreach/final-acceptance-2026-10-27.md)
for backend checks and pending AWS evidence.

## Run locally

From `frontend/`:

```sh
npm ci
npm run dev
```

Default mock mode uses captured synthetic responses. Sign in as one of the existing demo
users (Maya for agent workflows, Alex for admin workflows). The normal mock sign-in accepts
`demo-password` and TOTP `123456`.

For the real service, start the outreach backend in its own worktree using Java 25 and
its documented PostgreSQL/demo configuration. Start the token stand-in from
`services/meeting-copilot/dev/server.mjs` there. Then run this frontend with:

```sh
VITE_API_MODE=gateway \
USER_MANAGEMENT_URL=http://127.0.0.1:8081 \
CLIENT_MANAGEMENT_URL=http://127.0.0.1:8082 \
OUTREACH_MANAGEMENT_URL=http://127.0.0.1:8086 npm run dev
```

From the backend worktree root, mint a token with the normal local CRM permissions
plus the outreach permissions:

```sh
node services/meeting-copilot/dev/token.mjs maya \
  --scopes "aws.cognito.signin.user.admin client-management/clients.read client-management/clients.write accounts.read accounts.write engagement-outreach/outreach.read engagement-outreach/outreach.write"
```

Use `nadia` instead of `maya` for the administrator. The `--scopes` option **replaces**
the token tool's defaults; it does not append to them. An outreach-only token causes
`403 insufficient-scope` for the shared sidebar/Overview's Client Management requests.
Use the printed sessionStorage command on the frontend origin and reload to replace
an existing token. No service restart is needed. The existing `/api/v1/me` session
determines the frontend role.

Contact details come separately from Client Management. Its local stand-in does not
contain the outreach seed clients; “Contact details unavailable” is expected, while the
rest of the outreach page remains usable.

## Verification

```sh
npm run typecheck
npm run lint
npm test
VITE_API_MODE=gateway npm run build
npm run test:e2e
```

The outreach browser scenarios run on both desktop and mobile. They cover the demo
stories, role guards, callback cancellation, admin campaign lifecycle, closures,
soft/hard contact rules, field validation, rate limiting, dependency
failure, and retry after a lost success response. Uncertain writes retain their exact
payload and idempotency key in memory across closing/reopening the logging dialog
within the same signed-in session.

For a live UI check, run a gateway-mode Vite on port 4318 with the same service URLs, then:

```sh
node scripts/verify-outreach-gateway.mjs
```

**This command resets the local synthetic outreach demo data before and after the run.**
It verifies the real queue, four demo stories, admin screens and writes, and a response
lost after the backend committed the attempt. It also checks problem+json parsing with
injected HTTP failures. Screenshots are written to `test-results/outreach-visual/`.

## Validation after porting onto main

- Typecheck, lint, seven outreach unit tests and the gateway-mode production build passed.
- All 26 outreach browser scenarios passed (13 desktop and 13 mobile).
- The complete browser suite reported 63 passed and 14 failed. Nine failing tests were
  also run against untouched main and reproduced there: account opening, client edits
  and audit activity, onboarding validation, two NRIC expectations, chat memory, the
  meeting demo banner, and the audit event description. The remaining five failures
  expect the old `Meeting Prep` navigation label; main uses `Meeting prep`, which this
  migration preserves. These older assertions need a separate update.
- Main's NRIC-analysis and request-inbox routes rendered in a browser smoke check.
  Case data requests still require their backend service; this did not verify that service.
- Live outreach gateway checks were not rerun during this migration; use the live
  verification workflow above with the backend running before release.

## CRM presentation refinement — 19 October 2026

Outreach now follows the current CRM's compact headers, flat table borders, shared tabs,
field geometry and neutral palette. Summary metrics use a divided strip, queue filters
sit beside their heading, and breadcrumbs link back to the appropriate role's workspace.
Client engagement, verification, client lifecycle and campaign membership have explicit
labels. Statistics pair the charts on wide screens and provide accessible chart summaries.
Mobile records retain complete explanations rather than truncating them.

The attempt dialog groups conversation fields, keeps header/footer actions visible while
its body scrolls, and restores focus to its trigger when unmounted (including React Strict
Mode). Soft contact-rule acknowledgments use one amber notice with their correlation ID.
The session-scoped uncertain-write payload/key retention is unchanged.

Validation for this refinement:

- `npm run typecheck`, `npm run lint`, all seven unit tests, and
  `VITE_API_MODE=gateway npm run build` passed. The build retains a large-chunk warning.
- All 28 outreach browser checks passed: 14 desktop and 14 mobile. Added coverage checks
  keyboard tab activation, labeled statuses, visible dialog actions, inert background,
  Escape/focus restoration, breadcrumb targets and overflow with expanded priority reasons.
- Visually inspected Today, campaign dashboard, client profile, attempt dialog, admin
  campaign list/editor/statistics and closure tools at 1440px and 390px. Each page's document
  width stayed within its viewport. Loading, empty, acknowledgment and success states were
  also inspected using synthetic mock data.
- Screenshots are local ignored artifacts under `test-results/outreach-refinement/`.
- One initial desktop conversion scenario timed out; it passed on the subsequent complete
  run and the final 28-check run. The final run needed no retries.
- The unrelated full browser suite was not rerun. Live backend verification remains pending
  service readiness; no gateway writes, fixture recaptures or demo-data resets were run.

## Mock fixture capture

With the local backend and token stand-in running:

```sh
node scripts/capture-outreach-fixtures.mjs --scenarios
```

This is restricted to localhost. **It resets synthetic demo data**, captures reads,
executes the four documented story mutations, captures soft/hard errors and restores
the demo seed afterward. It writes only `src/mock/outreach/fixtures/captured.json`.
The fixture is generated JSON and is excluded from Biome formatting.

Mock responses preserve API shapes and filter/slice captured queue and history data.
Story transitions use captured patches, not a browser rules engine. Other attempts are
appended with empty effects. Administration writes retain mock records in memory.
Preview counts and aggregate statistics are captured samples: changing targeting or date
filters does not calculate new results in mock mode. Use gateway mode for those checks.

## Handoff adjustments

- The outreach implementation has been ported onto `main` on
  `frontend/engagement-outreach-main`, preserving its lazy-loaded routes, runtime
  API configuration, case/document workflows, authentication and shared styling.
- Preserve the newer shared branding and removal of the shared compliance footer.
  Outreach pages identify mock data without restoring that footer.
- `invalid-criteria` is HTTP 400 in the implemented backend, rather than the handoff's 422.
  Criteria and product-fit pointers highlight the relevant row/control.
- The backend requires an end date for SALES campaigns, despite the handoff calling
  end dates optional. The editor requires it for sales and permits omission for lifecycle.
- The OpenAPI contract allows five minutes of timestamp clock skew. Form validation
  follows that contract rather than the handoff's stricter “never future” wording.
- The query wrapper serializes `includeEnded` as a string, preserving the shared HTTP
  helper's existing query type.
- Shared `Lifecycle*` UI components still used by case-management screens remain.
  The obsolete outreach store/rules, pages, probability score and providers are removed.
- No client directory, closure directory, OR criteria, scoring overrides, snapshot sync,
  or unavailable backend endpoints are simulated in the live UI.
