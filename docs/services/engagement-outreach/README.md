# Engagement & Outreach

Spring Boot service for client engagement, contact history, callbacks and campaign targeting. Eligibility and priority use deterministic rules; recording contact does not send a message or create a bank transaction.

The application and integrated-development seeding are implemented. AWS wiring is checked in; live Cognito, shared-audit and Aurora acceptance is separate. Synchronization defaults off until the approved operational enablement.

Audit delivery now publishes metadata from the existing event outbox directly to EventBridge. The [centralized audit guide](../user-management/audit.md) supersedes the older HTTP delivery details in the retained specifications and handoff records.

## Run and verify

- [Local setup and required configuration](setup.md)
- [Tests and load tools](testing.md)
- [Dated final acceptance record](final-acceptance-2026-10-27.md)
- [Cloud deployment](../../cloud/operations.md)

## Requirements and design

- [Original backend specification](spec.md): domain rules, quality targets, architecture rationale and CS301 traceability.
- [Accepted integration contract](checkpoint-2-contract.md): supersedes older snapshot/freshness assumptions in the spec.
- [Architecture decisions](adr/README.md)
- [Infrastructure configuration handoff](checkpoint-4-infrastructure-handoff.md) and [live acceptance checklist](checkpoint-4-live-acceptance.md): retain the original dated review context.
- [Earlier verification record](verification.md): historical evidence, not current test results.

The [OpenAPI contract](../../../services/engagement-outreach/openapi/engagement-outreach-v1.yaml) remains beside source. Design/reference documents are distinct from the concise setup and cloud operations guides.
