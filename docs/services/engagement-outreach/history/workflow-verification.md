# Workflow verification

> Historical. Check-in workflows and the client snapshot have been removed from Engagement & Outreach; these are dated results for the earlier implementation. See the [service overview](../README.md).

## Client snapshot compatibility — 31 October 2026

Client Management's document-verification states `PENDING_SUBMISSION`, `PROCESSING` and
`MANUAL_REVIEW_REQUIRED` were rejected by Outreach's two-state snapshot validator. Three local
HTTP regression cases reproduced `SnapshotFault(INVALID)` before the fix. Outreach now projects
these known states to its existing `UNVERIFIED` read model, preserving approval/lifecycle and
rejecting unknown states. No source-client, public API, migration or Terraform change was made.

Personally verified with AWS credentials disabled: 34 snapshot/HTTP/diagnostic units and 30
PostgreSQL snapshot integrations passed in the final targeted run. The mixed-generation regression
publishes an approved client with all three pending states; pending clients remain unverified and
suppressed, while the approved client stays eligible. Initial new assertions were corrected to the
existing `SUPPRESSED` status and human-readable reason; contact rules were unchanged. The real local
Client Management HTTP integration and all 139 publication/access integrations also passed with the
same application fix. Documentation targets and diff whitespace checks passed. Frontend/full backend
suites were not rerun for this backend compatibility patch.

The deployed services' entity and machine client identifiers matched, but the private deployed
snapshot contents were not read. This is a reproduced application compatibility defect, not proof
of the deployment's sole failure cause. Deploy and confirm a fresh publication and successful
Outreach reads; safe stage/outcome diagnostics remain available if another failure persists.
No live model calls, real email sends, deployments or shared AWS writes occurred during this work.

## CI pointer-drag regression — 31 October 2026

The reported frontend CI failure waited for a reminder after a palette drop. The old helper measured
both positions before pickup, scrolled them independently and released without checking the actual
drag target. The exact Linux failure did not reproduce on this Mac. The shared replacement uses real
pointer events, waits for pickup, locates the current target and confirms hover before release.
Canvas data attributes expose drag state without changing workflow rules or visible copy. Both the
mock journey and database/browser evidence use that helper; desktop coverage includes 1100/720 heights.

Personally verified with fake/stubbed services and retries disabled: 12 repeated drag cases passed;
all 65 app journeys passed (four optional cases skipped); 64 sign-in/account browser cases passed
(15 configured skips). Frontend typecheck, lint, 182 units and gateway build passed. The opt-in
HTTP/PostgreSQL/browser capture case and 22 targeted drafter/adapter unit reruns also passed, with
three unrelated standalone sandbox cases skipped. No test assertions were removed, retry limits were
not increased and no live model calls were used. The new GitHub CI run still needs to confirm Linux.
Logs and reports are retained under `target/ci-drag-2026-10-31/` in this service.

## User-facing copy and simulation controls — 31 October 2026

Normal gateway sessions and production builds now hide workflow simulation controls. The dedicated
development sandbox retains its mode/model/region labels, call-budget instructions and capture/clock
tools. Publication, timing and empty-state copy use business-facing language. The normal page states
that real email delivery is not enabled, and captured messages are labelled as not sent. No backend
permissions, delivery transport, worker setting or AWS configuration changed.

Checks personally run with fake/mocked AI and AWS credentials disabled:

- 182 frontend units, typecheck, repository lint and gateway production build passed.
- The 23 existing Outreach/workflow browser journeys passed. The new copy/control-visibility case
  passed after its locator corrections, in both development and production rendering modes.
- Gateway build output contains none of the sandbox banner, clock/run controls or call-budget copy.
- The opt-in real HTTP/PostgreSQL/browser capture scenario passed with fake AI; its 22 selected
  drafter/adapter unit tests passed again. Three standalone sandbox cases skipped as intended.
- Documentation links and diff whitespace checks passed. No full backend regression rerun was needed
  for this frontend/copy change. Earlier backend and live acceptance below remain dated evidence.

Initial browser attempts had interference from shared Vite caches/artifact directories and two new
locator assumptions (multiple notes and a closed disclosure). Isolated runs and corrected locators
passed. Evidence is under `target/workflow-ui-2026-10-31/` in this service. Temporary test servers were
stopped. No live model requests, other billable model calls, SES sends or shared AWS writes occurred.

## Final bounded acceptance after updating main — 30 October 2026

Fetched main at `cfee1d64` and merged its eight newer commits without conflicts. Tested merge revision
`0b01dbe6` on `feat/outreach-workflow`. The checks below supersede the earlier Docker-unavailable and
partial live-generation results for these selected scenarios; they do not establish deployed acceptance.

### Local checks personally executed

- Full `./mvnw verify`: 455 unit/contract/architecture tests and 304 integration tests passed.
  Four optional cases skipped: two load cases, StageDGatewayIT and WorkflowEvidenceIT.
- Separately enabled WorkflowEvidenceIT: the real HTTP/PostgreSQL/browser capture case passed;
  its 22 targeted drafter/adapter unit checks passed again (reruns, not additional unique tests).
  The standalone sandbox cases skipped as intended in that evidence invocation.
- Frontend: 182 unit tests, typecheck, repository lint and gateway build passed. Existing bundle-size
  warning remains. All 23 mock-backed Outreach/workflow browser journeys passed, including mobile cases.
- WorkflowIT, LogAttemptIT and NightlyJobIT passed in the full integration suite, covering versioning,
  ownership, cancellation, worker duplication, contact restrictions and callback regressions.

### Personal Bedrock pass

After the user renewed their login, read-only STS verified profile `jason-personal`, account
`991346237595`, role `AccountFullAccessRole`. Read-only Nova Pro availability was AUTHORIZED/AVAILABLE
in `ap-southeast-2`. All calls used `amazon.nova-pro-v1:0` there; no region or model fallback occurred.

| Call | Purpose | Input tokens | Output tokens | Result |
| --- | --- | ---: | ---: | --- |
| 1 | One email → four-business-day wait → call task | 1,199 | 305 | Passed; Apply/save/reload |
| 2 | Two emails with separate three/five-business-day waits → call task | 1,211 | 248 | Passed; Apply/save/reload |
| 3 | Change only threshold from six to nine months | 1,259 | 241 | Passed; every other field identical; Discard preserved saved draft |
| 4 | Unsupported postal-letter action | 1,238 | 59 | Passed; model returned clarification with no definition |

Exactly **four of five allowed requests** were used, sequentially, with zero correction calls and zero
SDK retries. All stopped with `end_turn`. Total: **4,907 input + 853 output = 5,760 tokens**. Each call
had a 2,200-output-token ceiling; input tokens also contribute to usage. No other billable model
invocations occurred. The fifth call was left unused, and no exact dollar cost is claimed.

Generation made no saves/publications by itself. The actual two-email generated definition was then
previewed, published and executed against the local database with captured delivery: Ada/Ben included,
Recent/Suppressed excluded; three captures, Ada's recorded response and Ben's one open call task.
An unpublished reminder edit after enrolment did not alter the published reminder captured for Ben.
A repeated tick produced no duplicate work. This execution check made zero additional model calls.

The initial two-email and one-setting edit failure cases both passed once with the updated prompt.
This supports this bounded acceptance, not reliability across arbitrary wording, repeated runs or
future model changes. There was no live correction-path exercise because none was needed; correction
behaviour remains locally tested. Real SES delivery, live CRM identity/client-service integration,
scheduled cloud execution and deployed AWS acceptance remain outside this result.

Evidence is retained outside commits in `target/final-acceptance-2026-10-30/` under this service:
per-call ledger, response/save records, local check logs, generated-workflow execution record and
screenshots. The live sandbox was stopped, port 4317 released, and live configuration existed only
in its process. Fake launcher / disabled integrated-backend defaults remain unchanged. No team AWS
account was used, no real SES emails sent and no infrastructure or account settings changed.

## Earlier evidence

Earlier workflow reviews and the original failed live pass are retained in
[dated workflow reviews](workflow-reviews-2026-10.md). Older backend integration and cloud
review records are listed in the service overview. Their pass counts, gaps and running-session
statements describe their original review dates, not current state.
