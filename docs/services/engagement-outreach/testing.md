# Outreach testing

Automated checks use fake/mocked AI and captured email. Never run ordinary suites or evals against a
live Bedrock sandbox. For a user-driven session, use the [workflow testing guide](workflow-testing.md).
Record results against the exact revision; local mocks do not establish deployed/provider acceptance.

## Backend verification

Use Java 25 and a running Docker engine. Maven must also be on PATH: RealClientManagementHttpIT and
the optional StageDGatewayIT build Client Management through its POM. From `services/engagement-outreach/`:

```sh
env -u AWS_PROFILE -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN \
  AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null AWS_EC2_METADATA_DISABLED=true \
  CRM_OUTREACH_WORKFLOW_MODEL=disabled ./mvnw verify
```

This uses disposable PostgreSQL, not the Compose database or shared AWS data. Tests that need generated
proposals explicitly select fake models or mocks. WorkflowIT covers definition limits, saved versions,
permissions, cancellation, concurrent/restarted workers and duplicate protection. LogAttemptIT and
NightlyJobIT cover contact-rule/callback regressions. The complete suite owns additional contract,
authorisation, migration, publication and cross-service HTTP checks.

Snapshot regressions cover Client Management's document-verification states on the HTTP wire:
`PENDING_SUBMISSION`, `PROCESSING` and `MANUAL_REVIEW_REQUIRED` project to Outreach's `UNVERIFIED`.
Mixed approved/pending generations must publish atomically while inactive pending clients remain
suppressed from campaigns. Unknown states remain invalid. Worker diagnostic tests ensure failures
identify the stage without logging exception messages, credentials or source facts.

Optional real local HTTP/PostgreSQL/browser evidence, still using fake AI and captured delivery:

```sh
env -u AWS_PROFILE -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN \
  AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null AWS_EC2_METADATA_DISABLED=true \
  CRM_OUTREACH_WORKFLOW_MODEL=disabled ./mvnw \
  -Doutreach.workflow.evidence=true -Dtest=WorkflowDrafterTest,WorkflowModelAdapterTest \
  -Dit.test=WorkflowEvidenceIT verify
```

This requires frontend dependencies and a locally installed Playwright Chromium browser. The integration
fixture owns its backend, temporary Vite server and credentials. It captures editor changes through saved
structure, audience, publication, Ada's response and Ben's reminder/task. Evidence stays under `target/`.

## Frontend

The [frontend setup guide](../../frontend/setup.md) owns dependency installation, units, typecheck, lint
and build commands. With no sandbox occupying port 4317, run these feature browser checks from `frontend/`:

```sh
env -u WORKFLOW_SANDBOX_URL -u WORKFLOW_EVIDENCE_URL VITE_API_MODE=mock \
  npx playwright test e2e/workflow.spec.ts e2e/outreach.spec.ts --project=desktop
```

They cover structural editing, settings, Apply/Discard, invalid proposals, model-outage fallback,
unsaved-work recovery and desktop/mobile interactions with synthetic fixtures. They do not invoke models.
Pointer-drag checks run at tall and short desktop sizes. Their shared helper starts on a visible handle,
waits for the canvas to acknowledge pickup, then locates and hovers the current target before releasing.
Canvas drag-state attributes make pickup/hover observable without fixed sleeps or guessed drop coordinates.
The standalone sandbox scenarios in `workflow-evidence.spec.ts` are opt-in; never point the generation
scenario at live mode. The dedicated navigation scenarios make no generation requests.

## Evidence and load tools

[Workflow verification](workflow-verification.md) records the latest executed checks and live usage;
older backend records are indexed separately in the service overview. The
[load directory](../../../services/engagement-outreach/load/README.md) owns optional workload commands.
Read each tool's explicit endpoint and workload options; load results do not establish live-provider or
representative cloud performance. Do not tune fixtures merely to reproduce an old pass count.
