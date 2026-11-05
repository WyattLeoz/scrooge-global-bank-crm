# Feature 2: Client Profile Management

An Agent needs one trusted record per client, with a checked identity, before any account can be opened. Client Management keeps the client profile in Aurora, with the NRIC/FIN encrypted and indexed by a keyed hash. The Agent sends the client a link to a portal page, where the client uploads an identity document and a proof of address. A Lambda reads both files with Bedrock, Client Management compares what was read with the profile, and the client is either approved or held for a person to review. Every create, read, update, delete and verification is audited, and Admins can see the before and after values of each change.

## AWS view

![D2 Client Profile Management: AWS components and the numbered steps of the main flow](../diagrams/d2-client-profile.png)

The numbered steps in the picture follow the main flow below, in two parts: steps 1 to 6 are "Create a client and send the verification link" and steps 7 to 15 are "The client uploads, the documents are read and checked".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### Main flow, part 1: Create a client and send the verification link


The Agent's and the client's calls reach Client Management through CloudFront and the internal load balancer. The portal routes (`/api/v1/public/onboarding/*`) carry no staff token; the link's token is the only credential.

```mermaid
%% id: f2-create-and-send-link
sequenceDiagram
  autonumber
  actor Agent
  actor Client
  participant CM as Client Management
  participant DB as Aurora (client_management)
  participant SES as Amazon SES

  Note over Agent,CM: Staff and portal calls pass Edge (CloudFront → ALB)
  Agent->>CM: POST /api/v1/clients
  Note over CM: token + authorization check (S0a)<br>live re-check for a change
  CM->>DB: save client, NRIC encrypted + HMAC,<br>audit and email outbox rows
  Note over CM,DB: one transaction. CLIENT_CREATED with after values (S0b)
  Agent->>CM: POST /api/v1/clients/{id}/verification-link
  CM->>DB: retire old links and files,<br>save token hash, PENDING_SUBMISSION
  CM->>SES: send email with the portal link
  SES-)Client: link to /onboard/verify, valid 48 hours
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent submits the new-client form. The load balancer sends `/api/v1/clients` to Client Management. | `frontend/src/pages/clients/ClientFormPage.tsx#ClientFormPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#createClient` · `terraform/environments/dev/services.tf#client-management` |
| 2 | Client Management re-checks the Agent with User Management, validates the profile, refuses a duplicate email, phone or NRIC in the legal entity (409), and saves the client as `INACTIVE`/`UNVERIFIED`. The NRIC is stored encrypted and as an HMAC under a separate key. The audit row (field values encrypted) and the "profile created" email intent are written in the same transaction. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#createClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/NricProtector.java#NricProtector` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/PostgresAuditOutboxAdapter.java#append` |
| 3 | The Agent asks for a verification link from the client's page. | `frontend/src/pages/clients/ClientDetailPage.tsx#ClientDetailPage` · `frontend/src/api/clientManagement.ts#resendVerificationLink` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#createVerificationLink` |
| 4 | Earlier unused links are marked used and earlier files rejected. A new random token is made; only its hash is stored, with a 48-hour expiry. The client moves to `PENDING_SUBMISSION`. An email intent without the link is also written to the outbox. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#createAndSendMagicLink` |
| 5 | Client Management sends the email with the link through SES directly, inside the request. A send failure is logged and does not fail the request. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/SesOnboardingNotificationAdapter.java#sendDirectMagicLinkEmail` |
| 6 | The client receives `https://<edge domain>/onboard/verify?token=...`. | `terraform/environments/dev/services.tf#CRM_ONBOARDING_PORTAL_URL` · `frontend/src/App.tsx#ClientDocumentUploadPage` |

### Main flow, part 2: The client uploads, the documents are read and checked

```mermaid
%% id: f2-upload-read-verify
sequenceDiagram
  autonumber 7
  actor Client
  participant CM as Client Management
  participant DB as Aurora (client_management)
  participant S3 as S3 documents bucket
  participant Q as SQS
  participant Reader as document-reader Lambda
  participant BR as Bedrock (Nova Pro)

  Client->>CM: POST /api/v1/public/onboarding/{token}/documents
  Note over CM: no staff token. The token hash must match<br>an unused, unexpired link
  CM->>S3: put ID and address files under onboarding/
  CM-)Q: one read request per file to document-reads
  Note over CM,DB: two PENDING document rows, client PROCESSING, link used
  Q->>Reader: deliver one request (batch of 1)
  Reader->>S3: get the file
  Reader->>BR: extract fields and the NRIC/FIN
  alt Bedrock throttled, unavailable or timed out
    Note over Q,Reader: message goes back on the queue.<br>After 5 receives it moves to the dead-letter queue
  end
  Reader-)Q: reading to client-onboarding-readings
  CM->>Q: poll client-onboarding-readings every 5 s
  CM->>DB: hash the NRIC, run the checks, save results
  alt every check passes (kind, name, date of birth, expiry, NRIC, address)
    Note over CM,DB: APPROVED and ACTIVE.<br>CLIENT_VERIFIED, outcome SUCCESS (S0b)
  else any check fails or is unknown
    Note over CM,DB: MANUAL_REVIEW_REQUIRED.<br>CLIENT_VERIFIED, outcome FAILED (S0b)
  end
```

| Step | What happens | Code |
|---|---|---|
| 7 | The portal page checks the token (`GET /api/v1/public/onboarding/{token}`) and then uploads both files as one multipart request. The load balancer sends the public route to Client Management, and Spring Security lets it through without a staff token. | `frontend/src/pages/onboarding/ClientDocumentUploadPage.tsx#ClientDocumentUploadPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/PublicOnboardingController.java#submitDocuments` · `terraform/environments/dev/services.tf#public-onboarding` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/SecurityConfig.java#/api/v1/public/onboarding/*/documents` |
| 8 | Client Management checks type and size (PDF up to 4.5 MB, images up to 3.75 MB) and stores each file under `onboarding/<client>/` in the KMS-encrypted documents bucket. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#submitDocuments` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/AwsOnboardingPipelineAdapter.java#store` · `terraform/environments/dev/documents.tf#aws_s3_bucket_server_side_encryption_configuration` |
| 9 | Client Management itself sends one `{bucket, key}` read request per file to `document-reads`. S3 events are not used for this prefix: the bucket notification covers `cases/` only. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/AwsOnboardingPipelineAdapter.java#requestRead` · `terraform/environments/dev/documents.tf#aws_s3_bucket_notification` |
| 10 | The event source mapping hands the Lambda one message at a time, at most 5 at once. | `terraform/environments/dev/documents.tf#aws_lambda_event_source_mapping` · `lambdas/document-reader/reader/handler.py#handler` |
| 11 | The reader checks the file's type and size, then reads it. A file that is gone or unsupported gets a `FAILED` or `UNSUPPORTED` reading instead. | `lambdas/document-reader/reader/handler.py#read_into` |
| 12 | For an `onboarding/` key the reader asks Nova Pro for the document fields and the NRIC/FIN, and validates the NRIC check letter. A transient Bedrock error re-raises so the message is retried. | `lambdas/document-reader/reader/extract.py#read_onboarding` · `lambdas/document-reader/reader/nric.py#validate` · `lambdas/document-reader/reader/handler.py#transient` |
| 13 | The reading (fields, plus `identityNumber` and `identityNumberStatus` at the top level) goes to `client-onboarding-readings`, which is encrypted with the main KMS key. | `lambdas/document-reader/reader/handler.py#process` · `terraform/environments/dev/documents.tf#client-onboarding-readings` |
| 14 | A scheduled poller in each Client Management task long-polls the readings queue and deletes a message only after it is applied. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/OnboardingReadingsPoller.java#poll` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/AwsOnboardingPipelineAdapter.java#pollReadings` |
| 15 | The reading is stored on its document row. The NRIC read from an ID document is kept only as an HMAC and last 4. Once both files are read, the checks run: document kind, name, date of birth, expiry, NRIC HMAC equal to the profile's, and the address document's checks. All pass: the client is `APPROVED` and `ACTIVE`. Anything else: `MANUAL_REVIEW_REQUIRED`. Either way a `VERIFY` audit row is written. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#applyReading` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/OnboardingChecks.java#evaluate` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/NricEvidence.java#check` |


A client held for review is approved by a person: the Agent's "verify" action posts to `POST /api/v1/clients/{id}/verification-reviews`, which records the review, approves the client and writes a `VERIFY` audit row and a "verification changed" email (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/VerificationReviewService.java#submit`).

### Alternative flow: Delete a client

```mermaid
%% id: f2-delete-client
sequenceDiagram
  autonumber
  actor Agent
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant DB as Aurora (client_management)

  Agent->>Edge: DELETE /api/v1/clients/{id}
  Edge->>CM: forward
  Note over CM: token + authorization check (S0a)<br>live re-check for a change
  CM->>DB: lock the Agent's own client row, not deleted
  alt account opening in progress (live reservation)
    CM-->>Agent: 409
  else client still has an open account
    CM-->>Agent: 409
  else
    CM->>DB: set lifecycle DELETED and deletedAt (row kept)
    CM->>DB: append DELETE audit row with the removed values (encrypted)
    CM->>DB: append "profile deactivated" email
    Note over CM,DB: one transaction. CLIENT_DELETED (S0b)
    CM-->>Agent: 204
  end
  Note over CM: later reads, lists and updates treat the client as not found
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The delete button on the client page. | `frontend/src/api/clientManagement.ts#remove` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#deleteClient` |
| 3 | The row lock is held until commit, so a concurrent account opening waits and then sees `DELETED`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#deleteClient` |
| 4–5 | Deletion is refused while an account-creation reservation is live or an account is open. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientReservationService.java#hasActiveReservations` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/RepositoryActiveAccountQuery.java#hasActiveAccounts` |
| 6 | Soft delete: the row and its encrypted NRIC stay in Aurora. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Client.java#softDelete` |
| 7–9 | The audit row keeps every field value the record held, so an Admin can see what was removed. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Client.java#profileFields` |

A soft-deleted client's data stays in Aurora. Removing it is a separate step, erasure.

## Audit actions

Names are as they appear in the shared audit log. Client Management maps its own `AuditAction` values to these names when it delivers them (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuditAdapter.java#CLIENT_CREATED`).

| Action | When | Where emitted |
|---|---|---|
| `CLIENT_CREATED` | A client is created. The record keeps every field's value. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#createClient` |
| `CLIENT_READ` | A client profile is opened, or an Admin opens an audit record's changes. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#getClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientAuditRecordService.java#get` |
| `CLIENT_UPDATED` | A profile changes. The record keeps each field's before and after. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#updateClient` |
| `CLIENT_DELETED` | A client is soft-deleted. The record keeps the removed values. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#deleteClient` |
| `CLIENT_VERIFIED` | The automatic checks finish (outcome `SUCCESS` when approved, `FAILED` when held for review), or a person records a review. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#appendAuditEvent` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/VerificationReviewService.java#submit` |
| `CLIENT_AUTHORIZATION_CHECKED` | An account action is refused for a client (not eligible, or no access). | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/AuthorizationAuditRecorder.java#record` |
| `ACCOUNT_CREATED` | An account is opened. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountCreationStore.java#ACCOUNT_CREATED` |
| `ACCOUNT_DELETED` | An account is soft-deleted. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountService.java#ACCOUNT_DELETED` |
| `ACCOUNT_READ`, `ACCOUNTS_LISTED` | One account, or a client's accounts, are read. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountService.java#ACCOUNT_READ` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountService.java#ACCOUNTS_LISTED` |

Sending a verification link and uploading documents write no audit row of their own; the outcome appears as `CLIENT_VERIFIED`.

## NFR notes

- **Security: NRIC.** The NRIC/FIN is stored encrypted, and compared only through an HMAC keyed per legal entity, with the HMAC key in a separate Secrets Manager secret from the encryption key (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/NricProtector.java`, `terraform/environments/dev/services.tf#CRM_NRIC_INDEX_KEY`). The reader sends the number it read only on `client-onboarding-readings`, which uses the main KMS key (`terraform/environments/dev/documents.tf#client-onboarding-readings`), and never logs it (`lambdas/document-reader/reader/handler.py`).
- **Security: documents.** The documents bucket blocks public access, refuses non-TLS requests and is encrypted with the main KMS key. Client Management may only put and get under `onboarding/`, and the reader may only read (`terraform/environments/dev/documents.tf#aws_s3_bucket_policy`, `terraform/environments/dev/services.tf#onboarding`). Files are deleted after `var.document_retention_days` (`terraform/environments/dev/documents.tf#aws_s3_bucket_lifecycle_configuration`).
- **Security: the portal link.** Only the SHA-256 of the token is stored, a link works once and for 48 hours, and a new link retires the old one (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientVerificationToken.java#hashToken`). The SES adapter logs neither the link nor the address (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/SesOnboardingNotificationAdapter.java#sendDirectMagicLinkEmail`). Two weaknesses remain: the raw token is returned to the Agent in the API response (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/dto/CreateVerificationLinkResponse.java`), and the token is in the URL path of the portal API calls.
- **Security: audit values.** Before and after values are kept only in Client Management, AES-GCM encrypted under a key from Secrets Manager (`terraform/environments/dev/services.tf#CRM_CRYPTO_SECRET_KEY`). The shared audit log holds who, what and when. Only Admins in the event's legal entity can decrypt a record, and each look is itself audited (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientAuditRecordService.java#get`).
- **Consistency: outboxes.** Profile changes, their audit rows and their email intents commit in one Aurora transaction, and dispatchers deliver them later (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditOutboxDispatcher.java#dispatchPendingAuditEvents`, `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/EmailOutboxDispatcher.java#dispatchPendingEmails`). The email carrying the link is the exception: it is sent directly to SES inside the request, and a failure is only logged.
- **Consistency: concurrent edits.** Updates need the current `recordVersion` (409 otherwise). Deletion locks the client row, and account opening takes a reservation, so a client cannot be deleted while an account is being opened (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#deleteClient`). Nothing on main processes the reservation-commit rows (`account_reservation_commit_outbox`); the reservation simply lapses after 30 seconds.
- **Consistency: onboarding pipeline.** The read requests are sent before the upload's transaction commits. A reading that arrived before the commit would find no document row; `applyReading` would return and the poller would delete the message (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#applyReading`). The Bedrock read normally takes far longer than the commit. A failed S3 put or SQS send is logged and swallowed (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/AwsOnboardingPipelineAdapter.java#requestRead`); the client then stays in `PROCESSING` until the Agent sends a new link.
- **Availability.** Each service runs two ECS tasks (`terraform/modules/ecs-service/main.tf#desired_count`), and both poll the readings queue; a message is deleted only after it is applied, and the 120-second visibility timeout lets the other task retry it. Bedrock outages and throttling leave the read request on `document-reads`, which dead-letters after 5 receives (`terraform/modules/sqs/main.tf#maxReceiveCount`). A file the model cannot read becomes a `FAILED` reading, and the client goes to manual review, so the AI is never on the path to an approval it did not earn.
- **Scalability.** The reader takes one file per invocation and at most 5 at once, which keeps Bedrock calls within quota (`terraform/environments/dev/documents.tf#aws_lambda_event_source_mapping`). Client lists are paged (at most 100 per page) and scoped by legal entity and owner in the query (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientSearchSpecification.java`).
- **Dependency failures.** Client Management's calls to User Management go through Resilience4j circuit breakers. An open breaker fails closed: an access check returns 503, never "allowed" (`services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/resilience/CircuitBreakerConfiguration.java`, [overview](../overview.md)).
