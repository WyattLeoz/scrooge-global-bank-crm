# System architecture

Scrooge CRM serves a retail bank's relationship managers. Its [product overview](../../README.md) is the authority for supported features and status.

The [solution view](solution-view.md) draws this architecture on AWS, element by element with the Terraform behind each, and each feature page ([1](features/feature-1-user-management.md), [2](features/feature-2-client-profile.md), [3](features/feature-3-transactions.md), [4](features/feature-4-smart-case-desk.md), [5](features/feature-5-client-memory.md), [6](features/feature-6-ask-the-lake.md)) shows its flows step by step.

## Components and flow

The static React frontend calls service APIs. Cognito provides staff authentication; User Management owns CRM user/session state, current authorization decisions and administrator audit reads. Client Management owns clients, accounts and imported read-only transactions. Client Request & Case Management owns Gmail/manual intake, case workflow, classification, document checklists, client context and draft replies.

Auditable changes are committed with a service-local outbox, published to the shared EventBridge bus, buffered in SQS and appended to the KMS-encrypted DynamoDB audit table by the audit-ingestion Lambda. See [centralized audit](../services/user-management/audit.md).

The document reader is an asynchronous Lambda: S3 document events/read requests pass through SQS to Bedrock extraction, with results returned on a readings queue. The case service applies business rules to extracted fields; extraction does not establish document authenticity or approve a request.

The Python lake exporter produces a de-identified data lake every 15 minutes. Administrators use Ask the lake for read-only questions with visible SQL and checked numeric answers. See its [guide](../services/lake-exporter/README.md) for data minimisation and limitations.

The AI notetaker is a preview: dev runs it by default (`enable_notetaker` is on), but it has not yet been tried in a real Google Meet call. The case service asks a self-hosted Vexa, inside the VPC, to send a bot into an Agent's Google Meet call once the Agent confirms the client agreed. Vexa sends the call's audio to the notetaker transcription service, which streams it to Amazon Transcribe in ap-southeast-1. Recording is off and no audio is kept. The transcript stays in Vexa's database until the meeting is debriefed, and at most 48 hours; the case service never stores it. See the [case service guide](../services/client-request-case-management/README.md#notetaker) and the [transcription service](../services/notetaker-transcription/README.md).

Engagement & Outreach owns contact history and callbacks. It reads client ownership from Client Management on each request and keeps no copy of Client Management's client facts. It also merges the Follow-ups board (`GET /api/v1/follow-ups`): it reads the Agent's clients and reminders from Client Management and their cases from the case service at once, with the Agent's own token and a timeout and circuit breaker each, and names any source it could not read ([how](../services/engagement-outreach/README.md#the-follow-ups-board)). Its application is implemented; live deployment acceptance is tracked separately from local verification.

## Bounded contexts

Client Memory is its own bounded context, though it ships in the case service's one deployable for now. Its domain code is `domain.memory` (readings, speech, meetings with clients, debriefs) and `domain.notetaker` (the AI notetaker and its transcripts). It owns reading notetaker transcripts; Smart Case Desk's meeting notes take one in when the Agent adds it to a case.

```mermaid
flowchart LR
    subgraph case-service [Case service, one deployable]
        subgraph memory [Client Memory]
            M[domain.memory]
            N[domain.notetaker]
        end
        subgraph desk [Smart Case Desk]
            C[domain cases, mailbox, meetings, classification]
        end
        P{{ports: ClientDirectoryPort, CalendarPort, CalendarAccessPort, LanguageModelPort, SpeechToTextPort, NotetakerPort}}
        K[(shared kernel: AuditOutbox, ClientContact, RequestCategory, Sentence, MeetingFactChecks, KeywordClassifier, AiFeature)]
    end
    M --> P
    N --> P
    M --> K
    N --> K
    C -. meeting notes consume transcripts .-> N
    C -- implements CalendarAccessPort --> P
```

An ArchUnit rule (`ClientMemoryModuleRule` in the case service's tests) holds the boundary: Client Memory may use a port (an interface named `...Port`, or a type declared in one), the exceptions ports throw, and the shared kernel, and nothing else from Case Desk. Case Desk may use Client Memory. A test shows the rule fails on a Client Memory class that imports `CaseService`. Moving Client Memory to its own service later means giving those ports network adapters; no Case Desk class needs to change.

## Encryption in transit

- **Browser to CloudFront:** HTTPS. `/api/*` refuses plain HTTP; the app's pages redirect it to HTTPS.
- **CloudFront to the internal load balancer:** plain HTTP inside the VPC. CloudFront reaches the load balancer through a private VPC origin, never the public internet. HTTPS on this hop needs a publicly trusted certificate for a domain the project owns; it has only the `cloudfront.net` address, so this is a known limit.
- **Internal load balancer to the services:** HTTPS on port 8443. User Management, Client Management, the case service and Engagement & Outreach open it when `CRM_ALB_TLS_PORT` is set, and the lake agent when `TLS_PORT` is set. Each container makes a new EC P-256 key and self-signed certificate when it starts (the Java images' `docker/alb-tls.sh` with `keytool`; the lake agent in Python), so no key is ever in an image or in git. The load balancer does not check target certificates, so self-signed is enough: this hop is encrypted, but the load balancer does not authenticate the target. It offers at most TLS 1.2 to targets, and the services accept TLS 1.2 and 1.3. Port 8080 stays plain HTTP for service-to-service calls through Cloud Map, and for local runs, where the TLS port is off; the load balancer sends nothing to it.
- **Services to Bedrock:** HTTPS through a `bedrock-runtime` interface endpoint (PrivateLink) in both application subnets, with private DNS, so Case Desk's and the lake agent's model calls never leave the VPC through NAT. Its security group takes 443 from the application tasks only. The document reader Lambda runs outside the VPC and calls Bedrock's public endpoint. `enable_interface_endpoints` adds ECR, Secrets Manager, CloudWatch Logs, SQS and STS endpoints; they are off on dev for cost.
- **Services to Aurora:** TLS with `sslmode=verify-full`. Each image carries Amazon's RDS root certificates for ap-southeast-1, pinned by checksum, and checks the server's certificate and name. Aurora PostgreSQL 17 refuses unencrypted connections by default (`rds.force_ssl = 1`), and Terraform rejects an older engine version. Vexa's image has no bundle of its own, so a start-up container in its task copies the tools image's into a shared volume, and Vexa's asyncpg verifies against it (`PGSSLMODE=verify-full`, `PGSSLROOTCERT`).
- **Vexa to the notetaker transcription service:** HTTPS on port 8443, reached only from Vexa's security group, with a certificate Terraform makes for `notetaker-transcription.crm.local` that Vexa alone trusts (see [the transcription service](../services/notetaker-transcription/README.md#https)).

## Tokens between services

Every service checks every request's Cognito access token itself: signature, issuer, expiry, `token_use` and `client_id`, plus the sign-in session claims for staff tokens. Services then ask User Management whether the user may act now.

- **Machine token plus the asserted user.** Client Management, Outreach, Smart Case Desk and the Ask the Lake agent each call User Management's authorization check with their own client-credentials token and send only the user's `sub`, `origin_jti` and `auth_time`. The user's token is never forwarded there.
- **Delegated.** Where the receiving service must judge the real user, the staff member's own token is forwarded: Case Desk to Client Management (client lists, profile, accounts, transactions), and User Management and Client Management to each other for Root's promotion handover. Client Management accepts only a staff token on its promotion routes and re-checks the Root live.
- **Known limits.** Tokens travel over plain HTTP inside the VPC from CloudFront to the load balancer and on service-to-service calls through Cloud Map (see above), the Vexa bot authenticates to the notetaker transcription service with a shared static token (over HTTPS, with a certificate Vexa alone trusts), Vexa signs in to its `vexa` database as the schema's owner because it creates and updates its tables at every start and has no switch to do that separately, and staff sign in with `USER_PASSWORD_AUTH` over HTTPS rather than SRP.

## Consistency

Each service's writes and the audit record of a change commit in one transaction (the outbox), so a change and its audit always agree. "Immediate" means read-your-writes: the next read sees the change. Some reads trade freshness for capacity, and work that crosses a service boundary arrives later:

| Read | Source | Freshness | Why it is acceptable |
| --- | --- | --- | --- |
| Opening a client, an account or a transaction; every write; every access check | Aurora writer | Immediate | Decisions and edits must see the latest data. |
| Role, status and session for each request | User Management, asked on every request, never cached | Immediate | A disabled user or ended session is refused at once (Zero Trust). |
| Cases, case messages and checklist items | Case service's Aurora writer, optimistic locking on edits | Immediate | One writer; a stale edit is refused, not merged. |
| Client search and transaction lists (Client Management) | Aurora reader endpoint (`DB_READER_URL`) | Usually under a second behind, at most a few seconds | Lists are browsed, not acted on; opening the client reads the writer. Imported transactions already arrive in 5-minute batches. Aurora Auto Scaling adds readers when reader CPU passes 70%, so heavy list traffic does not slow writes. |
| Transaction history pages (Client Management) | Valkey, filled from the reader | Cleared after every import; a page read from a lagging reader just after an import can stay up to 60 s | Access is checked and the read audited on every request before the cache is used. |
| Imported transactions | Core-banking import every 5 minutes | Up to 5 minutes | The bank's own system is the source; the CRM shows it read-only. |
| Central audit log (User Management) | DynamoDB, fed from each service's outbox through EventBridge and SQS, batched up to 4 minutes | Seconds to minutes behind | Records are never lost (outbox, retries, DLQ) and appear once delivered. |
| Email notifications | Outbox dispatcher after the change commits | Seconds | An email never goes out for a change that rolled back. |
| Document readings (case attachments, onboarding documents) | S3, SQS, the document-reader Lambda and a poller | Usually seconds; retried, then dead-lettered | The Agent sees the file at once and its reading when it is ready. |
| Gmail intake into cases | Fetch or a sync every 5 minutes queues each email; a worker sorts it | Seconds after a sync | Sorting never blocks Fetch. |
| Client erasure in the case service and Engagement & Outreach | `client.erased` through EventBridge and SQS | Usually seconds; retried, then dead-lettered with an alarm | Client Management's own erasure is immediate; each consumer is idempotent. |
| Data lake (Ask the Lake) | Changed rows every 15 minutes, a full read daily | Up to 15 minutes | Answers name the data version they used. |

## Dependency failures

Client Management and the case service call User Management, Client Management and Bedrock through Resilience4j circuit breakers, one per dependency, as Engagement & Outreach already did. Each call keeps its own timeout. After repeated failures a breaker fails calls at once, without sending them, for 30 s. These breakers fail closed: an access check that gets no answer ends as `503`, never as allowed, and a model call takes the feature's non-AI path, or `503` where there is none. See [Client Management](../services/client-management/api.md#circuit-breaker-on-user-management) and the [case service](../services/client-request-case-management/api.md#circuit-breakers).

## Where models run

Every Bedrock call is sent to ap-southeast-1 (Singapore). Where Bedrock offers a model in-region there, the CRM uses the plain model ID so the request stays in Singapore. None of the three models in use is offered that way on demand, so each keeps an inference profile, and Bedrock may run the request in another Region. Checked against the AWS model cards on 3 November 2026:

| Model | Used by | ap-southeast-1 offers | ID kept | Source |
|---|---|---|---|---|
| Amazon Nova Lite | Case service: classification, reply drafts, name changes, client memory, meeting facts, priority rules | Geo (APAC) only; not in-region, not global | `apac.amazon.nova-lite-v1:0` | [model card](https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-amazon-nova-lite.html) |
| Amazon Nova Pro | Document reader; the lake's answer judge | Geo (APAC) only; not in-region, not global | `apac.amazon.nova-pro-v1:0` | [model card](https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-amazon-nova-pro.html) |
| Kimi K3 | Ask the lake agent | Global only; not in-region, and its Geo profiles are US and India | `global.moonshotai.kimi-k3` | [model card](https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-moonshot-ai-kimi-k3.html) |

- **APAC profile.** A request from Singapore may run in Tokyo, Seoul, Osaka, Mumbai, Singapore or Sydney. Client email text, documents and meeting transcripts sent to Nova stay in Asia Pacific, but not always in Singapore. See [Region compatibility](https://docs.aws.amazon.com/bedrock/latest/userguide/models-region-compatibility.html).
- **Global profile.** A Kimi K3 request may run in any commercial Region. The lake holds only de-identified data, but the Admin's question is sent as written, so its text can leave Asia Pacific too. `LAKE_AGENT_MODEL=apac.amazon.nova-pro-v1:0` keeps the agent in Asia Pacific, at lower accuracy (see the [lake agent's model comparison](../services/lake-exporter/api.md)).
- **Not switched.** Kimi K2.5 (`moonshotai.kimi-k2.5`) is offered in-region in ap-southeast-1 ([model card](https://docs.aws.amazon.com/bedrock/latest/userguide/model-card-moonshot-ai-kimi-k2-5.html)). Moving the lake agent to it is a model change that needs its own evaluation, so it has not been made.
- **IAM.** The role policies already allow these profiles and the models in each Region they route to, so nothing changes there.

When a model becomes available in-region in ap-southeast-1, set its plain model ID (`case_classification_model_id` or `document_model_id` in Terraform, or `LAKE_AGENT_MODEL`) and update this table.

## Access and ownership

Agents work their own clients and cases. Admins see clients/cases in their legal entity read-only (the one exception: an Admin erases a client on a GDPR request) and manage staff according to the role hierarchy; Root Admin sets up admins. Services obtain current access decisions from User Management. UI restrictions alone do not authorize a request.

Business services own their persistence and contracts. Database migrations remain service-local; AWS deployment configuration is Terraform under `terraform/`. ECS Fargate, Aurora PostgreSQL, Cognito and Bedrock form the AWS platform described by the root README. See [infrastructure](../cloud/setup.md#terraform-layout) for configuration boundaries rather than assuming deployed resource state.

## Client erasure (GDPR)

An Admin can erase a client for a right-to-erasure request (Art. 17). Client Management blanks the client's personal data in one transaction, keeps the client ID as a soft-deleted tombstone, deletes notes and onboarding documents, replaces the encrypted values in its own audit events, and writes `CLIENT_ERASED` (IDs only) and a `client.erased` business event to its outboxes. EventBridge routes `client.erased` to one SQS queue per service that keeps a copy ([client-erasure.tf](../../terraform/environments/dev/client-erasure.tf)):

| Where | What happens | Details |
|---|---|---|
| Client Management | Tombstone with placeholders; notes, reminders, documents (S3 versions too) and links deleted; audit and email values replaced | [API](../services/client-management/api.md#client-erasure-admins) |
| Case service | Client copies, emails, AI quotes, drafts and meeting notes blanked; attachment files deleted from S3; `mailbox_client_contact` rows deleted; `CASE_CLIENT_DATA_ERASED` audited | [guide](../services/client-request-case-management/README.md#client-erasure) |
| Engagement & Outreach | Contact notes and other free text deleted | [guide](../services/engagement-outreach/README.md#client-erasure) |
| Data lake | The next export leaves soft-deleted clients out | [lake guide](../services/lake-exporter/README.md) |
| Shared audit log | Keeps who, what, when and IDs only | [audit](../services/user-management/audit.md) |

Every step is idempotent, so a redelivered event is harmless, and an erasure a service fails five times waits in that queue's dead-letter queue and raises an alarm. Accounts and transactions are kept, as the bank must keep them, so a client's accounts are closed first. The audit trail keeps IDs only under the Art. 17(3)(b) and (e) exemption for records kept for legal obligations.
