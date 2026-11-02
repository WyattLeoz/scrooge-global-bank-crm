# System architecture

Scrooge CRM serves a retail bank's relationship managers. Its [product overview](../../README.md) is the authority for supported features and status.

## Components and flow

The static React frontend calls service APIs. Cognito provides staff authentication; User Management owns CRM user/session state, current authorization decisions and administrator audit reads. Client Management owns clients, accounts and imported read-only transactions. Client Request & Case Management owns Gmail/manual intake, case workflow, classification, document checklists, client context and draft replies.

Auditable changes are committed with a service-local outbox, published to the shared EventBridge bus, buffered in SQS and appended to the KMS-encrypted DynamoDB audit table by the audit-ingestion Lambda. See [centralized audit](../services/user-management/audit.md).

The document reader is an asynchronous Lambda: S3 document events/read requests pass through SQS to Bedrock extraction, with results returned on a readings queue. The case service applies business rules to extracted fields; extraction does not establish document authenticity or approve a request.

The Python lake exporter produces a de-identified data lake every 15 minutes. Administrators use Ask the lake for read-only questions with visible SQL and checked numeric answers. See its [guide](../services/lake-exporter/README.md) for data minimisation and limitations.

The AI notetaker is a preview that dev runs only while its `enable_notetaker` switch is on, and that has not yet been tried in a real call. The case service asks a self-hosted Vexa, inside the VPC, to send a bot into an Agent's Google Meet call once the Agent confirms the client agreed. Vexa sends the call's audio to the notetaker transcription service, which streams it to Amazon Transcribe in ap-southeast-1. Recording is off and no audio is kept. The transcript stays in Vexa's database until the meeting is debriefed, and at most 48 hours; the case service never stores it. See the [case service guide](../services/client-request-case-management/README.md#notetaker) and the [transcription service](../services/notetaker-transcription/README.md).

Engagement & Outreach owns contact history and callbacks. It reads client ownership from Client Management on each request and keeps no copy of Client Management's client facts. Its application is implemented; live deployment acceptance is tracked separately from local verification.

## Encryption in transit

- **Browser to CloudFront:** HTTPS only.
- **CloudFront to the internal load balancer to the services:** plain HTTP inside the VPC. CloudFront reaches the load balancer through a private VPC origin, never the public internet. HTTPS on this hop needs a publicly trusted certificate for a domain the project owns; it has only the `cloudfront.net` address, so this is a known limit.
- **Services to Aurora:** TLS with `sslmode=verify-full`. Each image carries Amazon's RDS root certificates for ap-southeast-1, pinned by checksum, and checks the server's certificate and name. Aurora PostgreSQL 17 refuses unencrypted connections by default (`rds.force_ssl = 1`), and Terraform rejects an older engine version. Vexa, a third-party image, encrypts its connection without verifying the certificate.

## Access and ownership

Agents work their own clients and cases. Admins see clients/cases in their legal entity read-only and manage staff according to the role hierarchy; Root Admin sets up admins. Services obtain current access decisions from User Management. UI restrictions alone do not authorize a request.

Business services own their persistence and contracts. Database migrations remain service-local; AWS deployment configuration is Terraform under `terraform/`. ECS Fargate, Aurora PostgreSQL, Cognito and Bedrock form the AWS platform described by the root README. See [infrastructure](../cloud/setup.md#terraform-layout) for configuration boundaries rather than assuming deployed resource state.
