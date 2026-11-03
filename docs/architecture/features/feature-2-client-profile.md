# Feature 2: Client Profile Management

An Agent needs one trusted record per client, with a checked identity, before any account can be opened. Client Management keeps the client profile in Aurora, with the NRIC/FIN encrypted and indexed by a keyed hash. The Agent sends the client a link to a portal page, where the client uploads an identity document and a proof of address. A Lambda reads both files with Bedrock, Client Management compares what was read with the profile, and the client is either approved or held for a person to review. Every create, read, update, delete and verification is audited, and Admins can see the before and after values of each change.

## AWS view

![D2 Client Profile Management: AWS components and the numbered steps of the main flow](../diagrams/d2-client-profile.png)

The numbered steps in the picture follow the main sequence diagram below, "Create a client, then verify their identity".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### Create a client, then verify their identity

The Agent's and the client's calls reach Client Management through CloudFront and the internal load balancer. The portal routes (`/api/v1/public/onboarding/*`) carry no staff token; the link's token is the only credential.

```mermaid
%% id: f2-create-and-verify-client
sequenceDiagram
  autonumber
  actor Agent
  actor Client
  participant CM as Client Management
  participant DB as Aurora (client_management)
  participant SES as Amazon SES
  participant S3 as S3 documents bucket
  participant Q as SQS
  participant Reader as document-reader Lambda
  participant BR as Bedrock (Nova Pro)

  Note over Agent,CM: Staff and portal calls pass Edge (CloudFront → ALB)
  Agent->>CM: POST /api/v1/clients
  Note over CM: token + authorization check (S0a)<br>live re-check for a change
  CM->>DB: save client, NRIC encrypted + HMAC,<br>audit and email outbox rows
  Note over CM,DB: one transaction. CLIENT_CREATED with after values (S0b)
  Agent->>CM: POST /api/v1/clients/{id}/verification-link
  CM->>DB: retire old links and files,<br>save token hash, PENDING_SUBMISSION
  CM->>SES: send email with the portal link
  SES-)Client: link to /onboard/verify, valid 48 hours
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
| 1 | The Agent submits the new-client form. The load balancer sends `/api/v1/clients` to Client Management. | `frontend/src/pages/clients/ClientFormPage.tsx#ClientFormPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#createClient` · `terraform/environments/dev/services.tf#client-management` |
| 2 | Client Management re-checks the Agent with User Management, validates the profile, refuses a duplicate email, phone or NRIC in the legal entity (409), and saves the client as `INACTIVE`/`UNVERIFIED`. The NRIC is stored encrypted and as an HMAC under a separate key. The audit row (field values encrypted) and the "profile created" email intent are written in the same transaction. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#createClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/NricProtector.java#NricProtector` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/PostgresAuditOutboxAdapter.java#append` |
| 3 | The Agent asks for a verification link from the client's page. | `frontend/src/pages/clients/ClientDetailPage.tsx#ClientDetailPage` · `frontend/src/api/clientManagement.ts#resendVerificationLink` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#createVerificationLink` |
| 4 | Earlier unused links are marked used and earlier files rejected. A new random token is made; only its hash is stored, with a 48-hour expiry. The client moves to `PENDING_SUBMISSION`. An email intent without the link is also written to the outbox. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/ClientOnboardingService.java#createAndSendMagicLink` |
| 5 | Client Management sends the email with the link through SES directly, inside the request. A send failure is logged and does not fail the request. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/onboarding/SesOnboardingNotificationAdapter.java#sendDirectMagicLinkEmail` |
| 6 | The client receives `https://<edge domain>/onboard/verify?token=...`. | `terraform/environments/dev/services.tf#CRM_ONBOARDING_PORTAL_URL` · `frontend/src/App.tsx#ClientDocumentUploadPage` |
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

### Get a client

```mermaid
%% id: f2-get-client
sequenceDiagram
  autonumber
  actor Agent
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant DB as Aurora (client_management)
  participant UM as User Management
  participant DDB as DynamoDB audit table

  Agent->>Edge: GET /api/v1/clients/{id}
  Edge->>CM: forward
  Note over CM: token + authorization check (S0a)
  CM->>DB: find the client in the caller's legal entity,<br>owned by the Agent (Admins: any), not deleted
  alt not found, another owner's, or deleted
    CM-->>Agent: 404 (the three cases look the same)
  else found
    CM->>DB: append READ audit row (same transaction)
    Note over CM,DB: CLIENT_READ (S0b)
    CM-->>Agent: 200 client profile
  end
  Agent->>CM: GET /api/v1/clients/{id}/activity
  CM->>UM: GET /internal/v1/clients/{id}/audit-events (machine token)
  UM->>DDB: query the client's events
  UM-->>CM: page of events
  alt User Management or DynamoDB unavailable
    CM-->>Agent: 503
  else
    CM-->>Agent: 200 activity page
  end
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The client page loads the profile. | `frontend/src/pages/clients/ClientDetailPage.tsx#ClientDetailPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#getClient` |
| 3 | The lookup scopes by legal entity, by owner for an Agent, and excludes `DELETED`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#readableClient` |
| 4 | A miss is a 404 whatever the reason, so a caller cannot probe for other clients. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/shared/DomainException.java#clientNotFound` |
| 5–6 | A `READ` audit row is written in the same transaction as the read, then the profile is returned. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#getClient` |
| 7–10 | The activity panel reads the client's events from the shared audit log through User Management's internal route. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#getClientActivity` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuditAdapter.java#findClientActivity` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/ClientAuditReadController.java#ClientAuditReadController` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dynamodb/DynamoDbAuditAdapter.java#listClient` |
| 11–12 | A failed audit store read becomes a 503. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/shared/DependencyUnavailableException.java#DependencyUnavailableException` |

### Update a client

```mermaid
%% id: f2-update-client
sequenceDiagram
  autonumber
  actor Agent
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant DB as Aurora (client_management)

  Agent->>Edge: PUT /api/v1/clients/{id} with recordVersion
  Edge->>CM: forward
  Note over CM: token + authorization check (S0a)<br>live re-check for a change
  CM->>DB: find the Agent's own client, not deleted
  alt recordVersion is not the current one
    CM-->>Agent: 409 stale version
  else nothing changed after normalising
    CM-->>Agent: 200, no write, no audit
  else email, phone or NRIC used by another client
    CM-->>Agent: 409 conflict
  else changed
    CM->>DB: save profile, reset to UNVERIFIED and INACTIVE
    CM->>DB: append UPDATE audit row with each field's before and after (encrypted)
    CM->>DB: append "profile updated" email to the new and the old address
    Note over CM,DB: one transaction. CLIENT_UPDATED (S0b)
    CM-->>Agent: 200 updated profile
  end
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The edit form sends the whole profile and the version it was loaded at. | `frontend/src/api/clientManagement.ts#update` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#updateClient` |
| 3 | Only the owning Agent can update: the lookup is by owner, so an Admin gets 404. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#updateClient` |
| 4–6 | Optimistic version check, no-op detection, and uniqueness checks in the legal entity. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Client.java#detectChanges` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Client.java#detectNricChange` |
| 7 | Any change clears the approval: approval applies to the exact profile that was reviewed. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Client.java#applyProfileUpdate` |
| 8 | The audit payload lists each changed field with its before and after values, encrypted with AES-GCM. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#changePayload` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/AesGcmPayloadEncryptionAdapter.java#AesGcmPayloadEncryptionAdapter` |
| 9–10 | When the email changed, both addresses are told. The email holds no profile values. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/ses/SesEmailDeliveryAdapter.java#sendNotification` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/notification/EmailEventType.java#PROFILE_UPDATED` |

### Delete a client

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

### Erase a client (GDPR)

An Admin erases a client for a right-to-erasure request (Art. 17). Accounts and transactions are kept, as the bank must keep them, so a client's accounts must be closed first.

```mermaid
%% id: f2-erase-client
sequenceDiagram
  autonumber
  actor Ad as Admin
  participant CM as Client Management
  participant S3 as S3 documents bucket
  participant DB as Aurora (client_management)
  participant EB as EventBridge bus
  participant CS as Case service
  participant EO as Engagement & Outreach
  Ad->>CM: POST /api/v1/clients/{id}/erasure
  Note over CM: token + live Admin check (S0a)<br>refused while an account is open or being opened
  CM->>S3: delete every onboarding file and version
  CM->>DB: tombstone, records deleted, encrypted values replaced
  Note over CM,DB: one transaction: CLIENT_ERASED (IDs only) and<br>client.erased to the outboxes
  CM-)EB: client.erased
  EB-)CS: client-erasure-cases queue
  Note over CS: client copies, emails, quotes and drafts blanked,<br>attachments deleted, CASE_CLIENT_DATA_ERASED (S0b)
  EB-)EO: client-erasure-outreach queue
  Note over EO: contact notes and free text deleted
  CM-->>Ad: 200, or the first erasure if already erased
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Admin erases the client. Only a live Admin of the client's legal entity may. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientErasureController.java#eraseClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientErasureService.java#erase` |
| 2 | The client's onboarding files, every S3 version, are deleted before the transaction commits. If that fails nothing is committed and the Admin can try again. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientErasureService.java#erase` |
| 3 | In one transaction: the client row becomes a soft-deleted tombstone with placeholder values; notes, reminders, documents and links are deleted; the client's audit events and sent emails keep their IDs but lose their encrypted values; `CLIENT_ERASED` and `client.erased` go to their outboxes. Database triggers allow only erasure to change the encrypted columns this way. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientErasureService.java#erase` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientErasureStorePort.java` |
| 4 | The business-event dispatcher publishes `client.erased` (client and legal entity IDs only) on the CRM bus. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/BusinessEventOutboxDispatcher.java#dispatchPending` · `terraform/environments/dev/client-erasure.tf#aws_cloudwatch_event_rule` |
| 5 | A rule sends it to one queue per service that keeps a copy. The case service blanks its client copies, emails, AI quotes, drafts and meeting notes, deletes attachment files and Gmail contact rows, and audits `CASE_CLIENT_DATA_ERASED`. | `terraform/environments/dev/client-erasure.tf#client_erasure_queue` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/erasure/ClientErasureScheduler.java#poll` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/erasure/ClientErasureService.java#erase` |
| 6 | Engagement & Outreach deletes the client's contact notes and other free text. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/erasure/ClientErasureConsumer.java#handle` |
| 7 | The reply. Erasing again changes nothing and returns the first erasure. The next lake export leaves the client out (`services/lake-exporter/lake_exporter/export.py#forgotten`). | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientErasureController.java#eraseClient` |

Each consumer is idempotent, so a redelivered event is harmless. One that fails five times waits in its dead-letter queue and raises an alarm. The audit trail keeps IDs only, under the Art. 17(3)(b) and (e) exemption for records the bank must keep.

### Open and delete an account

Accounts live in Client Management. The client checks that used to be calls to another service are now in-process (`LocalClientAccountCoordinationAdapter`).

```mermaid
%% id: f2-open-and-delete-account
sequenceDiagram
  autonumber
  actor Agent
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant DB as Aurora (client_management)

  Agent->>Edge: POST /api/v1/accounts with Idempotency-Key
  Edge->>CM: forward
  Note over CM: token + authorization check (S0a)
  CM->>DB: check the client: own, ACTIVE and APPROVED
  alt not eligible
    Note over CM,DB: CLIENT_AUTHORIZATION_CHECKED, DENIED (S0b)
    CM-->>Agent: 404
  end
  CM->>DB: same key used before?
  alt replay
    CM-->>Agent: the original account
  end
  CM->>DB: take a 30 s reservation on the client
  CM->>DB: save account, ACCOUNT_CREATED audit,<br>notification and reservation-commit rows
  alt save fails
    CM->>DB: release the reservation
    CM-->>Agent: error
  else saved
    Note over CM,DB: one transaction. ACCOUNT_CREATED (S0b)
    CM-->>Agent: 201 account
  end

  Agent->>CM: DELETE /api/v1/accounts/{accountId} with Idempotency-Key
  Note over CM: token + authorization check (S0a)
  CM->>DB: may this Agent delete accounts of this client?
  alt already deleted
    CM-->>Agent: 204, nothing changes
  else
    CM->>DB: set deletedAt, ACCOUNT_DELETED audit, notification
    Note over CM,DB: one transaction. ACCOUNT_DELETED (S0b)
    CM-->>Agent: 204
  end
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The Agent opens an account from an approved client. The load balancer sends `/api/v1/accounts` to Client Management. | `frontend/src/api/accountManagement.ts#open` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/AccountController.java#openAccount` · `terraform/environments/dev/services.tf#client-accounts` |
| 3–4 | Only the owning Agent, and only for an `ACTIVE`, `APPROVED` client. A refusal is audited and returned as 404. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountService.java#create` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientEligibilityEvaluator.java#evaluate` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/LocalClientAccountCoordinationAdapter.java#checkEligibility` |
| 5–6 | The idempotency key is the operation ID; a repeat returns the first result. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountCreationStore.java#findReplay` |
| 7 | The reservation stops the client being deleted while the account is written. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientReservationService.java#acquireReservation` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/LocalClientAccountCoordinationAdapter.java#ACCOUNT_CREATION_LEASE_SECONDS` |
| 8–11 | Account, audit, notification and reservation-commit rows are written together; on failure the reservation is released. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountCreationStore.java#persist` |
| 12–13 | Account deletion re-checks access for `DELETE_ACCOUNT`. | `frontend/src/api/accountManagement.ts#remove` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/AccountController.java#deleteAccount` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/LocalClientAccountCoordinationAdapter.java#authorize` |
| 14–16 | Soft delete with audit and notification; a second delete changes nothing. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/AccountService.java#delete` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/account/Account.java#delete` |

### Admin views an audit record

The browser makes two calls. User Management returns the event from the shared audit log; Client Management returns the before and after values it keeps encrypted. The second call is a public route on the load balancer (`/api/v1/audit-records/*`), not an internal one.

```mermaid
%% id: f2-admin-views-audit-record
sequenceDiagram
  autonumber
  actor Admin
  participant Edge as Edge (CloudFront → ALB)
  participant UM as User Management
  participant DDB as DynamoDB audit table
  participant CM as Client Management
  participant DB as Aurora (client_management)

  Admin->>Edge: GET /api/v1/audit-events/{eventId}
  Edge->>UM: forward
  Note over UM: token + authorization check (S0a)<br>role may view audit events
  UM->>DDB: get the event by ID
  UM-->>Admin: who, what, when, outcome
  opt a client create, update, delete or verify event from Client Management
    Admin->>Edge: GET /api/v1/audit-records/{eventId}
    Edge->>CM: forward
    Note over CM: token + authorization check (S0a)<br>live re-check, Admins only
    CM->>DB: find the event in the Admin's legal entity
    alt no such change event (for example an older one)
      CM-->>Admin: 404, the page still shows the shared event
    else found
      CM->>CM: decrypt the before and after values
      CM->>DB: append READ audit row for this look
      Note over CM,DB: CLIENT_READ (S0b)
      CM-->>Admin: field changes
    end
  end
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The audit event page asks User Management for the event. | `frontend/src/pages/audit/AuditEventPage.tsx#AuditEventPage` · `frontend/src/api/userManagement.ts#getAuditEvent` · `terraform/environments/dev/services.tf#/api/v1/audit-events*` |
| 3–4 | User Management checks the role may view audit events and reads the item from DynamoDB. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/AuditController.java#get` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditReadService.java#get` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dynamodb/DynamoDbAuditAdapter.java#findById` |
| 5–6 | For `CLIENT_CREATED`, `CLIENT_READ`, `CLIENT_UPDATED`, `CLIENT_DELETED` and `CLIENT_VERIFIED` from Client Management, the page also asks Client Management for the changes. | `frontend/src/pages/audit/AuditEventPage.tsx#CLIENT_RECORD_ACTIONS` · `frontend/src/api/clientManagement.ts#auditRecord` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/AuditRecordController.java#getRecord` · `terraform/environments/dev/services.tf#client-admin-reads` |
| 7 | Only an Admin, only in their own legal entity, and only for change actions. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientAuditRecordService.java#get` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/PostgresAuditOutboxAdapter.java#find` |
| 8 | A missing record is a 404, and the page shows the shared event alone. | `frontend/src/pages/audit/AuditEventPage.tsx#noRecord` |
| 9–11 | The values are decrypted and returned, and the look itself is audited as a client read. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientAuditRecordService.java#changesOf` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientAuditRecordService.java#ReadPayload` |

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
