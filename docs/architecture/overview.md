# System architecture

Scrooge CRM serves a retail bank's relationship managers. Its [product overview](../../README.md) is the authority for supported features and status.

## Components and flow

The static React frontend calls service APIs. Cognito provides staff authentication; User Management owns CRM user/session state, current authorization decisions and administrator audit reads. Client Management owns clients, accounts and imported read-only transactions. Client Request & Case Management owns Gmail/manual intake, case workflow, classification, document checklists, client context and draft replies.

Auditable changes are committed with a service-local outbox, published to the shared EventBridge bus, buffered in SQS and appended to the KMS-encrypted DynamoDB audit table by the audit-ingestion Lambda. See [centralized audit](../services/user-management/audit.md).

The document reader is an asynchronous Lambda: S3 document events/read requests pass through SQS to Bedrock extraction, with results returned on a readings queue. The case service applies business rules to extracted fields; extraction does not establish document authenticity or approve a request.

The Python lake exporter produces a de-identified data lake every 15 minutes. Administrators use Ask the lake for read-only questions with visible SQL and checked numeric answers. See its [guide](../services/lake-exporter/README.md) for data minimisation and limitations.

The AI notetaker is a preview that dev runs only while its `enable_notetaker` switch is on, and that has not yet been tried in a real call. The case service asks a self-hosted Vexa, inside the VPC, to send a bot into an Agent's Google Meet call once the Agent confirms the client agreed. Vexa sends the call's audio to the notetaker transcription service, which streams it to Amazon Transcribe in ap-southeast-1. Recording is off and no audio is kept. The transcript stays in Vexa's database until the meeting is debriefed, and at most 48 hours; the case service never stores it. See the [case service guide](../services/client-request-case-management/README.md#notetaker) and the [transcription service](../services/notetaker-transcription/README.md).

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
        K[(shared kernel: AuditOutbox, ClientContact, RequestCategory, Sentence, MeetingFactChecks, KeywordClassifier)]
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

- **Browser to CloudFront:** HTTPS only.
- **CloudFront to the internal load balancer:** plain HTTP inside the VPC. CloudFront reaches the load balancer through a private VPC origin, never the public internet. HTTPS on this hop needs a publicly trusted certificate for a domain the project owns; it has only the `cloudfront.net` address, so this is a known limit.
- **Internal load balancer to the services:** HTTPS on port 8443. User Management, Client Management, the case service and Engagement & Outreach open it when `CRM_ALB_TLS_PORT` is set, and the lake agent when `TLS_PORT` is set. Each container makes a new EC P-256 key and self-signed certificate when it starts (the Java images' `docker/alb-tls.sh` with `keytool`; the lake agent in Python), so no key is ever in an image or in git. The load balancer does not check target certificates, so self-signed is enough: this hop is encrypted, but the load balancer does not authenticate the target. It offers at most TLS 1.2 to targets, and the services accept TLS 1.2 and 1.3. Port 8080 stays plain HTTP for service-to-service calls through Cloud Map, and for local runs, where the TLS port is off.
- **Services to Bedrock:** HTTPS through a `bedrock-runtime` interface endpoint (PrivateLink) in both application subnets, with private DNS, so Case Desk's and the lake agent's model calls never leave the VPC through NAT. Its security group takes 443 from the application tasks only. The document reader Lambda runs outside the VPC and calls Bedrock's public endpoint. `enable_interface_endpoints` adds ECR, Secrets Manager, CloudWatch Logs, SQS and STS endpoints; they are off on dev for cost.
- **Services to Aurora:** TLS with `sslmode=verify-full`. Each image carries Amazon's RDS root certificates for ap-southeast-1, pinned by checksum, and checks the server's certificate and name. Aurora PostgreSQL 17 refuses unencrypted connections by default (`rds.force_ssl = 1`), and Terraform rejects an older engine version. Vexa, a third-party image, encrypts its connection without verifying the certificate.

## Tokens between services

Every service checks every request's Cognito access token itself: signature, issuer, expiry, `token_use` and `client_id`, plus the sign-in session claims for staff tokens. Services then ask User Management whether the user may act now.

- **Machine token plus the asserted user.** Client Management, Outreach, Smart Case Desk and the Ask the Lake agent each call User Management's authorization check with their own client-credentials token and send only the user's `sub`, `origin_jti` and `auth_time`. The user's token is never forwarded there.
- **Delegated.** Where the receiving service must judge the real user, the staff member's own token is forwarded: Case Desk to Client Management (client lists, profile, accounts, transactions), and User Management and Client Management to each other for Root's promotion handover. Client Management accepts only a staff token on its promotion routes and re-checks the Root live.
- **Known limits.** Tokens travel over plain HTTP inside the VPC from CloudFront to the load balancer and on service-to-service calls through Cloud Map (see above), the Vexa bot reaches the notetaker transcription service with a shared static token, and staff sign in with `USER_PASSWORD_AUTH` over HTTPS rather than SRP.

## Consistency

Each service's writes and the audit record of a change commit in one transaction (the outbox), so a change and its audit always agree. Some reads trade freshness for capacity:

| Read | Source | Freshness | Why it is acceptable |
| --- | --- | --- | --- |
| Opening a client, an account or a transaction; every write; every access check | Aurora writer | Immediate | Decisions and edits must see the latest data. |
| Client search and transaction lists (Client Management) | Aurora reader endpoint (`DB_READER_URL`) | Usually under a second behind, at most a few seconds | Lists are browsed, not acted on; opening the client reads the writer. Imported transactions already arrive in 5-minute batches. Aurora Auto Scaling adds readers when reader CPU passes 70%, so heavy list traffic does not slow writes. |
| Transaction history pages (Client Management) | Valkey, filled from the reader | Cleared after every import; a page read from a lagging reader just after an import can stay up to 60 s | Access is checked and the read audited on every request before the cache is used. |
| Central audit log (User Management) | DynamoDB, fed from each service's outbox through EventBridge and SQS | Seconds behind | Records are never lost (outbox, retries, DLQ) and appear once delivered. |

## Access and ownership

Agents work their own clients and cases. Admins see clients/cases in their legal entity read-only and manage staff according to the role hierarchy; Root Admin sets up admins. Services obtain current access decisions from User Management. UI restrictions alone do not authorize a request.

Business services own their persistence and contracts. Database migrations remain service-local; AWS deployment configuration is Terraform under `terraform/`. ECS Fargate, Aurora PostgreSQL, Cognito and Bedrock form the AWS platform described by the root README. See [infrastructure](../cloud/setup.md#terraform-layout) for configuration boundaries rather than assuming deployed resource state.
