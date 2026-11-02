# Test the Check-in workflow

> Historical. Check-in workflows have been removed from Engagement & Outreach, so these steps no longer work. See the [service overview](../README.md).

This is the owner guide for starting the local workflow sandbox, testing it in Chrome and stopping it.
The backend, workflow database and execution are real local code. Maya, the campaign and four clients
are synthetic. Other CRM screens use separate sample data; their activity is not synchronised with the
workflow database. All emails are captured locally. SES is not enabled.

The [verification record](workflow-verification.md) contains completed checks, not a running session.
The 30 October live pass finished with four calls and its sandbox was stopped. A new manual pass must
keep one ledger with **at most five generation requests total, including corrections and failures**.
Do not reset the budget by restarting. One Generate click may use two requests. Each request has a
2,200-output-token ceiling; input tokens also contribute to usage. Record any other billable model
invocations separately. This walkthrough requires no background calls, evaluations or parallel requests.

## 1. Prepare your computer

Open Docker Desktop and wait for its engine. Use Java 25, frontend dependencies and Node.js (24 is
recommended by the frontend guide). From your repository root:

```sh
cd /Users/dev/Documents/GitHub/project-2026-27T1-G1-T6
git branch --show-current
export JAVA_HOME=/opt/homebrew/opt/openjdk@25
export PATH="$JAVA_HOME/bin:$PATH"
```

Expected branch: `feat/outreach-workflow`. Preserve uncommitted work. Install frontend dependencies
only when missing or changed:

```sh
(cd frontend && npm ci)
```

Stop a previous workflow sandbox with Ctrl+C in its own terminal before starting another on port 4317.
Stopping the launcher removes its disposable workflow database, so record any evidence you want first.
Do not stop unrelated services or delete Compose volumes.

## 2. Choose fake or personal Bedrock generation

### Free fake session

No AWS login is needed. From the repository root:

```sh
unset CRM_OUTREACH_WORKFLOW_MODELID CRM_OUTREACH_WORKFLOW_REGION
CRM_OUTREACH_WORKFLOW_MODEL=fake bash services/engagement-outreach/dev/workflow-demo.sh
```

Fake generation recognises the exact two-email example in step 4 and the simple fixture below only.
Use the manual editor for other changes; fake responses do not establish model understanding.

> Check in with clients with no successful contact for six months, email them, wait five business days, then create a call task if no response is recorded.

### Personal Bedrock session

Use **only** profile `jason-personal`, account `991346237595`, region `ap-southeast-2` and model
`amazon.nova-pro-v1:0`. These are personal acceptance settings, not shared deployment configuration.
Do not fall back to the default profile, another region or another model. If access fails, stop and
inspect the error; do not change permissions, subscriptions, plans or account configuration.

The named profile selects your authenticated AWS identity; it does not make this account the project's
global default. The CLI is used for login and read-only checks, while the backend's Java SDK uses that
profile for generation. The startup command scopes profile, region and live mode to its process; it
does not rewrite your default profile, shared AWS resources or deployment settings. Normal AWS login
refreshes local session credentials. Merging the code does not configure the shared environment to use
your personal account.

In Terminal, remove stale environment credentials that could override the selected profile:

```sh
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN
aws sts get-caller-identity --profile jason-personal --region ap-southeast-2 --no-cli-pager
```

Expected: `Account` is **991346237595**. If the session expired, complete your normal browser login:

```sh
aws login --profile jason-personal
```

Repeat the identity check afterward. Do not paste credentials or tokens into the application or chat.
Then check model availability without generating content:

```sh
aws bedrock get-foundation-model-availability \
  --profile jason-personal \
  --region ap-southeast-2 \
  --model-id amazon.nova-pro-v1:0 \
  --no-cli-pager
```

Expected: `authorizationStatus=AUTHORIZED`, `agreementAvailability.status=AVAILABLE`,
`entitlementAvailability=AVAILABLE` and `regionAvailability=AVAILABLE`. Listing or availability alone
does not establish successful invocation. See the [AWS command reference](https://docs.aws.amazon.com/cli/latest/reference/bedrock/get-foundation-model-availability.html).

Only after those checks pass, start the sandbox and capture a fresh local log:

```sh
mkdir -p services/engagement-outreach/target
outreach_session_dir="$(mktemp -d services/engagement-outreach/target/manual-bedrock.XXXXXX)"
printf 'Keep this session log: %s/backend.log\n' "$outreach_session_dir"
set -o pipefail
env -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN \
  AWS_PROFILE=jason-personal AWS_REGION=ap-southeast-2 \
  CRM_OUTREACH_WORKFLOW_MODEL=bedrock \
  CRM_OUTREACH_WORKFLOW_MODELID=amazon.nova-pro-v1:0 \
  CRM_OUTREACH_WORKFLOW_REGION=ap-southeast-2 \
  bash services/engagement-outreach/dev/workflow-demo.sh \
  2>&1 | tee "$outreach_session_dir/backend.log"
```

The live configuration applies only to this command. Do not publish full logs or commit anything
under `target/`. Keep the terminal running and note the printed session log path.

## 3. Open Chrome and confirm the mode

Wait for `WORKFLOW SANDBOX READY`. Open:

**http://127.0.0.1:4317/app/outreach/workflows**

Expected: synthetic Maya is signed in and **Synthetic Check-in** is selected.
Fake mode says **Local fake AI · local captured email only**. Bedrock mode must say
**Real Bedrock generation · local captured email only**, model **amazon.nova-pro-v1:0** and region
**ap-southeast-2**. Stop if the mode/model/region is wrong.

The launcher starts disposable PostgreSQL 17.7, the actual Outreach backend and its local Vite adapter.
Other CRM pages retain complete browser mock fixtures. Normal frontend startup alone does not start
this backend. Opening the URL, typing, previewing and executing captured work do not invoke Bedrock.
The synthetic local backend session lasts 12 hours; this is separate from AWS authentication.

## 4. Generate and inspect

In Bedrock mode, use these in order, checking the backend counter before every Generate click:

1. **Simple flow:**

   > Create a Check-in workflow for clients with no successful contact for six months. Send one template email, wait four business days, then create a call task if no response is recorded, then End. No second email.

   Expected: eligibility → email → wait 4 business days → call task → End.
   Inspect, Apply and Save draft. Refresh and verify the saved settings.

2. **Two-email flow** (also the exact fake-mode example):

   > Check in after six months without successful contact. Send an email, wait three business days, send a second email if no response is recorded, wait five business days, then create a call task if no response is recorded.

   Expected: eligibility → email → wait 3 business days → reminder → wait 5 business days → call task → End.
   Inspect, Apply and Save draft. Keep this definition for the execution walkthrough.

3. **One-setting edit**, Bedrock only, if budget remains:

   > Change only noSuccessfulContactMonths from 6 to 9 in the current workflow. Preserve every step, ID, name, email subject and body, wait duration and other setting exactly.

   Expected: threshold becomes nine; every other field is unchanged. Inspect, then **Discard** to keep
   the saved six-month workflow for the audience fixture. Apply/Discard is required before generating again.

4. **Unsupported action**, Bedrock only, if budget remains:

   > Add a postal letter after the call task. Preserve the rest of the current workflow.

   Expected: clarification and no applicable workflow; no unsupported action is silently substituted.
   Discard the clarification before continuing with the saved draft.

Generation must not save, publish or execute. Apply changes only the draft; Discard preserves it.
While a request is pending the button shows **Generating proposal…**, a spinner and a status message.
Fake generation can finish before this is noticeable. Do not refresh or click repeatedly while waiting.
Stop at five calls even if a scenario is incomplete. Do not spend a remaining call merely to use the cap.

## 5. Edit, preview, save and publish

Use the saved six-month two-email definition with waits of three and five business days.

1. Select an email and edit its subject, keeping valid merge fields such as `{firstName}`.
2. Try insertion/removal and reordering, then restore that sequence. Removing an action removes its
   preceding wait. Email swaps preserve wait positions; swapping waits moves the timing separately.
   Fixed or single-peer cards have no drag handles; + and Move earlier/later provide alternatives.
3. Open **Audience preview → Preview my audience**. Ada and Ben should be **Included**;
   Recent and Suppressed should be **Excluded**, with reasons. Inspect the rendered email samples.
4. Return to **Builder → Save draft**. Refresh and reopen **My workflow** if needed. The subject,
   steps and waits must survive. Unsaved work can recover in the same browser tab; Save is durable
   only for this running sandbox. Reset/load asks before replacing unsaved work.
5. Click **Publish saved version**. Expect a publication confirmation explaining that existing runs
   keep their original version. Publication itself sends nothing.

Existing runs keep the version with which they started. Later draft edits and new publications do
not rewrite those runs. Unsaved or invalid changes cannot be published.

There is one workflow per campaign per agent, with one editable draft. Saving a second proposal
updates that draft; it does not create another named draft in the picker. Only publication creates an
immutable version. The picker is not a history of every Save click.

## 6. Execute: Ada responds, Ben needs follow-up

1. Open **Execution history → Development / testing · captured email only**.
2. Click **Run due work (capture only)**. Ada and Ben each get one captured email and enter WAITING.
   Recent and Suppressed get no runs. Expand the captured emails to inspect rendered content.
3. On Ada, click **Record email response**. Expect RESPONDED; her future reminder/call work is cancelled.
   This is an agent recording a response, not automatic mailbox detection.
4. Click **Advance demo clock 8 days**, wait for confirmation, then **Run due work**.
   Only Ben receives the reminder and begins the next wait.
5. Advance eight days again, wait for confirmation, then run due work. Only Ben reaches **TASK OPEN**.
6. Run due work again and refresh history. No additional email or task should appear.

| Final result | Expected |
| --- | --- |
| Runs | 2: Ada and Ben |
| Captured emails | 3: Ada one, Ben two |
| Recorded responses | 1: Ada |
| Open follow-up tasks | 1: Ben |
| Real emails or calls | 0 |

Waits use Monday–Friday in Asia/Singapore, include public holidays and start from the actual preceding
capture. Advancing time makes work due; the button processes it. Runs expire after 45 calendar days.
The final task is work for an agent, not a completed call or a callback appointment.

You may inspect Campaigns and Clients in the sidebar, then return to the workflow. Those sample
screens do not share this database's four clients, captures or follow-up activity. On a narrow window,
use **Open navigation** and scroll the workflow sequence to reach End. Pause/Resume is reversible;
**Emergency stop** is permanent for that workflow, so test it last.

## 7. Count calls and inspect errors

Monitor the launcher terminal or its fresh session log for **Workflow Bedrock request n/5**.
Every correction and failed invocation consumes a slot. Completion lines contain input/output/total
token usage and stop reason. Missing usage is unknown, not zero. Keep a separate row for each call:

| Call | Purpose | Model | Region | Input tokens | Output tokens | Result |
| --- | --- | --- | --- | --- | --- | --- |
| 1–5 | Initial or correction | amazon.nova-pro-v1:0 | ap-southeast-2 | From log | From log | Pass/error/clarification |

If generation fails, retain the displayed Diagnostic ID and find its `Workflow generation diagnostic=`
log entries. Categories identify JSON/envelope/notes/definition errors, request-limit exhaustion or
model unavailability. Safe field paths and step-type metadata help explain validation failures without
logging raw prompts, model output or email text. Do not enable verbose/debug logging to investigate.
Inspect the failure or use the manual editor; do not repeatedly retry. Ordinary tests and evaluations
must use fake/mocked AI and must not target this live sandbox.

## 8. Stop and restore fake mode

In the launcher terminal press **Ctrl+C**. It stops its frontend/backend and removes its disposable
database. Save the session log and any screenshots you need before stopping. Do not reuse an old PID.

```sh
unset CRM_OUTREACH_WORKFLOW_MODELID CRM_OUTREACH_WORKFLOW_REGION
export CRM_OUTREACH_WORKFLOW_MODEL=fake
```

The normal launcher defaults to fake and the integrated backend defaults to disabled. Live settings
were command-scoped. A fake restart gives a fresh fixture; a restart never authorises extra live calls.

If startup fails: start Docker when its engine is unavailable, check Java 25/dependencies, or stop the
previous task-owned sandbox if port 4317 is occupied. Stop on AWS identity/access failures. This guide
does not require SES, shared data writes, deployment or infrastructure changes.
