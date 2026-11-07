# Solution view

The AWS architecture of the CRM as it is built on `main`: one overview (D0), two shared flows every feature
uses (S0a and S0b), the delivery, resilience and security views (D7 to D10), with D9 showing one
availability requirement with no single point of failure and D11 the UC-03 read bottlenecks. Each brief feature has its own
page with an AWS view and sequence diagrams:

| Feature | AWS view | Main sequence diagram |
|---|---|---|
| [1. User Management](features/feature-1-user-management.md) | D1 | Invite a user, then their first sign-in with MFA |
| [2. Client Profile Management](features/feature-2-client-profile.md) | D2 | Create a client, then verify their identity |
| [3. Bank Account Transactions](features/feature-3-transactions.md) | D3 | A bank file becomes transactions |
| [4. Smart Case Desk](features/feature-4-smart-case-desk.md) | D4 | From a client email to a sent reply |
| [5. Client Memory](features/feature-5-client-memory.md) | D5 | Debrief by speech becomes notes and case proposals |
| [6. Ask the Lake](features/feature-6-ask-the-lake.md) | D6 | Export, then ask |

Every drawing shows only what Terraform and the code build today, with the optional parts (Gmail and Calendar,
the lake, the notetaker, the bank simulator) switched on, as in the dev environment. Each is a Terraform switch,
and the table below names the switch behind every element. The notetaker is labelled a preview, because it has
not yet been tried in a real Google Meet call.

## D0: the whole system

D0 is an overview meant to be printed on **A3 landscape**; on A4 its smallest text is too small to read. The
detail views (D1 to D10) are drawn to be read on A4 landscape.

![D0 solution view: the whole CRM on AWS](diagrams/d0-solution-view.png)

The numbered flow on the drawing explains the badges. Arrow styles: solid for a request, dashed for a message or
event, purple for database access. Editable source: [d0-solution-view.drawio](diagrams/d0-solution-view.drawio).

## Shared flows

Every API call in the feature pages follows S0a, and every audited change follows S0b. The feature diagrams
show these as one note instead of repeating them.

### S0a: every API call

Every staff request carries a Cognito access token. The service that receives it checks the token itself against Cognito's signing keys. It then asks User Management, with its own machine token, whether this sign-in may act now. Token claims never grant a CRM role. A denial is 401 or 403. If User Management cannot answer, the request is refused with 503 (fail closed), and the browser is not signed out. User Management makes the same check in-process for its own `/api/**` routes. CloudFront reaches the internal ALB over HTTP through a VPC origin. The ALB uses HTTPS to the task on port 8443. Service-to-service calls to User Management use Cloud Map (`http://user-management.crm.local:8080`) inside the VPC, not the ALB.

```mermaid
%% id: s0a-every-api-call
sequenceDiagram
  autonumber
  actor Staff as Staff browser
  participant Edge as Edge (CloudFront + WAF → ALB)
  participant Svc as CRM service
  participant Cog as Cognito
  participant UM as User Management
  participant DB as User Management Aurora
  Staff->>Edge: HTTPS request with Cognito access token
  Edge->>Svc: forward by path, HTTPS to the task on 8443
  Svc->>Cog: fetch signing keys (JWKS), first use only
  Cog-->>Svc: public keys, cached by the service
  Note over Svc: signature, expiry, issuer,<br>token_use = access, allowed client_id,<br>sub + origin_jti + auth_time, route scope
  alt token invalid or route scope missing
    Svc-->>Staff: 401 bad token, 403 missing scope
  else token accepted
    Svc->>Cog: client_credentials for its own machine token
    Cog-->>Svc: machine token with authorization.check scope, reused until near expiry
    Svc->>UM: POST /internal/v1/authorization-checks<br>machine token + subject, originJti, authTime
    Note over UM: machine client and<br>user-management/authorization.check scope required
    UM->>DB: read role, account status, sign-in session
    DB-->>UM: current committed state
    alt granted
      UM-->>Svc: 200 granted, userId, role, ACTIVE
      Svc-->>Staff: 2xx if the route's role rule passes, else 403
    else not granted
      UM-->>Svc: 200 granted false, denialReason
      Svc-->>Staff: 401 for a SESSION_ reason, otherwise 403
    else unreachable, timeout, non-2xx or no machine token
      Svc-->>Staff: 503, fail closed, never a sign-out
    end
  end
```

| Step | What happens | Code |
|---|---|---|
| 1 | The browser calls the API path on the CloudFront domain. WAF is attached to the distribution. | `terraform/modules/api-edge/main.tf#aws_cloudfront_distribution` · `terraform/modules/api-edge/main.tf#aws_wafv2_web_acl` |
| 2 | CloudFront forwards over its VPC origin to the internal ALB. A path rule picks the service, and the HTTPS target group reaches the task on 8443. | `terraform/modules/api-edge/main.tf#aws_cloudfront_vpc_origin` · `terraform/modules/internal-alb/main.tf#service_tls` |
| 3–4 | The service's JWT decoder loads the pool's JWKS on first use and caches the keys. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/SecurityConfig.java#jwtDecoder` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cognito/CognitoJwtConfig.java#jwtDecoder` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/CognitoJwtConfig.java#cognitoJwtDecoder` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/security/SecurityConfig.java#jwtDecoder` · `services/lake-exporter/lake_exporter/server.py#verify` |
| 5 | A token that fails validation is 401. A route scope missing from a valid token is 403. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CognitoAccessTokenValidator.java#validate` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cognito/CognitoAccessTokenValidator.java#validate` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/CognitoAccessTokenValidator.java#validate` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/security/CognitoAccessTokenValidator.java#validate` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/SecurityConfig.java#securityFilterChain` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/security/SecurityConfig.java#filterChain` |
| 6–7 | The service gets its own client-credentials token from the Cognito token endpoint and reuses it until shortly before expiry. Each machine client's scopes are set in Terraform. | `terraform/environments/dev/locals.tf#machine_scopes` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/config/UserManagementConfig.java#userManagementRestClient` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/UserManagementAuthorizationClient.java#build` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/integration/IntegrationClients.java#userManagement` · `services/lake-exporter/lake_exporter/server.py#machine_token` |
| 8 | The service sends only the session identifiers. The staff member's bearer token is not forwarded. User Management admits `/internal/**` only for a configured machine client that carries the internal scope. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuthorizationAdapter.java#check` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/UserManagementAuthorizationClient.java#check` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/usermanagement/UserManagementAuthorizationAdapter.java#authorize` · `services/lake-exporter/lake_exporter/server.py#check` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/SecurityConfig.java#filterChain` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/AuthorizationCheckController.java#check` |
| 9–10 | User Management reads current role, account status and session from Aurora. The first check for a refresh-token family also opens the CRM session and records the login. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckService.java#check` |
| 11–12 | On a grant, the calling service applies its own route role rule, then runs the handler. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/LiveUserAuthorizationFilter.java#doFilterInternal` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/security/ClientOperationAuthorizationService.java#authorize` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/StaffReadGuard.java#filter` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/security/CallerAuthorizationFilter.java#doFilterInternal` · `services/lake-exporter/lake_exporter/server.py#staff` |
| 13–14 | A denial is a 200 with `granted: false`. The caller turns a `SESSION_` reason into 401 and any other reason into 403. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/AuthorizationCheckController.java#check` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/UserManagementAuthorizationClient.java#StaffAccessDenied` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/security/CallerAuthorizationFilter.java#doFilterInternal` |
| 15 | No answer means refuse. No cached or default grant exists. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/security/ClientOperationAuthorizationService.java#DependencyUnavailableException` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/usermanagement/UserManagementAuthorizationAdapter.java#AuthorizationUnavailableException` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/StaffReadGuard.java#filter` · `services/lake-exporter/lake_exporter/server.py#Unavailable` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CurrentStateAuthorizationFilter.java#doFilterInternal` |

How each service does it:

| Service | Token check | Authorization check | Cache |
|---|---|---|---|
| User Management | Issuer, expiry, `token_use`, a known `client_id`. Human app client tokens also need `sub`, `origin_jti` and `auth_time`. `/api/**` takes human tokens only. `/internal/**` takes machine tokens only, and they must carry the route's scope. | In-process: `CurrentStateAuthorizationFilter` calls `AuthorizationCheckService` directly, with no HTTP call and no machine token. The same service answers every other service's `POST /internal/v1/authorization-checks`. | Signing keys only. Decisions are never cached. |
| Client Management | Issuer, expiry (60 s skew), `token_use`, allowed `client_id`, session claims. Route scopes: `clients.read` / `clients.write` / `accounts.read` / `accounts.write`. The Outreach machine client is accepted only on `POST /internal/v1/client-access-decisions`. | `LiveUserAuthorizationFilter` on every request. Writes check again inside the write transaction (`reauthorizeMutation`). An Agent may read and write. An Admin or Root Admin may only read. The account must be `ACTIVE` and the legal entity must match. Every denial or failed check is audited as `CLIENT_AUTHORIZATION_CHECKED`. Timeout is 250 ms by default; dev sets 1 s. | Machine token only, held by Spring's OAuth2 client. |
| Case service | RS256, issuer, expiry, `token_use`, allowed `client_id`, session claims. No scope check. | `StaffReadGuard` on every `/api/**` call, with the `case-service` machine client. Only `sub`, `origin_jti` and `auth_time` are sent: the staff member's bearer is not forwarded. Agents get full access. Admins and Root Admins may only read cases and post handovers. Timeouts are 3 s. | Machine token only. |
| Engagement & Outreach | Issuer and expiry (Spring defaults), allowed `client_id`, UUID subject, session claims. Route scopes: `outreach.read` / `outreach.write`. | `CallerAuthorizationFilter` on every request. 100 ms connect, 250 ms read, no retry, circuit breaker and bulkhead. | None besides the machine token. |
| Lake agent (behind `enable_lake`) | PyJWT, RS256, issuer, expiry, `token_use`, allowed `client_id`, session claims. No scope check. | `Auth.check` on every request, with the lake machine client. Admin and Root Admin only. Timeout is 5 s. A 401 from User Management drops the machine token so the next call fetches a new one. | Machine token, kept until 60 s before expiry. Role answers are not reused. |

### S0b: every audited change

User Management, Client Management, the case service and Engagement & Outreach all write audit records the same way. The business change and an outbox row commit in one database transaction. A scheduled dispatcher in the same service later publishes the row to the shared EventBridge bus. EventBridge routes it to an SQS queue. The `audit-ingestion` Lambda validates the record and appends it to the DynamoDB audit table, create-only. Admins read the table through User Management. Denials and failed checks have no business change to join, so they commit in their own transaction (`appendWithoutBusinessChange`, `AuthorizationAuditRecorder`). No service in dev writes audit straight to EventBridge or DynamoDB from the request path. The older HTTP route, User Management `POST /internal/v1/audit-events`, is kept for rollback only. Ask the Lake publishes to the same bus from its own state table rather than an outbox (table below).

```mermaid
%% id: s0b-every-audited-change
sequenceDiagram
  autonumber
  participant Svc as CRM service and its dispatcher
  participant SDB as Service database (Aurora)
  participant EB as EventBridge bus scrooge-crm-dev-events
  participant Q as SQS scrooge-crm-dev-audit
  participant DLQ as Dead-letter queues
  participant L as audit-ingestion Lambda
  participant DDB as DynamoDB scrooge-crm-dev-audit
  participant UM as User Management
  actor Admin
  Svc->>SDB: business change and outbox row, one transaction
  SDB-->>Svc: both commit, or both roll back
  loop dispatcher, every few seconds
    Svc->>SDB: claim pending outbox rows
    Svc->>EB: PutEvents, source crm.service-name, CRM Audit Event
    alt accepted
      Svc->>SDB: mark row delivered
    else rejected or unreachable
      Svc->>SDB: keep row, retry later with backoff
    end
  end
  EB-)Q: rule scrooge-crm-dev-audit matches source and detail-type
  alt EventBridge cannot deliver to the queue
    EB-)DLQ: scrooge-crm-dev-audit-routing-dlq
  end
  Q-)L: batch of up to 100, 5 concurrent at most
  Note over L: allow-list: detail-type, the five sources,<br>detail fields, schema 1, action format,<br>outcome, content digest recomputed
  L->>DDB: PutItem only if event_id does not exist
  alt event_id already stored
    L->>DDB: GetItem, compare content digest
    Note over L: same digest is a duplicate, success<br>different digest is a failure
  end
  alt invalid record or write failed
    L-->>Q: batchItemFailures, only that message returns
    Q-)DLQ: after 5 receives, scrooge-crm-dev-audit-dlq
  end
  Admin->>UM: GET /api/v1/audit-events
  Note over UM: token + authorization check (S0a)<br>View audit events permission
  UM->>DDB: Query index audit-list-by-occurred-at
  DDB-->>UM: newest events first
  UM-->>Admin: page of audit events
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The business change and the outbox row share the caller's transaction. User Management and Engagement & Outreach refuse to append without one (`MANDATORY`). | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditAppendService.java#append` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#createClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/PostgresAuditOutboxAdapter.java#append` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#record` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/event/DomainEventPublisher.java#publish` |
| 3 | The dispatcher claims a batch of pending rows. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/AuditDispatchScheduler.java#configureTasks` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditOutboxClaimService.java#claimBatch` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditOutboxDispatcher.java#dispatchPendingAuditEvents` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditDeliveryDispatcher.java#dispatchPending` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/audit/CaseAuditScheduler.java#dispatch` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/event/EventDispatcher.java#dispatchOnce` |
| 4 | It publishes a metadata-only `CRM Audit Event` with the service's `crm.*` source. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/eventbridge/EventBridgeAuditAdapter.java#deliver` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/eventbridge/CanonicalAuditPublisher.java#publish` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/audit/CaseAuditPublisher.java#publish` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/eventbridge/EventBridgeAuditSubscriber.java#deliver` |
| 5–6 | The row is marked delivered or scheduled for retry. See the publisher table for each service's attempt budget. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditOutboxClaimService.java#settle` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditDeliveryDispatcher.java#redriveFailed` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/audit/CaseAuditDispatchService.java#retry` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/event/EventDispatcher.java#redrive` |
| 7 | The audit rule matches the five sources and the detail-type, then targets the audit queue. | `terraform/environments/dev/events.tf#aws_cloudwatch_event_rule` · `terraform/environments/dev/events.tf#aws_cloudwatch_event_target` · `terraform/environments/dev/events.tf#aws_cloudwatch_event_bus` |
| 8 | Events the rule cannot deliver land in the routing DLQ. | `terraform/environments/dev/events.tf#audit_routing_dead_letter` |
| 9 | SQS invokes the Lambda in batches: 100 records, a 240 s batching window, at most 5 concurrent. The handler validates each record against its allow-lists. | `terraform/environments/dev/events.tf#aws_lambda_event_source_mapping` · `terraform/environments/dev/main.tf#queue` · `lambdas/audit-ingestion/audit_ingestion/handler.py#_item_from` |
| 10–11 | Conditional put on `event_id`. A replay with the same digest counts as success. A different record under the same id fails. The table has no update or delete path, and point-in-time recovery is on. | `lambdas/audit-ingestion/audit_ingestion/handler.py#_append` · `terraform/environments/dev/storage.tf#aws_dynamodb_table` |
| 12–13 | Only failed records return to the queue. After 5 receives they move to the audit DLQ. | `lambdas/audit-ingestion/audit_ingestion/handler.py#handler` · `terraform/modules/sqs/main.tf#maxReceiveCount` |
| 14–17 | An Admin lists audit events. User Management checks the view permission, then queries the list index. Client Management reads one client's history through `GET /internal/v1/clients/{clientId}/audit-events`, which uses the `audit-by-source-resource` index. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/AuditController.java#list` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditReadService.java#list` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dynamodb/DynamoDbAuditAdapter.java#AUDIT_LIST_INDEX` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/ClientAuditReadController.java` |

Publishers:

| Service | Outbox | Dispatcher | Retry |
|---|---|---|---|
| User Management (`crm.user-management`) | `audit_outbox`, appended in the business transaction | `AuditDispatchScheduler` (`AUDIT_DISPATCHER_ENABLED=true` in dev) → `EventBridgeAuditAdapter` | 3 attempts, then the row stays `FAILED` for redrive |
| Client Management (`crm.client-management`) | Client, authorization, account, import and transaction-read audit outboxes | `AuditOutboxDispatcher` and one `AuditDeliveryDispatcher` per outbox → `CanonicalAuditPublisher` (`CRM_CLIENT_AUDIT_EVENTBRIDGE_ENABLED=true`) | 3 attempts with backoff, then failed with redrive |
| Case service (`crm.client-request-case-management`) | `audit_outbox`, written next to every case timeline event | `CaseAuditScheduler` every 5 s → `CaseAuditPublisher` (`CRM_AUDIT_PUBLISHING_ENABLED=true`) | Backoff from 30 s up to 15 min. The row stays pending with no attempt cap. |
| Engagement & Outreach (`crm.engagement-outreach`) | `domain_event` plus one `event_delivery` row per subscriber | `EventDispatcher` every 5 s → `EventBridgeAuditSubscriber` (`CRM_OUTREACH_AUDIT_EVENTBRIDGE_ENABLED=true`) | Up to `maxAttempts` (default 10), then `FAILED` for redrive |
| Ask the Lake (`crm.lake-exporter`) | The lake agent's state table; the export task publishes once at the end of a run | `services/lake-exporter/lake_exporter/audit.py` → `PutEvents` on the CRM bus | The agent resends what EventBridge has not taken every minute, for up to 7 days; the export relies on the SDK's retries |

The audit-ingestion Lambda accepts the outcomes `SUCCEEDED`, `DENIED`, `FAILED` and `PARTIALLY_SUCCESSFUL` (a partly kept import run), an optional `origin` on case actions (`AI_PROPOSED`, `AI_MODEL`, `STANDARD_REPLY`) and an optional `details` map of codes and numbers on lake actions. Each optional field is in the record's digest only when present, so older records keep their digests.

## D7: delivery pipeline

![D7 delivery: the CI jobs on a pull request and the Build and Deploy jobs on main](diagrams/d7-delivery-pipeline.png)

A pull request runs `ci.yml`; `ci-gate` is the one required check. It includes Semgrep (`sast`, which blocks on
ERROR findings) and Checkov (`iac-scan`, which reports only until its first findings are triaged). A passive
OWASP ZAP baseline of the dev website is a separate workflow, `zap-baseline.yml`, started by hand. Merging to `main` runs `cd.yml`, which
builds what changed, records the release and deploys it to dev when dev is running, with the
`AWS_TERRAFORM_ROLE` assumed through GitHub's OIDC provider. That role is created outside Terraform
([cloud setup](../cloud/setup.md)).

## D8: resilience

![D8 resilience: what happens when a task, a zone, the database writer, the cache primary, the data or the region fails](diagrams/d8-resilience.png)

Each service runs at least two tasks, spread over two Availability Zones, behind an internal ALB that checks
their health. Aurora has a writer in one zone and one or two readers in the other; it promotes a reader if the
writer fails. Valkey has a replica with automatic failover, and while the cache is down transaction pages are
read from Aurora. AWS Backup copies Aurora, the audit table and the documents bucket every 12 hours into a
vault in ap-southeast-1. The targets are **RTO 12 hours, RPO 12 hours**, met for every failure inside the
region. Losing the region cannot be recovered in this account: the course organisation's service control
policy allows only ap-southeast-1, so no backup is copied anywhere else
([disaster recovery](../cloud/disaster-recovery.md)).

## D9: Smart Case Desk intake with no single point of failure

![D9 UC-04: a client email becomes a case with no single point of failure](diagrams/d9-uc04-no-single-point-of-failure.png)

D9 follows one availability requirement end to end: every client email becomes a case within 300 seconds,
with or without Bedrock. Each step has a second path. Case service tasks run in both zones and any of them can
take any email; the case-intake queue gives an email to another task if one dies, and moves it to the
dead-letter queue with an alarm after 5 tries. Bedrock is the one dependency without a copy, so the task sorts
the email with keyword rules when Bedrock fails or its breaker is open, and flags the case for the Agent to
confirm ([classification](../services/client-request-case-management/README.md#classification)). Gmail is
Google's service; while it is down, emails wait in the mailbox for the next sync.

## D10: security layers, UC-01 in depth

![D10 security: the layers a request passes, with the security groups](diagrams/d10-security-layers.png)

A request passes WAF and CloudFront, reaches the internal ALB only through CloudFront's VPC origin, and reaches a
task only from the ALB's security group. The task checks the Cognito token and asks User Management whether the
user may act now (S0a). Aurora and Valkey accept connections only from the application security group. The
red dashed frames are the security groups, each named in the table below. Layer 5 is UC-01: disabling a user ends their CRM sessions, so their next request is refused with 401 although
their token has not expired (target 5 s; 10 trials averaged 0.75 s, slowest 2.6 s).

## D11: UC-03 transaction reads, bottlenecks found and removed

UC-03 asks that an Agent's transaction page answers within 2 s for 95% of requests while bank files are being
imported. The sequence follows one read and marks where each bottleneck sits. **B1** and **B2** were found in the
design and removed. **B3** was found by the 1 s ramp load test and is not yet removed.

- **B1, import writes against reads.** An import commits 500 rows per transaction on the Aurora writer. Reads go to
  the reader endpoint instead, so they never wait behind import locks or compete for the writer.
- **B2, the same page read again.** A page is cached in Valkey for 60 s under a key of entity, client, filter, sort
  and page. Each import run bumps the cache generation, so a page is never older than the last import. If Valkey
  fails or takes over 200 ms, the service skips it for 30 s and reads Aurora: slower, but still correct.
- **B3, the live authorization check under a burst.** With 105 users starting in 1 s, the first checks reached a
  User Management that had not yet served one. Each request's one-time setup in its web, security and persistence
  layers made them all take over 250 ms, and the circuit breaker, then opening after 10 calls for 30 s, turned 34
  timeouts into 503s for most of the test (fail closed). More tasks and a larger database did not help, because
  every new task is just as cold and the database was not the wait (commit latency 0.7 ms). Reproduced locally,
  the same burst took up to 620 ms cold and 61 ms after one earlier request. User Management now warms itself up
  before taking traffic, and the breaker judges 50–100 calls and reopens after 5 s. At the agreed ramp, 100
  agents averaged 0.68 s, with 95% within 1 s.

```mermaid
%% id: d11-uc03-read-bottlenecks
sequenceDiagram
  autonumber
  actor Agent as Agent browser
  participant CM as Client Management
  participant UM as User Management
  participant VK as Valkey page cache
  participant RD as Aurora reader
  participant WR as Aurora writer
  participant Imp as Bank-file import
  Agent->>CM: GET /api/v1/clients/{id}/transactions (S0a token check)
  CM->>UM: authorization check, 1 s timeout on dev
  Note over CM,UM: B3 identified, not yet removed:<br>a 1 s burst of new sign-ins<br>queues on a row lock, checks pass 250 ms,<br>the breaker opens 30 s, requests get 503
  UM-->>CM: granted
  CM->>VK: get page by key
  alt cached
    VK-->>CM: page, under 60 s old
  else missing, or Valkey down (skipped 30 s)
    CM->>RD: read page
    Note over RD,WR: B1 removed: reads use<br>the reader endpoint, never<br>the writer the import uses
    RD-->>CM: rows
    CM->>VK: put page, expires in 60 s
  end
  CM-->>Agent: 200 page
  Imp->>WR: commit 500 rows per chunk
  WR-->>RD: replication
  Imp->>VK: new cache generation after the run
  Note over VK,RD: B2 removed: repeat reads<br>come from the cache, and no page<br>outlives the import that changed it
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent's page asks for one page of a client's transactions. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/TransactionController.java#listClientTransactions` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#listClientTransactions` |
| 2–3 | Every read asks User Management first, with a 250 ms timeout and a circuit breaker. The first check for a sign-in takes a row lock. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuthorizationAdapter.java#check` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckService.java#check` · `services/client-management/src/main/resources/application.yml` |
| 4–5 | The service looks for the page in Valkey. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#cachedPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cache/ValkeyTransactionPageCache.java#get` |
| 6–7 | On a miss it reads the Aurora reader endpoint. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/database/ReaderDataSourceConfig.java#read` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/database/ReaderRoutingDataSource.java#determineCurrentLookupKey` |
| 8–9 | The page is stored for 60 s and returned. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cache/ValkeyTransactionPageCache.java#put` |
| 10–12 | The import writes in chunks on the writer, then starts a new cache generation. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importFiles` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cache/ValkeyTransactionPageCache.java#invalidateAll` |

Options for B3, none built yet: open the CRM session once at sign-in rather than on the first API call, so
reads never take the lock; or let a check that finds the session already open skip the lock.
User Management's warm pool was raised to 20 tasks for the burst trial (#225), which shortens cold starts but not the lock wait.

## Elements and their Terraform

Every element D0 draws, with the Terraform resources behind it. Addresses are relative to `terraform/`
(`<root or module directory>/<type>.<name>`); a `.github/` or `docs/` path is a file. An element marked
"none" is not built by Terraform, and the reason is given. The diagram tests check that every address exists.
This table is written by `scripts/diagrams/generate.py`; do not edit it by hand.

<!-- terraform-table:start -->
| Element | Terraform | Switch |
|---|---|---|
| CRM web app (React SPA) | none: the staff member's browser |  |
| GitHub repo | none: GitHub |  |
| CI (ci.yml) / Trivy image + secret scan | `.github/workflows/ci.yml` |  |
| IAM role via OIDC (AWS_TERRAFORM_ROLE) | `.github/workflows/cd.yml` · `docs/cloud/setup.md` |  |
| Build & Deploy (cd.yml) / Terraform apply | `.github/workflows/cd.yml` |  |
| AWS WAF managed rules · rate limit / AWS WAF | `modules/api-edge/aws_wafv2_web_acl.main` |  |
| CloudFront | `modules/api-edge/aws_cloudfront_distribution.main` · `modules/api-edge/aws_cloudfront_vpc_origin.main` |  |
| Amazon Cognito TOTP MFA required | `modules/cognito/aws_cognito_user_pool.main` |  |
| pre-token Lambda | `modules/cognito/aws_lambda_function.pre_token` |  |
| sign-in-events Lambda | `environments/dev/aws_lambda_function.sign_in_events` · `environments/dev/aws_cloudwatch_log_subscription_filter.sign_in_failures` |  |
| sign-in queue SQS + DLQ | `environments/dev/module.sign_in_queue` |  |
| S3 · React app private, read by CloudFront only | `environments/dev/aws_s3_bucket.private` · `modules/api-edge/aws_cloudfront_origin_access_control.frontend` |  |
| case-intake SQS + DLQ | `environments/dev/module.case_intake_queue` | `enable_case_gmail` |
| Amazon ECR | `foundation/aws_ecr_repository.service` |  |
| S3 · Terraform state | `bootstrap/aws_s3_bucket.terraform_state` |  |
| AWS Backup · every 12 h vault in this region only | `environments/dev/aws_backup_plan.main` |  |
| VPC 10.0.0.0/16 | `modules/network/aws_vpc.main` |  |
| Public subnet 10.0.0.0/24 / Public subnet 10.0.1.0/24 | `modules/network/aws_subnet.public` |  |
| Private app subnet 10.0.10.0/24 / Private app subnet 10.0.11.0/24 | `modules/network/aws_subnet.application` |  |
| Private data subnet 10.0.20.0/24 / Private data subnet 10.0.21.0/24 | `modules/network/aws_subnet.data` |  |
| NAT gateway | `modules/network/aws_nat_gateway.main` |  |
| Internet gateway | `modules/network/aws_internet_gateway.main` |  |
| S3 gateway endpoint | `modules/network/aws_vpc_endpoint.s3` |  |
| Bedrock interface endpoint | `modules/network/aws_vpc_endpoint.interface` |  |
| Internal ALB | `modules/internal-alb/aws_lb.main` |  |
| Amazon ECS on AWS Fargate | `environments/dev/aws_ecs_cluster.main` |  |
| Cloud Map (crm.local) · the four CRM services run 2–10 tasks each across both AZs | `environments/dev/aws_service_discovery_private_dns_namespace.main` |  |
| Client Management / User Management / Case service / Engagement & Outreach | `modules/ecs-service/aws_ecs_service.main` · `environments/dev/module.service` |  |
| transaction import every 5 min | `environments/dev/aws_ecs_task_definition.transaction_import` |  |
| one-off jobs: provision, migrations, seed, keys | `environments/dev/aws_ecs_task_definition.provision` · `environments/dev/aws_ecs_task_definition.migration` · `environments/dev/aws_ecs_task_definition.seed_demo` · `environments/dev/aws_ecs_task_definition.runtime_keys` |  |
| lake-agent | `environments/dev/aws_ecs_service.lake_agent` | `enable_lake` |
| lake export every 15 min | `environments/dev/aws_ecs_task_definition.lake_export` · `environments/dev/aws_scheduler_schedule.lake_export` | `enable_lake` |
| lake judge 02:00 daily | `environments/dev/aws_ecs_task_definition.lake_judge` · `environments/dev/aws_scheduler_schedule.lake_judge` | `enable_lake` |
| notetaker-transcription | `environments/dev/aws_ecs_service.notetaker_transcription` |  |
| Vexa host: 1 EC2 instance, either AZ image: Docker Hub | `environments/dev/aws_autoscaling_group.vexa_host` · `environments/dev/aws_ecs_service.vexa` |  |
| Aurora PostgreSQL 17 · writer | `modules/aurora/aws_rds_cluster.main` · `modules/aurora/aws_rds_cluster_instance.writer` |  |
| ElastiCache Valkey · primary / Valkey · replica | `modules/valkey/aws_elasticache_replication_group.main` |  |
| Aurora · readers (1–2, autoscaled) | `modules/aurora/aws_rds_cluster_instance.reader` |  |
| Amazon Bedrock | none: AWS managed service, called with IAM grants in services.tf, documents.tf and lake.tf |  |
| Amazon Transcribe browser speech (presigned) notetaker audio | none: AWS managed service, called with IAM grants in services.tf and notetaker.tf |  |
| S3 documents cases/ · onboarding/ | `environments/dev/aws_s3_bucket.documents` |  |
| document-reads SQS + DLQ / document-readings · client-onboarding-readings | `environments/dev/module.document_queue` |  |
| document-reader Lambda | `environments/dev/aws_lambda_function.document_reader` |  |
| S3 Tables bucket Iceberg, de-identified | `environments/dev/aws_s3tables_table_bucket.lake` · `environments/dev/aws_s3tables_namespace.crm` | `enable_lake` |
| Glue catalog | `environments/dev/aws_glue_catalog.s3tables` | `enable_lake` |
| Athena workgroup | `environments/dev/aws_athena_workgroup.lake` | `enable_lake` |
| lake-agent table answers · feedback | `environments/dev/aws_dynamodb_table.lake_agent` | `enable_lake` |
| S3 bank-files inbound/ · processing/ processed/ · failed/ | `environments/dev/aws_s3_bucket.bank_files` |  |
| Bank VPC 10.200.0.0/16 · not peered | `environments/dev/aws_vpc.bank` | `enable_transaction_simulator` |
| IGW | `environments/dev/aws_internet_gateway.bank` · `environments/dev/aws_route.bank_internet` | `enable_transaction_simulator` |
| simulator · Fargate every 15 min | `environments/dev/aws_ecs_task_definition.bank_file_producer` · `environments/dev/aws_scheduler_schedule.bank_file_producer` · `environments/dev/aws_security_group.bank_simulator` | `enable_transaction_simulator` |
| upload page Lambda · URL | `environments/dev/aws_lambda_function.bank_upload` · `environments/dev/aws_lambda_function_url.bank_upload` · `environments/dev/aws_security_group.bank_upload` | `enable_transaction_simulator` |
| EventBridge Scheduler: transaction import every 5 min | `environments/dev/aws_scheduler_schedule.transaction_import` |  |
| EventBridge bus scrooge-crm-dev-events | `environments/dev/aws_cloudwatch_event_bus.main` · `environments/dev/aws_cloudwatch_event_rule.audit` |  |
| audit SQS + DLQs | `environments/dev/module.queue` · `environments/dev/aws_sqs_queue.audit_routing_dead_letter` |  |
| audit-ingestion Lambda | `environments/dev/aws_lambda_function.audit_ingestion` |  |
| DynamoDB audit create-only writes | `environments/dev/aws_dynamodb_table.audit` |  |
| client-erasure SQS cases · outreach | `environments/dev/module.client_erasure_queue` · `environments/dev/aws_cloudwatch_event_rule.client_erased` |  |
| Amazon SES client links · email-change codes | `foundation/aws_sesv2_email_identity.sender` |  |
| Gmail · case intake, replies / Google Calendar · briefs | none: Google API | `enable_case_gmail` |
| Google Meet · notetaker bot | none: Google service |  |
| Shield Standard | none: AWS default protection; nothing to configure |  |
| IAM | `modules/ecs-service/aws_iam_role.service` · `environments/dev/aws_iam_role.execution` |  |
| KMS | `environments/dev/aws_kms_key.main` |  |
| Secrets Manager | `environments/dev/aws_secretsmanager_secret.runtime` · `environments/dev/aws_secretsmanager_secret.database` |  |
| GuardDuty | `security/aws_guardduty_detector.main` |  |
| CloudWatch | `environments/dev/aws_cloudwatch_metric_alarm.dead_letter` · `environments/dev/aws_cloudwatch_log_group.task` |  |
| CloudTrail | `security/aws_cloudtrail.main` |  |
| SNS alarms topic | `environments/dev/aws_sns_topic.alarms` |  |
| Dashboards | `environments/dev/aws_cloudwatch_dashboard.main` · `environments/dev/aws_cloudwatch_dashboard.ai` |  |
| AWS Budgets | `environments/dev/aws_budgets_budget.bedrock` |  |
<!-- terraform-table:end -->

The detail views add these, also checked against Terraform:

| Element | Terraform | View |
|---|---|---|
| ALB security group | `modules/internal-alb/aws_security_group.ingress` · `modules/internal-alb/aws_vpc_security_group_ingress_rule.cloudfront` | D10 |
| Application security group | `environments/dev/aws_security_group.application` · `environments/dev/aws_vpc_security_group_ingress_rule.load_balancer_tls` | D10 |
| Database security group | `modules/aurora/aws_security_group.database` · `modules/aurora/aws_vpc_security_group_ingress_rule.database` | D10 |
| Cache security group | `modules/valkey/aws_security_group.cache` · `modules/valkey/aws_vpc_security_group_ingress_rule.cache` | D10 |
| Lake export schedule | `environments/dev/aws_scheduler_schedule.lake_export` | D6 |
| S3 frontend artifacts | `foundation/aws_s3_bucket.frontend_artifacts` | D7 |

## Dev compared with production

Dev is the only environment. These are the settings in Terraform on `main` that suit a shared student dev
account but not a bank's production system.

| Area | Dev on main | Production would need |
|---|---|---|
| Region loss | One region. AWS Backup every 12 hours and Aurora point-in-time restore (7 days) stay in ap-southeast-1; the account's policy denies every other region, so region loss is not recoverable. | An account that allows a second region, with `enable_cross_region_backup` on and restores rehearsed, to meet RTO 12 h / RPO 12 h. |
| Aurora | Serverless v2, 0.5 to 4 capacity units, one writer and one or two readers (autoscaled on CPU). No deletion protection and no final snapshot. | Deletion protection, a final snapshot, longer backup retention, and capacity and readers sized to the load. |
| Valkey | Two `cache.t4g.micro` nodes with automatic failover, no snapshots. Client Management caches transaction pages for 60 s. | Snapshots and node sizes chosen for what it caches. |
| Pausing | The `paused` switch stops the services, NAT gateways and cache and lets Aurora pause, to save cost. | Always on. |
| Domain and certificates | CloudFront's default `*.cloudfront.net` certificate; no Route 53 or ACM. CloudFront reaches the ALB over HTTP inside AWS. | The bank's domain with an ACM certificate and Route 53, and HTTPS from CloudFront to the ALB. |
| Calls between services | Plain HTTP on port 8080 through Cloud Map, inside the VPC. | Encrypted, authenticated service-to-service calls. |
| Bedrock | Reached through a VPC interface endpoint. The models are called through APAC or global inference profiles, because none is offered in ap-southeast-1 alone. | The same, with the bank's view on where prompts may be processed. |
| Alarms | CloudWatch alarms and a Bedrock budget alert publish to an SNS topic, which emails `alarm_email` only when that variable is set. Dashboards for the services and AI calls. | Alarms that reach an on-call rota. |
| WAF logs | Off: the account's policy denies CloudWatch Logs in us-east-1, where CloudFront's web ACL must log. | Blocked and counted requests logged. |
| Staff invitations | Sent by Cognito's own email sender, which has a small daily limit. | Cognito sending through SES from the bank's domain. |
| Optional features | `enable_lake`, `enable_case_gmail` and `enable_transaction_simulator` are off by default; `enable_notetaker` is on. | On as the bank needs them. The transaction simulator stands in for the core banking system and would be replaced by the bank's own files. |
| Notetaker | On by default: one Vexa host in an Auto Scaling group that replaces it in either zone and 2 to 6 transcription tasks, with alarms and a dashboard. Still a preview: not yet tried in a real Google Meet call. | Tried in real calls before anyone relies on it. |
| Log retention | 7 to 30 days. | Set by the bank's records policy. |
| Deployment | Merging to `main` deploys to dev. | Separate staging and production accounts, with an approval before production. |

## Keeping the diagrams true

The drawings are generated; edit the model, not the `.drawio` files.

- `scripts/diagrams/solution_model.py` holds D0; `feature_views.py` and `system_views.py` place D0's elements
  in D1 to D10.
- `python3 scripts/diagrams/generate.py --export` writes every `.drawio`, `.png` and `.svg` (needs
  [draw.io desktop](https://www.drawio.com)) and the element table above.
- A change that an open pull request brings is modelled with `planned_in_pr`, `removed_in_pr`,
  `gate_removed_in_pr` or `label_after`, keyed by the branch's short name. It is drawn only once that key is in
  `MERGED` in `solution_model.py`; until then the element table above gains a column naming the pull request.
- `python3 scripts/diagrams/sequences.py --render` checks the sequence diagrams' code references and renders
  them to [diagrams/sequences/](diagrams/sequences/) (needs Node.js for mermaid-cli).
- `python3 -m unittest discover -s scripts/diagrams/tests` runs in CI. It fails when an element names
  Terraform that does not exist, a view's numbers stop matching its sequence diagram, a cited file or symbol
  disappears, D7's jobs differ from the workflows, a committed `.drawio` is stale, or a relative link or image in
  these pages is broken.
