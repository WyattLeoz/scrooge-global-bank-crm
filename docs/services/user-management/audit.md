# Centralized audit trail

User Management owns administrator audit reads and the existing KMS-encrypted DynamoDB table. Writes are centralized through the existing EventBridge bus, an encrypted SQS queue and the Python 3.13 audit-ingestion Lambda.

```text
service transaction -> local outbox -> EventBridge -> SQS -> audit-ingestion Lambda -> DynamoDB
                                                                              -> User Management admin API
```

All four services publish directly to EventBridge using their transactional outboxes. The lake (`crm.lake-exporter`) publishes its own actions too; see [the lake's audit events](../lake-exporter/api.md#audit-events). New case timeline events use the Case service's `audit_outbox`; migration V8 also queues the existing timeline history. The temporary `POST /internal/v1/audit-events` endpoint accepts older Client Management and Outreach releases: User Management validates the caller and event, removes payload content, and publishes safe metadata to the same bus. Retain that endpoint and its machine scopes during the compatibility period.

Events use detail type `CRM Audit Event` and one of the approved `crm.*` sources: `crm.user-management`, `crm.client-management`, `crm.client-request-case-management`, `crm.engagement-outreach` and `crm.lake-exporter` (read back as `LAKE_EXPORTER`). The contract carries identifiers, action, outcome, time, correlation and a digest only, plus two optional fields:

- `origin`, a code that says where an action came from when the actor alone does not (Case Desk: `AI_PROPOSED`, `AI_MODEL`, `STANDARD_REPLY`).
- `details`, an object of non-personal facts: at most 12 entries, each a whole number, true/false or a code of up to 200 characters with no spaces, so a sentence such as a question's text cannot be carried. The lake uses it for data versions, tables read and row counts.

The digest covers each optional field only when it is present, so older events keep their digests. The audit pages show `origin`, and an event's own page shows its `details`. The outcome is `SUCCEEDED`, `DENIED`, `FAILED` or `PARTIALLY_SUCCESSFUL`; only a transaction import run that kept some lines and rejected others ends partially successful, and User Management's own events never do. Notes, before/after values, message bodies and encrypted payloads are not stored by the new pipeline. Existing DynamoDB records remain readable and are not rewritten.

Field values stay with the service that owns the data, so personal details do not travel through EventBridge, SQS, Lambda logs and dead-letter queues, or sit in an append-only store that cannot be corrected or deleted. Client Management keeps the before and after values of client changes encrypted under the same event ID and decrypts one event for an Admin on request; see [Client Management audit records](../client-management/api.md#audit-records-admins).

Delivery is at least once. The Lambda uses a conditional write on `event_id`; an identical duplicate succeeds, while different content under the same ID is retried and eventually reaches the processing DLQ. EventBridge routing failures use a separate routing DLQ. The SQS age alarm fires at four minutes so operators have warning before the five-minute freshness target is missed.

When an audit event is missing, follow the event ID through the producer outbox, EventBridge rule metrics, routing DLQ, main queue age, Lambda logs, processing DLQ and DynamoDB. Redrive only after correcting the cause; do not edit or replace an existing audit record. The table's resource policy ([storage.tf](../../../terraform/environments/dev/storage.tf)) enforces this: it denies every principal, Admin roles included, `UpdateItem`, `DeleteItem`, `BatchWriteItem` and PartiQL updates and deletes. Writers only `PutItem` with a condition that the event ID is new. Changing the policy itself (`dynamodb:PutResourcePolicy`) is an IAM permission, so that change is visible in CloudTrail. `audit_deletion_protection` (off in dev) also refuses deletion of the table. Local unit and Terraform mock tests do not establish live delivery.

The dev Terraform root enables direct publishing for all services. Deploy the infrastructure before the service images. For local development, direct publishing is off by default: User Management keeps its existing DynamoDB adapter, Client Management and Outreach use the HTTP integration, and the Case service retains its audit outbox until a publisher is enabled. Run Lambda checks from `lambdas/audit-ingestion` with `python -m unittest discover -s tests -v`.

## Client Memory and reminders

The audit-ingestion Lambda takes any action matching `^[A-Z][A-Z0-9_]{2,79}$` from an approved source, and the admin API returns the action as recorded, so a new action needs no change here unless it comes through the compatibility endpoint.

- **Case Desk's Client Memory** (`crm.client-request-case-management`): `CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED` (the outcome as the reason code), `CASE_CLIENT_MEMORY_SPEECH_STARTED`, `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_READ` and `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED` (actor `system`, why as the reason code). See the [case service audit](../client-request-case-management/api.md#audit-actions).
- **Reminders** (`crm.client-management`): `CLIENT_REMINDER_COMPLETED`, `CLIENT_REMINDER_SNOOZED` and `CLIENT_REMINDER_REOPENED`. These are client events with an encrypted payload, so the compatibility endpoint's client action list includes them too.
- **System actor:** an action the CRM took on its own has the actor `system` (or `SYSTEM`), and the Audit pages show it as System rather than as a person.

## Failed sign-ins

`LOGIN_FAILED` (outcome `FAILED`) records a failed password or TOTP attempt on an existing CRM account. Its only source is Cognito's own user-activity log, which needs the user pool on the Plus feature plan with threat protection in audit-only mode:

```text
Cognito user-activity log -> CloudWatch log group -> subscription filter (SignIn, Fail)
  -> sign-in-events Lambda -> SQS sign-in-events -> User Management SignInEventPoller -> audit outbox
```

The [sign-in-events Lambda](../../../lambdas/sign-in-events/README.md) keeps only `eventId`, `userName`, `creationDate`, `eventResponse`, `challenges` and `riskDecision`. IP address, device and location stay in the log group and never reach the audit. User Management polls the queue when `CRM_SIGNIN_EVENTS_QUEUE_URL` is set (it needs `sqs:ReceiveMessage`, `DeleteMessage`, `ChangeMessageVisibility` and `GetQueueAttributes` on the queue, and `kms:Decrypt` on its key) and is off when it is blank. The poller looks `userName` up as a CRM user ID and records the event against that user as both actor and subject, dated at Cognito's `creationDate`, with idempotency key `login-failed:<eventId>`. The reason code is `PASSWORD_INCORRECT` (Password challenge failed), `MFA_CODE_INCORRECT` (MFA challenge failed), `BLOCKED_BY_RISK` (risk decision Block) or otherwise `SIGN_IN_FAILED`. A message naming no CRM user is deleted without a record. A message that cannot be read is left for SQS to move to the dead-letter queue.

What is and isn't guaranteed:

- Failed password or TOTP attempts on existing staff accounts are recorded from Cognito's own evaluation, usually within minutes. A browser cannot create or forge one: nothing the frontend sends becomes a failed-sign-in record.
- The record is not guaranteed complete. AWS delivers the user-activity log on a best-effort basis.
- An attempt with an unknown email has no user to record it against, so it produces no audit record. CloudTrail still has the `InitiateAuth` call, without a username.
- Cognito's own throttling of repeated failures is not recorded separately.
- A redelivered message, or a backlog processed after a rollback, converges on the first record.

## Session ends

`SESSION_ENDED` (outcome `SUCCEEDED`) records once per session that the session is over, after the server knows it: its 30-minute inactivity or 8-hour absolute deadline has passed. `SessionEndRecorder` sweeps every 60 seconds on every task, claiming up to 100 sessions at a time with `FOR UPDATE SKIP LOCKED`, and sets `crm_session.end_recorded_at` in the same transaction as the audit record (key `session-ended:<sessionId>`). It never changes a session's status or `termination_reason`. The reason code and time are:

- `PAGE_CLOSED`, dated when the page reported it went away, if that mark is still set;
- `ABSOLUTE_TIMEOUT`, dated at authentication plus 8 hours, if that deadline came first;
- otherwise `INACTIVITY_TIMEOUT`, dated at the last activity plus 30 minutes.

The mark comes from `POST /api/v1/me/session/page-hidden`, which the frontend sends as a keepalive request on `pagehide` (not when the page goes into the back/forward cache). It sets `page_hidden_at` only on a currently valid session and is not activity. Any later request on that session, from any service, clears the mark, so a reload is not a close. Sessions ended by logout or by an account-wide termination are skipped, because those operations have their own audit events. Set `CRM_SESSION_END_RECORDING_ENABLED=false` to stop the sweep on a task.

What is and isn't guaranteed:

- Every session that runs out gets exactly one end record, within about 31 minutes of its last activity, even with no page report (a crash or a killed mobile tab). If the environment was paused, the record comes later but is still dated at the true deadline.
- The page report only refines the cause and the time. A reload or a restored tab that makes any request before the deadline cancels it.
- A tab duplicated from another shares its session. If the original closes and the copy then sits idle with no requests until expiry, the record says `PAGE_CLOSED` although the copy was open.
- "Session ended" is not a logout: closing the page does not end the session early, and its tokens stay valid until a deadline.
- A session that a logout or account-wide termination ended gets no `SESSION_ENDED`, even if it had already expired before that termination ran.
- Sessions already over when migration V14 ran were marked as recorded without an event, so the first sweep does not flood the audit with old ends.
- During a rolling deployment, requests served by a previous-release task do not clear the mark, so a session active only on such tasks could be recorded as `PAGE_CLOSED`.

## References

- [User Management API contract](../../../services/user-management/openapi/user-management-v1.yaml)
- [Scope maintenance tool](../../../scripts/grant-shared-audit-scopes.sh): review its changes and obtain infrastructure approval before execution.
