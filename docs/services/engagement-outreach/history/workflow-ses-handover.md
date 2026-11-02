# SES integration handover

> Historical. Check-in workflows, and with them any email delivery, have been removed from Engagement & Outreach. See the [service overview](../README.md).

SES delivery is a separate teammate-owned milestone. The workflow demo continues to capture email.
This document is a handover for review; it does not authorise infrastructure changes or sending.

## Repository status reviewed on 30 October 2026

Latest reviewed main revision: `cfee1d64`. SES is already represented elsewhere in the project:
foundation declares a persistent email sender identity, User Management has an SES notification
adapter, and Client Management has an SES client, delivery adapters and an email outbox dispatcher.
The checked-in dev configuration sets Client Management's `CRM_EMAIL_DISPATCHER_ENABLED=false`.
These are source/configuration findings, not proof of deployment, sender verification or live delivery.

Outreach still wires only `CapturedEmailAdapter`; its runner requires CAPTURED receipts and does not
accept SES ACCEPTED receipts as a replacement. Its `SesEmailAdapter` remains unregistered. The shared
sender identity and other services' sending code do not complete the Outreach integration below.
No team AWS account, Terraform state or real SES send was used to establish this review. Open teammate
PRs could not be checked: the GitHub connector cannot access the private repository and `gh` is absent.

## Existing application boundary

`EmailDeliveryPort` accepts a `Message` containing a logical UUID, recipient, sender, Reply-To,
subject and plain-text body. It returns a `Receipt` with status and optional provider message ID.
Statuses are QUEUED, CAPTURED, ACCEPTED, DELIVERED, FAILED and UNKNOWN. A delivery status never means
successful client contact.

`SesEmailAdapter` implements that port but is deliberately not a Spring bean. It sends UTF-8 plain text,
adds a `workflow-message` tag from the logical UUID and returns ACCEPTED when SES supplies a message ID.
Explicit client rejection is FAILED; timeouts, uncertain errors and missing IDs are UNKNOWN. The
supplied SDK client must disable retries. The tag is correlation metadata, not SES deduplication.

## Work required before wiring

- Agree the authoritative owner-service contract for current recipient email, approved sender and
  agent Reply-To. Workflow snapshots currently do not supply these addresses. Keep credentials backend-only.
- Confirm the intended account/region, sender identity, permissions, sandbox restrictions and test
  recipient allowlist with the AWS owner. Infrastructure remains in Terraform and requires its own approval.
- Implement a separate dispatcher that commits a logical per-step reservation before external sending,
  then persists/reconciles the receipt afterward. Do not put SES inside the capture runner's database
  transaction. Recheck current ownership, consent and contact restrictions before dispatch.
- Reconcile UNKNOWN without blind resend. Protect concurrent workers, restarts and response races;
  database uniqueness alone cannot guarantee exactly-once external email delivery.
- Define receipt/event handling for delivery, bounce and complaint outcomes with correlation and
  duplicate-event protection. SES acceptance is not proof of delivery or reading.
- Define response handling explicitly. Reply-To points at a mailbox; it does not automatically record
  a CRM response. The current workflow stops after an agent manually records a response.

## Acceptance to agree together

First test the transport with approved test addresses. Then separately test complete workflow dispatch,
receipt persistence, duplicate workers, uncertain sends, cancellation and contact restrictions.
Keep this acceptance separate from Bedrock generation, and from captured-email local checks.

The teammate owning SES should confirm whether their work includes only AWS setup, or also this
application dispatcher and receipt handling. The current implementation enables neither live sending
nor an automatic switch from captured delivery.
