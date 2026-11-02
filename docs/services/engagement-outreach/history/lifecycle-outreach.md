# AI-assisted visual Check-in workflows

> Historical. Check-in workflows have been removed from Engagement & Outreach; this describes the earlier implementation. See the [service overview](../README.md).

Status: local captured-email implementation on `feat/outreach-workflow`. Four selected personal
Bedrock scenarios passed once on 30 October 2026; broader generation reliability, real SES delivery
and deployed acceptance remain unverified. See [verification](workflow-verification.md) for evidence.

The experience is strategy → AI proposal on a visual canvas → structural/settings edits → own-client
preview → draft save → explicit immutable publication → deterministic execution. Drag-and-drop changes
the saved steps and what the runner executes. AI does not select clients or write per-client messages.

## Supported definition

New drafts use schema version 2. Trigger is CHECK_IN; the audience threshold is 3–12 whole calendar
months without successful contact, using relationship start if never contacted. This audience condition
does not redefine Quiet/Dormant. Existing campaign criteria remain an additional gate.

```json
{
  "schemaVersion": 2,
  "trigger": "CHECK_IN",
  "noSuccessfulContactMonths": 6,
  "steps": [
    {"id":"eligibility","type":"ELIGIBILITY","name":"Check eligibility"},
    {"id":"email-1","type":"EMAIL","name":"Check-in email",
     "email":{"subject":"Checking in, {firstName}","body":"Hello {firstName}, please contact {agentName}."}},
    {"id":"wait-1","type":"WAIT","name":"Wait before follow-up","businessDays":5},
    {"id":"call-1","type":"CALL_TASK","name":"Follow-up call"},
    {"id":"end","type":"END","name":"End"}
  ]
}
```

The server validates this bounded sequence:

- Locked eligibility first (`id=eligibility`) and End last (`id=end`); CHECK_IN is the only trigger.
- First action is a required email. At most one additional email and one optional final call task.
- Exactly one wait between actions. No adjacent actions, unused waits, loops or arbitrary branches.
- Waits are integers 1–30 business days each, with a maximum of 30 business days in total.
- At most seven steps: eligibility, email, wait, optional email, wait, optional call, End.
- IDs are unique stable lowercase identifiers, up to 40 characters; names are 1–80 characters.
- Only EMAIL carries `email`; only WAIT carries `businessDays`. Unknown types/fields are rejected.
- Email subject/body limits are 150/4000 characters. Plain text, no links or markup. Only `{firstName}`
  and `{agentName}` merge fields are allowed. Local agent name is “your relationship manager”.

Valid action sequences include Email → End; Email → Wait → Call → End; Email → Wait → Email → End;
and Email → Wait → Email → Wait → Call → End. A reminder or call always has a built-in response check:
**Response recorded → End**; **No response recorded → Continue**. Opt-out and eligibility stops are also
backend rules, not editable branch conditions. There is no SMS, custom code or unrestricted graph.

## Compatibility and persistence

Version-1 fixed definitions remain readable and publishable for existing clients. Their persisted
versions and runs are not rewritten. Opening a legacy draft in the builder produces a version-2 editable
copy; upgrading requires an explicit save and publish. Existing runs still execute their original version
and original one-email/wait/call semantics.

V6 remains unchanged. V7 adds a `step_id` to existing dispatch reservations and changes their key from
run to `(run_id, step_id)`. Legacy rows receive `legacy-email`, preserving their existing limit history.
Version-2 cursor, readable step progress, due times, message identities and response links are stored in
the existing run JSON payload. Old payloads without those new fields still deserialize. Versions remain
SQL-immutable. There is one workflow per campaign/owner and one run per client/campaign/occasion,
across owners. Occasion is last successful contact or relationship start.

All workflows reference existing lifecycle campaigns. Sales campaigns, priority scores, transaction
context, callbacks and local demo tools remain. Campaign conversion statistics continue to measure
recorded attempts; workflow history reports captured messages and work items separately. Every email
step reservation feeds the existing shared contact context and campaign caps. Captures cannot complete
callbacks, increase unanswered-call fatigue, log a completed call or reactivate clients.

## Visual editor

Agents use `/app/outreach/workflows`; Admins use `/app/outreach/admin/workflows` for shared templates.
The desktop layout has an AI assistant/block palette on the left, connected vertical cards in the
centre and selected-step settings on the right, using the existing design system and `@dnd-kit`.
Cards show summaries; full email fields and wait settings stay in the settings panel. Mobile stacks
these areas and keeps all operations available without dragging. The canvas is a labelled, focusable
scroll region: wheel, touch and keyboard scrolling can reach End; long settings scroll independently
on desktop while the document remains scrollable on smaller screens.

- Drag a reminder or call block into a valid slot. Each action transparently includes its required wait.
  Green drop slots indicate supported insertion; invalid drops explain the constraint and change nothing.
- Reminder inserts after the first email and before an existing final wait/call; call inserts before End.
- Email cards may swap positions with other email cards; wait cards may swap with other wait cards.
  Email content/IDs swap while waits stay at their sequence positions; swapping waits separately changes timing. Call remains final. No structural change
  can move or remove eligibility, trigger or End. At least one email always remains.
- Remove an optional email/call together with its associated wait. Waits are edited or reordered,
  not left unattached. When two emails exist either may be removed; the remaining email is required.
- + buttons insert supported actions, Move earlier/later buttons provide keyboard reordering, and
  drag handles also use dnd-kit keyboard sensors/live announcements. All settings have labels.
- Builder, Audience preview and Execution history are separate tabs. Per-client timelines use step
  names/statuses and Asia/Singapore timestamps. Raw run/version IDs stay in troubleshooting details.
- Capture and clock controls appear only in mock-mode development sessions, inside a Development/testing
  disclosure. Normal gateway sessions and production builds do not expose simulation controls.
- Fixed/single-peer cards have no misleading drag handles; impossible earlier/later moves are disabled.
- Reset/load confirms replacement of unsaved work. Refresh warns and same-tab session recovery retains
  unfinished definitions/proposals, scoped to the signed-in user and template role; this is not a durable save.

AI proposals are independent of the draft. The proposed canvas highlights Added/Changed steps and lists
Removed steps. Settings are read-only until Apply. Apply changes only the manual draft; Discard leaves
it unchanged. Invalid proposals cannot be applied. Save and publication are distinct; unsaved/invalid
changes cannot publish. Model unavailability never disables manual structural or settings editing. Pending generation disables
the input and shows a spinner, “Generating proposal…” and a status message; fast fake replies can
finish before that feedback is noticeable.

## Generation and permissions

`POST /workflows/generate` accepts `{instruction,current?}` and returns `{definition,notes,provider}`.
Generated definitions are validated server-side and returned as version 2. Unsupported/ambiguous parts
must produce clarification (`definition:null`) rather than be silently omitted. Known forbidden targeting,
triggers, actions and permission changes are clarified before a model call. Invalid output gets one
correction attempt, then a validation error. Sanitised diagnostics retain a reference ID, attempt,
validation category, safe field path and structural summary without prompts, email text or arbitrary
model field values. A request-limit error is distinct from model unavailability. No client facts, repository or execution dependency is used.

The Outreach-owned Bedrock Converse adapter retains bounded tokens/timeouts and zero temperature.
The model is disabled by default. Demo `fake` mode supports only two documented exact fixture prompts,
including a two-email proposal, and is labelled LOCAL_FAKE_MODEL. It is forbidden in integrated mode.
Fake tests do not establish real prompt interpretation. Complete two-email and threshold-edit examples
guide generation; edits must preserve every unrequested value. The single correction receives the
controlled validation category and safe field paths alongside the original request/current draft.
The normal adapter defaults to disabled; the launcher defaults to fake. A live process permits five
requests, counting corrections, with 2,200 output tokens per call and no SDK retries. The latest live
results and their limits belong to [verification](workflow-verification.md).

Admins manage shared campaign/template configuration and have no client audience/history/execution
access. Agents copy shared templates and customise only workflows for their own clients. Shared templates
never execute. Source freshness and ownership follow the existing fail-closed authorization/publication
contract. Preview is authorised, shows inclusion/exclusion reasons and rendered samples of every email,
and performs no save, email dispatch or task creation.

## Runner, clock and controls

The only wired transport remains transactional local capture. An explicit tick or optional, disabled-by-
default in-process worker executes published definitions on existing compute/PostgreSQL. No additional
service, Step Functions, SQS or EventBridge is introduced.

Workflow/campaign locks serialize publication/control/retirement with execution; client locks are shared
with ordinary contact logging. Each email has a stable logical ID derived from run and step IDs, and a
unique SQL reservation. Cursor/progress/reservation/capture commit atomically. Concurrent workers and
restart recovery cannot create a second logical message or task for the same step. Serialization failures
may retry whole transactions. No external email is called from this capture transaction.

Every action rechecks current ownership, eligibility, consent/suppression, closure, campaign dates/criteria,
contact limits/caps and source freshness. There are no automated overrides. Permanent restrictions cancel
future work; temporary limits hold it until expiry. Recorded responses cancel outstanding waits, messages
and tasks under the same locks, including response-versus-dispatch races. Successful contact recorded
outside the workflow also stops future steps on the next pass.

Business days are Monday–Friday in the configured business zone (default Asia/Singapore), with public
holidays included. The sending date is excluded, preserving the sending wall-clock time. Each wait starts
on actual capture/acceptance of the preceding email. Catch-up may advance an elapsed wait, but the next
wait begins on the actual subsequent email capture, so outages never compress the next interval.
Runs expire at 45 calendar days after enrolment, even if some planned steps are still held. A 30-business-
day total does not guarantee completion when contact restrictions or outages delay actions.

Pause freezes enrolment/actions without extending expiry. Campaign retirement and sticky emergency
stop prevent further actions and cancel pending/task state on the next pass. Stop cannot resume; already
captured/accepted messages are not recalled. Integrated freshness still applies to runner passes.

A final task is work for the Agent, not a callback or proof of a completed call. Agents log actual calls
using the linked existing client profile. Manual response records an idempotent ordinary inbound Email
Connected attempt, links it to the latest captured message/run and cancels future work. Existing domain
rules intentionally apply to that recorded inbound contact, including engagement/callback effects.

## Delivery and external dependencies

QUEUED, CAPTURED, ACCEPTED, DELIVERED, FAILED and UNKNOWN remain distinct. The wired runner produces
local CAPTURED outcomes only. SES ACCEPTED is not delivery evidence. No exactly-once external delivery
is claimed, and ambiguous outcomes must never be blindly retried.

The SES transport adapter remains deliberately unregistered. Live enablement still requires an approved
owner-service recipient/sender/Reply-To contract (snapshots contain no email address), approved existing
infrastructure permissions/configuration, a separately committed remote reservation/receipt/reconciliation
path and live authorization/audit/Aurora/Bedrock acceptance. No Terraform or AWS changes are made here.

Per-client AI writing, talking points, writing profiles, AI judging, other lifecycle triggers and Phase 5
retirement remain outside scope. The [SES handover](workflow-ses-handover.md) owns the real-delivery
boundary and the teammate's outstanding integration work.

## Local sandbox boundary

The [workflow testing guide](workflow-testing.md) owns startup, manual fake/Bedrock testing and shutdown;
[testing](../testing.md) owns automated check commands. The Java demo entry point lives on the test
classpath and starts a disposable database plus a loopback Vite adapter from the service's dev tools.
The adapter is absent from normal frontend startup/build. Browser refresh restores synthetic Maya
and real local workflow HTTP routing. The workflow selector has its own complete synthetic campaign;
surrounding CRM screens retain separate sample fixtures. No workflow is published automatically.
Scheduled workers are disabled in the sandbox.

Normal workflow pages use product-facing publication, timing and empty-state copy. Raw provider labels,
model/region metadata, request-budget instructions and sandbox walkthroughs remain development-only.
Until SES integration is enabled, the normal page explains that real email delivery is unavailable;
captured messages are labelled as not sent. This UI separation does not enable delivery or scheduling.
