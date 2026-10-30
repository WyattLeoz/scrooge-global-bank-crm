# Historical workflow reviews — October 2026

These are dated snapshots, not current startup instructions or live-session status. Statements that
a sandbox was running apply only at the time of the original review. Use the
[latest verification](../workflow-verification.md) for the final acceptance result.

## Generation and local CRM improvements — 30 October 2026

Implemented on `feat/outreach-workflow`: complete valid two-email and threshold-only edit prompt
examples; explicit preservation of unrequested values; one correction with controlled validation
category and sanitised field paths. Invalid output is not repeated in corrections or logs. Existing
definition, proposal API, validation, publication and delivery boundaries remain unchanged.

The local workflow selector now uses a dedicated sandbox catalog typed as the existing campaign
contract, including counts. Ordinary campaign screens retain their complete sample fixtures. The
banner explicitly explains that their clients/activity are separate from the workflow database.
The [manual handover](../workflow-testing.md) now describes the next session instead of claiming
a historical session remains running; the [SES handover](../workflow-ses-handover.md) records the delivery
interface and outstanding teammate integration work.

Checks personally run for these changes, with fake/mocked AI and captured delivery only:

| Check | Result |
| --- | --- |
| Backend unit/contract/architecture suite | 455 passed |
| Frontend unit suite | 157 passed |
| Mock-backed Outreach/workflow browser journeys | 23 passed, including desktop/mobile builder cases |
| Actual sandbox bootstrap and campaign navigation | 2 passed, desktop/mobile; HTTP workflow-list stub, no PostgreSQL |
| Frontend typecheck, repository lint and gateway build | Passed |
| Changed builder/catalog units after final catalog path adjustment | 6 passed; rerun, not additional unique tests |
| Node launcher syntax and `git diff --check` | Passed |

The new prompt examples validate against the server schema, preserve identical steps for the
threshold-only example and retain the separate three/five-day waits. Mock correction tests verify
original context, sanitised validation feedback and a maximum of two calls. The sandbox navigation
tests use the actual dev bootstrap and fixture routing but stub only the workflow list: they do not
prove save/publication/execution against a database.

PostgreSQL integration, real HTTP/database capture, immutable-version execution and contact-rule/
callback integration regressions were **not rerun** because Docker is stopped. Their earlier results
below remain historical. Initial unit attempts hit sandbox restrictions on Mockito attachment and
tsx IPC; permitted reruns passed. The new example-extraction test and local catalog prefix were
corrected after their first checks failed, and the affected checks passed afterward.

Evidence is under ignored `services/engagement-outreach/target/bedrock-demo-review-2026-10-30/`.
Toolchain: Java 25, Node 20.20.2 (the frontend guide recommends Node 24). The build retains its existing
large-chunk warning. Temporary browser/Vite/stub servers were stopped. Fake launcher / disabled normal
backend defaults remain intact. No AWS checks, live generation requests, other billable model calls,
SES sends, shared writes, infrastructure edits, push, PR, merge or deployment occurred in this work.
The old complex-generation failures remain unverified against the updated prompt: no live fix is claimed.

Current implementation remains on `feat/outreach-workflow`, with the pre-existing working tree changes
preserved. No push, PR, merge, deployment, real email, shared AWS writes or Terraform changes occurred.

## Manual-session preparation and final review — 29 October 2026

Prepared at the user's later explicit request, separately from the historical five-call pass below.
**Zero live model calls were initiated during preparation or automated checking.** STS verified
`jason-personal` as account `991346237595` / `AccountFullAccessRole`; read-only Nova Pro availability in
`ap-southeast-2` returned AUTHORIZED/AVAILABLE. The fresh manual sandbox uses exactly
`amazon.nova-pro-v1:0` in that region, captured delivery and a hard five-call process cap. Chrome Guest
was opened and the real-generation/captured-delivery/model/region labels were verified without Generate.
The server is deliberately left running for the user; its current session details/logs are in ignored
`target/workflow-manual-bedrock/`. No prior live sandbox needed to be stopped or restarted to bypass a cap.

Changes made in this final review:

- Unsaved workflow definitions/proposals warn on refresh, recover within the same browser tab scoped to
  user/role, and require confirmation before reset/load replaces them. This is not a durable database save.
- Fixed-position call/eligibility/End and single-peer steps have no unusable drag handles. Impossible
  earlier/later moves are disabled. Email swaps preserve wait positions; wait swaps explicitly move timing.
- Generation requires Apply/Discard before another proposal. The live UI warns that one Generate click
  can consume two calls, shows the log counter to monitor, and displays actual model/region. Workflow
  pages identify the local backend instead of claiming all their data is an in-browser mock.
- Validation logs now retain a diagnostic reference, attempt, controlled failure category, sanitised
  field paths and structural step metadata. They omit raw prompts/model output/email content and arbitrary
  model strings. Request-limit exhaustion is distinguished from model unavailability in the UI. Local
  launcher debug/trace and web/JDBC/SQL logging are constrained to avoid verbose content logging.

Checks personally executed in this review, all with fake/mocked AI:

| Check | Result |
| --- | --- |
| Backend unit/contract/architecture checks and coverage gate | 445 passed |
| WorkflowIT | 11 passed |
| LogAttemptIT contact-rule/callback regressions | 12 passed |
| NightlyJobIT callback/freshness regressions | 5 passed |
| Frontend units | 136 passed |
| Workflow browser scenarios (desktop and mobile viewports) | 6 passed |
| Opt-in real local HTTP/PostgreSQL/browser capture evidence | 1 integration case passed; its standalone browser case skipped as intended |
| Targeted drafter/budget units in that evidence invocation | 16 passed (rerun, not additional unique tests) |
| Typecheck, changed-file Biome, shell/Node syntax, git diff --check | Passed |

The capture evidence verifies insertion/reordering/settings against the actual saved structure,
audience inclusion/exclusion, explicit publication, immutable execution version, three captures, one
response and one open task for the nonresponding client. WorkflowIT also covers concurrent/restarted
workers, duplicate reservations, legacy compatibility, response races and cancellation/expiry/permissions.
The full contact-rule units plus the selected integration regressions were executed, not inferred from
older reports. Earlier broader test totals elsewhere in this file remain historical and were not rerun.
Initial browser failures were test-locator/navigation-timing assumptions exposed by the added lock label
and route recovery; corrected locators/waits then passed. The initial frontend unit runner was blocked
by its sandbox IPC socket; its permitted rerun outside the sandbox passed.

The old live two-email and minimal-edit failures were reviewed from recorded API responses. Their raw
invalid output was never retained. New local fixtures confirm representability and refusal handling,
not a fix to Nova's prompt interpretation. Complex generation, model-level unsupported-action acceptance
and real workflow-to-SES remain incomplete. No live model suite, SES send, shared AWS data write,
subscription, account upgrade, infrastructure change, push, PR, merge or deployment occurred.

See [manual handover](../workflow-testing.md) for the implementation explanation, exact prompt and
click sequence, diagnostics and safe return to fake mode.

## Live Bedrock acceptance — 29 October 2026

**Partial acceptance; the five-call budget is exhausted.** User authorised account `991346237595`.
STS verified profile `jason-personal`, assumed role `AccountFullAccessRole`, in that account. `default`
remained invalid. All live calls used Nova Pro `amazon.nova-pro-v1:0` through the local application's
Converse adapter in `us-east-1`. No other billable model invocations occurred. Calls were sequential;
there were no evaluations/background invocations or SDK retries. The 2,200 output-token maximum is per
call, not a total cost cap; input tokens contribute to usage. Exact cost has not been verified.

| Call | Purpose | Input tokens | Output tokens | Result |
| --- | --- | ---: | ---: | --- |
| 1 | Email only | 667 | 153 | Valid proposal; Apply/save/reload passed; no publication from generation |
| 2 | Email → four-day wait → call task | 611 | 221 | Valid proposal; Discard preserved saved draft |
| 3 | Two emails, three/five-day waits, call task | 623 | 299 | Output rejected by server validation |
| 4 | Correction of call 3 | 639 | 102 | Clarification falsely claimed specified waits ambiguous; semantic failure |
| 5 | Change only threshold from six to nine months | 605 | 113 | Output rejected; cap blocked correction before any sixth call; HTTP 422 |

Total: **5 requests, 3,145 input + 888 output = 4,033 tokens**. Unsupported-action model acceptance
was not initiated. The latest user direction retained FIVE total; the briefly offered extension was
not used. The first invalid outputs and their precise validation reasons were not retained by the
existing adapter/drafter, so the exact schema defect is unverified. Successful simple scenarios do not
establish reliable two-email generation or minimal-edit fidelity. No additional live debugging occurred.

The successful call-2 definition was initially discarded, then restored exactly from its saved response
through the local save API, reopened in the visual editor, previewed and explicitly published through
the UI. The capture runner used its actual step IDs and rendered email content: two runs, two captures,
one recorded response, Ada's future wait/call cancelled, and Ben's call task OPEN after clock advancement.
Repeated ticks preserved message/run identities and task state. The initial preview included Ada/Ben and
excluded Recent/Suppressed; after Ada's reply she correctly became excluded. Temporary evidence-script
assertions were corrected for the actual publication notice, RESPONSE_RECORDED email status and that
post-response preview. Those zero-model-call reruns were not ordinary live-model test suites.

**Region:** us-east-1 was selected from existing CLI configuration and Nova Pro availability. The selected
profile itself has no region setting. Read-only Bedrock availability returned AUTHORIZED and AVAILABLE
agreement/entitlement/region in us-east-1, and actual invocation succeeded. After the user identified a
Project in ap-southeast-2, the same read-only checks there also returned AUTHORIZED/AVAILABLE. No model
was invoked in ap-southeast-2. Account-level technical availability does not establish a Project-specific
region requirement; any future acceptance should align with the Project region before invocation.
No account/region configuration, subscription, advanced feature or infrastructure was changed.

Evidence stays outside commits under `services/engagement-outreach/target/workflow-bedrock-evidence/`:
`ledger.json` records each call's model/region/purpose/usage/result; `request-*.json` records submitted
prompts and final API results; `execution.json` records the exact generated definition and run outcomes;
README links the screenshots labelled **Real Bedrock generation · local captured email only**. Original
backend logs are diagnostic artifacts, not a credential-bearing startup recipe or sharing bundle.

The live sandbox was stopped after capture evidence. Fake remains the normal launcher default;
no Bedrock setting was persisted to a configuration file or shell. Workflow integration tests explicitly
select fake, and the normal standalone browser scenario skips live-generation mode before Generate.
No ordinary suite was run against Bedrock. The separate fake/mocked checks remain the automated baseline.
No SES sends, shared database writes, subscriptions, account upgrades, deployment, push, PR or merge occurred.
The SDK `signin` dependency was added so the normal credential chain can consume the user's existing
browser-based AWS login; credentials were never exported into frontend/source files.

## Bounded Bedrock preparation — 29 October 2026

Historical preparation before the live pass above: only `default` was listed by `aws configure list-profiles`;
its configured region was `us-east-1`. Network-enabled `sts get-caller-identity --profile default`
returned `InvalidClientTokenId: The security token included in the request is invalid`. No account or
principal was verified. Repository dev provider configuration names expected account `123456789012`;
this is an expectation, not caller identity evidence. A confirmed project profile and normal user login
are required before model discovery or invocation. No model/inference profile was selected, no live
Bedrock requests were made (0/5), and no live token usage or prompt-to-structure results exist.

Changes prepared: fake default can be overridden with backend Bedrock model/region configuration;
explicit profile/model/region required by the shell launcher for Bedrock mode; local process cap of five
live requests including corrections and failures; existing 2,200 output tokens/timeouts and zero SDK
retries retained; request/usage/error-code logs; browser label derived from actual backend mode;
standalone fake browser scenario skips real-generation mode before Generate. The process cap resets
on restart; the session budget must still be tracked across restarts. Delivery stays captured and SES
remains unregistered. Configuration and separate SES requirements are in
[the local guide](../workflow-testing.md).

Verified in this session:

- 13 targeted backend tests passed (`WorkflowDrafterTest`, `WorkflowModelAdapterTest`), using fake/mocked
  models only. Budget tests establish that correction attempts and denied calls cannot escape the cap.
  The initial sandbox run could not attach Mockito's agent; the test rerun outside the sandbox passed.
  SDK mock calls are not live request usage.
- Frontend typecheck and changed-file Biome checks passed; shell/Node syntax and `git diff --check` passed.
- Standalone fake sandbox browser acceptance passed (1 scenario): save/reload, audience preview,
  publication, captured execution, Ada's recorded response and Ben-only continuation through reminder
  and call task, without duplicate work. This uses the actual fake proposal and real local HTTP/database.
- Generated **fake AI + local capture** screenshots are under `target/workflow-evidence/sandbox-*.png`,
  outside commits. There are no real Bedrock screenshots or real-generation semantic results.

The temporary fake sandbox was stopped after verification. No real emails, shared database writes,
infrastructure changes, push, PR, merge or deployment occurred. Existing working-tree changes were
preserved. Real model access and prompt acceptance remain pending authentication.

## Current milestone results

| Check | Result |
| --- | --- |
| Outreach unit/contract/ArchUnit tests | 440 passed |
| Full Outreach integration run | 303 passed, 4 optional cases skipped |
| Latest consolidated integration reports after targeted acceptance | 305 passed, 3 optional cases skipped |
| Workflow execution/compatibility/concurrency tests (`WorkflowIT`) | 11 passed, included above |
| PostgreSQL upgrades (`Postgres17UpgradeIT`) | 2 passed, included above |
| Real local visual-builder HTTP/browser/PostgreSQL evidence | 1 passed, included above |
| Frontend units | 135 passed |
| Outreach desktop/mobile journeys, including visual builder | 37 passed |
| Typecheck, repository lint, gateway production build | Passed |
| `git diff --check` | Passed |

The consolidated integration figure includes targeted reruns; it is not a claim that every opt-in case
was enabled in a single invocation. Two optional load cases and the old opt-in Stage D gateway case
remain skipped in the current milestone's final reports. The real Client Management HTTP integration
ran as part of the full suite. The historical Stage D evidence below is not a new visual-builder result.
The gateway build retains its existing chunk-size warning.

## What the new checks establish

- All supported step sequences, forbidden/invalid shapes, settings/type/ID/cardinality constraints,
  email-only completion, separate email waits, and total duration limits.
- Version-1 definition round trips and explicit editor conversion; existing version-1 runs keep their
  original semantics after a shorter v2 workflow publishes. Old run JSON without cursor/progress fields
  remains readable. A real V6 database with a published version, in-progress run and legacy reservation
  upgrades to V7 without rewriting its definition/payload/due time. The new per-step key accepts a second
  distinct logical message while retaining the original reservation.
- Pointer dragging from the palette, refused protected drops, email reorder, optional removal,
  keyboard/+ alternatives and save/reload of the structural definition.
- Highlighted added/changed/removed proposal steps; Apply/Discard separation; invalid proposals rejected;
  model outage leaves structural and settings editing available.
- Immutable published versions, concurrent reminder workers, per-step message uniqueness, restart
  reconstruction and response-versus-dispatch races. A later wait starts on actual reminder capture;
  catch-up does not compress it. Callback/contact-rule regressions run in the full Outreach suite.
- Agent ownership/Admin privacy, preview without side effects, consent/closure/ownership cancellation,
  expiry during pause and permanent emergency stop remain covered.

## Screenshot acceptance

### Standalone sandbox and scrolling (29 October 2026)

The manual launcher is now `bash services/engagement-outreach/dev/workflow-demo.sh`; it does not run
tests, JaCoCo or a paused browser driver. A separate opt-in browser check verifies mouse/keyboard
scrolling through End at 1366×720, mobile settings at 390×844, refresh and saved-draft reload, then
preview/publication/captures/manual response and Ben-only follow-up through its real local API proxy.
Run against a fresh sandbox (this check deliberately changes its synthetic data):

```sh
cd frontend
WORKFLOW_SANDBOX_URL=http://127.0.0.1:4317 npx playwright test \
  e2e/workflow-evidence.spec.ts --project=desktop --grep 'standalone sandbox'
```

Passed: the standalone scenario, five existing builder browser scenarios, 135 frontend units,
frontend typecheck and changed-file Biome checks. `WorkflowIT,WorkflowEvidenceIT verify` also passed
440 backend units, 12 integration cases and coverage gates. The screenshot run's standalone case is
intentionally skipped unless a sandbox URL is supplied. Live AWS acceptance remains unexecuted.
The obsolete paused-interactive mode and duplicate seed code were removed; essential domain,
concurrency, permissions and regression coverage remain.

### Automated screenshot fixture

`WorkflowEvidenceIT` starts the real local Outreach HTTP server with disposable PostgreSQL and signed
local test identity. The browser shell's sign-in/picker are stand-ins; every workflow API request is real.
It applies the server's labelled fake-model proposal, removes/reinserts a reminder through actual palette
dragging, reorders the email cards, edits settings, saves/publishes that exact structure and executes it.
Ada records a response after her first message; Ben receives two captured messages and the final task.
SQL assertions verify exactly 2 runs, 3 dispatch reservations, 1 inbound response, 1 open task and no
invented scheduled callback. All timestamps in monitoring are shown in Asia/Singapore.

Ten screenshots are generated in `services/engagement-outreach/target/workflow-evidence/`, including the
three-panel desktop canvas, active insertion, reordered blocks, highlighted AI proposal, settings,
audience samples, publication, captures, different client timelines and mobile canvas. The HTML/Markdown
gallery and ZIP are generated artifacts and are not committed. The ZIP excludes logs/tokens.

This uses **LOCAL_FAKE_MODEL and captured email only**, not live Bedrock/SES. Prompt interpretation,
recipient/sender contracts, durable external-send reservation/reconciliation and AWS acceptance remain
pending as described in the implemented specification. No infrastructure change was required locally.

Reproduce from repository root:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml -Doutreach.workflow.evidence=true \
  -Dit.test=WorkflowIT,WorkflowEvidenceIT,Postgres17UpgradeIT verify
cd frontend
npm test
npm run typecheck
npm run lint
VITE_API_MODE=gateway npm run build
npx playwright test e2e/workflow.spec.ts e2e/outreach.spec.ts e2e/outreach.mobile.spec.ts
```

The screenshot test waits for the reminder to commit before advancing the shared clock again; moving
the clock during a pending HTTP call intentionally changes its capture time. Initial test failures found
that race, ambiguous DnD live-region selectors and missing optional JSON field handling; these were
fixed without weakening execution or contact rules. The final checks above passed.

---

# Foundation verification — earlier local milestone, 28 October 2026

Implemented and checked locally on `feat/outreach-workflow`. No push, PR, merge, deployment,
Terraform changes, real email or shared AWS writes were performed. The initial working tree was clean.
The only owner-service change is User Management's two workflow audit action names and its tests.

## Results

| Check | Result |
| --- | --- |
| Outreach units, contract and ArchUnit | 439 passed |
| Outreach PostgreSQL integration reports, including subsequent targeted reruns and opt-in gateway | 300 passed, 2 optional load cases skipped |
| Workflow PostgreSQL tests | 7 passed, included above |
| User Management `AuditIngestionServiceTest` | 17 passed |
| Frontend units | 131 passed |
| Frontend typecheck and repository lint | Passed |
| Frontend gateway production build | Passed; existing chunk-size warning remains |
| Outreach desktop/mobile browser journeys including new workflow UI fixtures | 34 passed |
| Existing real-service gateway/browser acceptance | All 11 groups passed, included in the integration reports |
| `git diff --check` | Passed |

These are consolidated latest reports, **not a claim that every check passed on its first run**.
The broad `verify` run initially failed one existing nightly-resume assertion; the complete
`NightlyJobIT` class passed on isolated rerun. An earlier real Client Management source boot failed
migration V5 with `relation client does not exist`; the next complete run and the opt-in gateway
fixture both started the source and passed. No Client Management application code was changed.

The browser suite exposed a test navigation race: after clicking a client, it could click the old
queue's Log attempt button before the lazy client route loaded. A baseline router/navigation
comparison passed. The test now waits for the client-page heading and dialog, preserving its
conversion and callback assertions. The final 34-case run passed.

The first restricted-shell unit/frontend runs could not bind test fixture/IPC sockets or reach Docker;
those commands were rerun with local test access. No assertion was waived for that restriction.

## Meaningful coverage

- Strict fixed-shape definition and ranges; unknown fields, merge fields, scalar coercion, arbitrary
  actions, markup and links rejected.
- Valid model output, invalid output correction bounded to two calls, unavailable-model manual
  fallback, clarification before model calls for known forbidden requests, and labelled demo fake
  responses. The fake handles only one documented prompt and cannot run in integrated mode.
- Own-client audience inclusion/exclusion and rendered samples with no persistence/outbox effects;
  generation without persistence dependencies; Admin preview/execution refusal; cross-Agent denial.
- Saved draft does not execute; explicit immutable version publication; stale revisions and SQL
  attempts to mutate versions rejected; in-flight runs retain their original versions.
- Real PostgreSQL concurrent workers, unique enrolment/message reservations, persistence adapter
  reconstruction after simulated worker restart, response/dispatch races and idempotent response logging.
- Two eligible clients take different paths: one manually recorded response, one follow-up task;
  recent-contact and suppressed clients are excluded. No actual waiting is needed.
- Suppression/closure/reassignment cancellation; absolute expiry after pause; permanent emergency
  stop; campaign retirement; cross-campaign limits. Capture leaves an overdue callback OPEN and
  does not increment unanswered-call fatigue. Existing callback/contact-attempt regressions run too.
- Existing source publication/freshness, authorization, audit, migration/upgrade and gateway checks.

The new browser workflow cases use explicitly labelled synthetic API fixtures. `WorkflowIT` tests the
real domain/persistence path on disposable PostgreSQL. The existing real-service gateway suite covers
the source/consumer integration and old UI, not real Bedrock generation or live SES.

## Reproduce

With Java 25, Docker and frontend dependencies already installed, from repository root:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml -Dit.test=WorkflowIT,NightlyJobIT verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml -Doutreach.gateway.acceptance=true -Dit.test=StageDGatewayIT verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn \
  -f services/user-management/pom.xml -Dtest=AuditIngestionServiceTest test
cd frontend
npm test
npm run typecheck
npm run lint
VITE_API_MODE=gateway npm run build
npx playwright test e2e/workflow.spec.ts e2e/outreach.spec.ts e2e/outreach.mobile.spec.ts
```

The service's generated reports are under `target/surefire-reports` and `target/failsafe-reports`.
Gateway evidence and screenshots are under `target/stage-d-browser`; no runtime credentials or
generated test artifacts should be committed.

## Dependencies and acceptance still pending

The wired runner is **captured-email only**. Model-disabled and labelled fake modes work locally;
real Bedrock semantic/schema and unsupported-request acceptance has not been executed. The SES
transport adapter is unit-tested with a mocked client and deliberately not registered as a bean.
Current snapshots have no recipient email. Live sending requires an approved owner-service recipient,
sender and Reply-To contract, existing-infrastructure SES/Bedrock permission/configuration review,
a separate committed dispatch-reservation/receipt/reconciliation path, and live authorization/audit/
Aurora acceptance. UNKNOWN outcomes must never be blindly retried; ACCEPTED is not DELIVERED.
No external exactly-once delivery is claimed. These gaps are described in the
[implemented specification](../lifecycle-outreach.md#delivery-and-external-dependencies).

Use the [local demo guide](../workflow-testing.md) for the concrete prompt → edit → preview → publish
→ capture → advance clock → record one response → follow up only with the other client sequence.

## Visual acceptance and screenshots

A subsequent fresh local run passed all 439 backend unit tests, all 7 `WorkflowIT` checks,
the new real HTTP/browser/PostgreSQL `WorkflowEvidenceIT`, and 131 frontend unit tests.
Frontend typecheck and the new browser test's lint check passed.

The evidence test uses a disposable PostgreSQL 17 database and the real Outreach HTTP controllers,
generator, preview, publication, capture runner, demo clock and manual-response path. Browser shell
sign-in and its campaign picker are local stand-ins. Generation uses the explicitly labelled fake
model. Four synthetic clients demonstrate two inclusions and two exclusions; two captured emails,
eight advanced calendar days and one recorded reply result in exactly one open follow-up task.
No email is sent externally and no AWS data is changed.

Screenshots and an HTML/Markdown gallery are generated under
`services/engagement-outreach/target/workflow-evidence/`; the ZIP excludes logs and tokens.
To regenerate, with local Docker and frontend dependencies installed:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25 services/engagement-outreach/mvnw \
  -f services/engagement-outreach/pom.xml \
  -Doutreach.workflow.evidence=true -Dit.test=WorkflowIT,WorkflowEvidenceIT verify
```

The first attempt was blocked by local disk exhaustion and an unresponsive Docker daemon. Only
verbose temporary agent-created logs were removed. Docker Desktop was restarted with explicit user
approval; no images or volumes were deleted. A damaged generated JaCoCo execution file was set aside
and coverage regenerated. The successful rerun verified both assertions and screenshot output.
