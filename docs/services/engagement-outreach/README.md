# Engagement & Outreach

Agents review clients, record contact outcomes, manage callbacks and work campaign audiences. Eligibility,
contact restrictions and priority are deterministic. Client/account facts come from Client Management;
User Management supplies current authorisation and the shared audit pipeline receives change metadata.
Recording contact does not send a message or create a bank transaction.

The app works with this service through **Follow-ups** (callbacks and recording contacts) and each
client's contact history. It no longer offers campaigns or check-in workflows; the service still
supports them, and the guides below describe them.

The AI-assisted Check-in workflow is a local captured-email milestone: describe a strategy, inspect an
AI proposal, edit, preview, save, publish and execute a fixed sequence. Four selected personal Bedrock
scenarios passed once on 30 October 2026. Real SES delivery and deployed workflow acceptance remain pending.

## Current guides

| Task | Guide |
| --- | --- |
| Start the workflow demo and test fake or personal Bedrock in Chrome | [Workflow testing walkthrough](workflow-testing.md) |
| Understand workflow rules, UI, storage and execution | [Workflow architecture](lifecycle-outreach.md) |
| Review dated workflow test results and live-call usage | [Workflow verification](workflow-verification.md) |
| Coordinate real email delivery with the SES owner | [SES integration handover](workflow-ses-handover.md) |
| Run the standalone service or configure integrated development | [Service setup](setup.md) |
| Run automated fake/model-mocked checks and local integration tests | [Testing](testing.md) |

Other CRM screens in the workflow sandbox use separate sample fixtures. See the testing walkthrough
for the exact synthetic boundary. Current AWS deployment and audit operations belong to
[cloud operations](../../cloud/operations.md) and the [shared audit guide](../user-management/audit.md).

## Design and contracts

- [Backend specification](spec.md): domain requirements and architecture rationale.
- [Accepted integration contract](checkpoint-2-contract.md): snapshot, freshness and service boundaries.
- [Architecture decisions](adr/README.md).
- [OpenAPI contract](../../../services/engagement-outreach/openapi/engagement-outreach-v1.yaml).

## Historical review records

These dated records preserve earlier evidence and decisions. They are not current startup instructions
or proof of deployed status; later cloud operations and the current guides supersede obsolete details.

- [Earlier backend verification](history/verification.md).
- [27 October acceptance](history/final-acceptance-2026-10-27.md).
- [Infrastructure-owner handoff](history/checkpoint-4-infrastructure-handoff.md).
- [Live-environment acceptance checklist](history/checkpoint-4-live-acceptance.md).
- [Earlier workflow reviews](history/workflow-reviews-2026-10.md).
