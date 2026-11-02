# Centralized audit trail

User Management owns administrator audit reads and the existing KMS-encrypted DynamoDB table. Writes are centralized through the existing EventBridge bus, an encrypted SQS queue and the Python 3.13 audit-ingestion Lambda.

```text
service transaction -> local outbox -> EventBridge -> SQS -> audit-ingestion Lambda -> DynamoDB
                                                                              -> User Management admin API
```

All four services publish directly to EventBridge using their transactional outboxes. New case timeline events use the Case service's `audit_outbox`; migration V8 also queues the existing timeline history. The temporary `POST /internal/v1/audit-events` endpoint accepts older Client Management and Outreach releases: User Management validates the caller and event, removes payload content, and publishes safe metadata to the same bus. Retain that endpoint and its machine scopes during the compatibility period.

Events use detail type `CRM Audit Event` and one of the approved `crm.*` sources. The contract carries identifiers, action, outcome, time, correlation and a digest only. Notes, before/after values, message bodies and encrypted payloads are not stored by the new pipeline. Existing DynamoDB records remain readable and are not rewritten.

Field values stay with the service that owns the data, so personal details do not travel through EventBridge, SQS, Lambda logs and dead-letter queues, or sit in an append-only store that cannot be corrected or deleted. Client Management keeps the before and after values of client changes encrypted under the same event ID and decrypts one event for an Admin on request; see [Client Management audit records](../client-management/api.md#audit-records-admins).

Delivery is at least once. The Lambda uses a conditional write on `event_id`; an identical duplicate succeeds, while different content under the same ID is retried and eventually reaches the processing DLQ. EventBridge routing failures use a separate routing DLQ. The SQS age alarm fires at four minutes so operators have warning before the five-minute freshness target is missed.

When an audit event is missing, follow the event ID through the producer outbox, EventBridge rule metrics, routing DLQ, main queue age, Lambda logs, processing DLQ and DynamoDB. Redrive only after correcting the cause; do not edit or replace an existing audit record. Local unit and Terraform mock tests do not establish live delivery.

The dev Terraform root enables direct publishing for all services. Deploy the infrastructure before the service images. For local development, direct publishing is off by default: User Management keeps its existing DynamoDB adapter, Client Management and Outreach use the HTTP integration, and the Case service retains its audit outbox until a publisher is enabled. Run Lambda checks from `lambdas/audit-ingestion` with `python -m unittest discover -s tests -v`.

## References

- [User Management API contract](../../../services/user-management/openapi/user-management-v1.yaml)
- [Scope maintenance tool](../../../scripts/grant-shared-audit-scopes.sh): review its changes and obtain infrastructure approval before execution.
