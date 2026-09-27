# Shared audit operations

User Management owns the one shared audit store for each legal-entity deployment. Account Management and Client Management are producers. They commit audit intent to their own PostgreSQL outboxes and deliver it through User Management's internal API; they never touch DynamoDB. The design record is item 3 of `services/account-mgmt/docs/decision-and-verification-register.md`. The wire contract is `services/user-management/openapi/user-management-v1.yaml`.

```
Account outbox ──POST /internal/v1/audit-events──┐
Client outbox  ──POST /internal/v1/audit-events──┼──> User Management ──> DynamoDB (create-only)
Client activity <─GET /internal/v1/clients/{id}/audit-events──┘      User outbox ──┘
```

## 1. Infrastructure

`infra/shared-audit-stack.yaml` is deployed once per legal entity and environment, before any producer is switched on. It creates:

- `crm-shared-audit-events-<entity>-<env>`, keyed on `event_id`, with two indexes:
  - `audit-list-by-occurred-at`, the newest-first combined view, which projects safe fields only
  - `audit-by-source-resource`, used for filtered Client activity
- A customer-managed KMS key with rotation, point-in-time recovery, deletion protection (`DeletionProtection=true` by default), `Retain` deletion and replacement policies, and no TTL.
- A table resource policy that denies `DeleteItem`, `UpdateItem`, `BatchWriteItem`, PartiQL update/delete and `DeleteTable` to every principal. Events are create-only.
- `UserManagementSharedAuditAccessPolicy`, which allows only `PutItem`, `GetItem` and `Query`, plus key use through DynamoDB. Attach it to the User Management ECS task role and to no other role.

`SharedAuditStackContractTest` (User Management) keeps the template's keys, indexes, projection and safeguards identical to what `DynamoDbAuditAdapter` expects. `cfn-lint -t infra/*.yaml` runs in the `infrastructure` job of `.github/workflows/ci.yml`.

```bash
aws cloudformation deploy \
  --template-file infra/shared-audit-stack.yaml \
  --stack-name crm-<entity>-<env>-shared-audit \
  --capabilities CAPABILITY_NAMED_IAM \
  --parameter-overrides Environment=<env> LegalEntityId=<entity>
```

## 2. Service wiring

All three services in one deployment must use **the same legal-entity string**. The owner compares it exactly and returns `403` on a mismatch.

User Management is deployed with `services/user-management/infra/main.tf` (Terraform), which builds on the shared module `infra/terraform/modules/crm-ecs-service`. Its inputs cover most of the rows below:
- `shared_audit_stack_name` reads the table name and access policy from this stack's exports, and attaches the policy to `task_role_name`.
- The API service runs with every dispatcher off.
- A separate `user-management-worker` service, 2 tasks with no load balancer, runs the audit, identity and notification dispatchers. `dispatchers_on_api = true` folds them into the API tasks for cost-constrained dev only.
- An alarm fires when no worker task is running.

The output `service_url` is the value for Account's `USER_SERVICE_URL` and Client's `CRM_USER_MANAGEMENT_BASE_URL`.

| Service | Setting | Value |
|---|---|---|
| User Management | `AUDIT_TABLE_NAME` | Stack output `SharedAuditTableName` |
| User Management | `LEGAL_ENTITY_ID` | Same value as Client's `CRM_LEGAL_ENTITY_ID` and Account's `CRM_LEGAL_ENTITY_ID` |
| User Management | `COGNITO_ACCOUNT_SERVICE_CLIENT_ID` | Account's User Management machine client ID (Account `USER_MANAGEMENT_CLIENT_ID`) |
| User Management | `COGNITO_CLIENT_SERVICE_CLIENT_ID` | Client's User Management machine client ID (Client `CRM_USER_MANAGEMENT_CLIENT_ID`) |
| User Management | Task role | Attach stack output `UserManagementSharedAuditAccessPolicyArn` |
| User Management | `AUDIT_DISPATCHER_ENABLED` (plus identity and notification) | `true` on the `user-management-worker` service only; set by Terraform |
| Account Management | `USER_SERVICE_URL`, `USER_MANAGEMENT_CLIENT_ID`, `USER_MANAGEMENT_CLIENT_SECRET` | Existing Terraform inputs; audit reuses them through the `user-management-audit` registration |
| Client Management | `CRM_USER_MANAGEMENT_BASE_URL`, `CRM_USER_MANAGEMENT_CLIENT_ID`, `CRM_USER_MANAGEMENT_CLIENT_SECRET` | Existing CloudFormation inputs; audit reuses them through the `user-management-audit` registration |

The machine clients must be allowed these Cognito resource-server scopes:

| Machine client | Scopes |
|---|---|
| Account → User Management | `user-management/authorization.check`, `user-management/audit-events.write` |
| Client → User Management | `user-management/authorization.check`, `user-management/audit-events.write`, `user-management/audit-events.read` |

Cognito is not defined in this repository's IaC. Apply the grants to each legal entity's existing user pool with `scripts/grant-shared-audit-scopes.sh`. The guided script:

- adds the two audit scopes to the `user-management` resource server;
- updates both app clients while sending every other setting back unchanged (Cognito resets omitted fields);
- removes the read scope from Account;
- mints real client-credentials tokens to verify the scope claims.

It saves only identifiers, to the gitignored `.env.shared-audit-scopes`. Use `ENV_FILE=.env.shared-audit-scopes.<entity>` per entity.

## 3. Rollout order

1. Deploy `shared-audit-stack.yaml`, and verify the table is `ACTIVE`, PITR is enabled and SSE uses the new key.
2. Grant the Cognito scopes (section 2) and confirm that a client-credentials token for each machine client carries them.
3. Deploy User Management (`terraform -chdir=services/user-management/infra apply`) with the settings above. Check that `POST /internal/v1/audit-events` answers `401` without a token, and `403` for a token that lacks the write scope.
4. Deploy Account Management, which applies Flyway V5. Existing outbox rows become `PENDING` and deliver automatically.
5. Deploy Client Management. Pending Client outbox rows deliver through the new adapter.
6. Confirm that each producer's `DELIVERED` count rises and its `FAILED` backlog stays at zero (section 5).

Producers keep audit intent in their outboxes while User Management is down. Deploying them before step 3 causes delays but loses nothing.

## 4. Rollback and clean development recreation

**Rollback.** Roll the producers back first, then User Management. Client's previous image wrote to DynamoDB directly with a different schema and IAM grant. Both were removed, so a Client rollback past this change also needs the previous data-stack policy and would diverge from the shared store. Prefer rolling forward. Account's V5 migration is backward-compatible only with images that know `actor_id`, so never roll Account back past it. The table is retained on stack deletion.

**Clean development recreation.** Development audit data may be discarded; production data never is.

1. Stop the dispatchers: scale the `user-management-worker` service to zero (`worker_desired_count = 0`), `CRM_AUDIT_DISPATCHER_ENABLED=false` for Client, and scale Account to zero.
2. Redeploy the stack with `DeletionProtection=false`.
3. Remove the table's `DenyAuditMutation` resource policy (`aws dynamodb delete-resource-policy --resource-arn <table-arn>`), then delete the table.
4. Redeploy the stack with the default parameters to recreate it.
5. Re-enable the dispatchers. Outbox rows that are still pending deliver into the new table. Rows already `DELIVERED` are not replayed.

The earlier Client-owned table `crm-audit-events-<entity>-<env>`, which used a different key schema, is no longer referenced. Delete it manually once no rollback to the old Client image is needed.

## 5. Observability

No metric tag or log line carries payloads, tokens, actor IDs, or client/account identifiers. Diagnostic fields are the event ID, action, source service, outcome or category, and attempt count.

| Service | Metric | Alert when |
|---|---|---|
| User Management | `crm.audit.ingestion{source,outcome}`, where `outcome` is `ACCEPTED`, `ALREADY_PRESENT`, `CONFLICTED`, `UNAVAILABLE`, `FORBIDDEN` or `REJECTED` | any `CONFLICTED`; sustained `UNAVAILABLE`; any `FORBIDDEN` (misconfigured caller or legal entity) |
| User Management | Existing outbox backlog gauges (not yet exported: the service exposes only `health` and `info`, so alarming on them needs a metrics exporter first) | `PENDING` growing, or `FAILED` above zero |
| User Management | `ECS/ContainerInsights` `RunningTaskCount` for the worker | Terraform alarm `<entity>-user-management-worker-not-running` below 1 |
| Account Management | `crm.audit.delivery.attempts{outcome}`, `crm.audit.delivery.terminal{category}`, `crm.audit.delivery.backlog{status}` | any terminal increment; `FAILED` backlog above zero; `PENDING` growing |
| Client Management | `crm.audit.dispatch.success`, `.failure`, `.failed_permanent`, `.redrive`, `.terminal{category}` | `AuditOutboxDeadLetterAlarm` (`infra/observability-stack.yaml`) on any permanent failure |

Terminal categories are the same across producers: `INTEGRITY_CONFLICT` (a `409`: the owner holds different content for the event ID), `PERMANENT_REJECTION` (other `4xx`: contract, credential, scope or legal-entity error) and `RETRY_EXHAUSTED` (three retryable failures). A conflict is an integrity incident. Investigate it before any redrive, and never delete or overwrite the stored event.

## 6. Redrive

Fix the cause first: owner health, credentials, scopes, or the legal-entity setting. Redrive puts the event back to `PENDING` with a fresh three-attempt budget. The event ID is unchanged, so an event that actually reached the store returns `200 ALREADY_PRESENT` and is marked delivered.

- **Client Management:** follow `services/client-management/RUNBOOK.md` Procedure 4. It covers the SQL batch and `AuditOutboxDispatcher.redriveAuditEvent(eventId)`.
- **Account Management:** run the `redrive-audit-event` one-off ECS maintenance task described in `services/account-mgmt/docs/operations.md`.
- **User Management:** its own outbox has no authenticated redrive API, by design (see `docs/AUDIT.md`).

## 7. Open operational items

- **Cognito scope grants.** The user pool, resource servers and app clients are managed outside this repository. Run `scripts/grant-shared-audit-scopes.sh` once per legal entity (section 2) and record the verified result in the register.
- **User Management metrics export.** Wire an exporter (Prometheus or OTLP) so the audit `PENDING`/`FAILED` backlog gauges and `crm.audit.ingestion` can be alarmed on in CloudWatch.
- **Public entry point.** Browser traffic still has no way in; every load balancer is internal. The planned edge (API Gateway HTTP API plus VPC Link) must route `/api/v1/clients/{clientId}/accounts` to Account *before* the `/api/v1/clients*` prefix that goes to Client.
- **AWS-only verification.** Every row of the register's "AWS-only verification flags" table remains pending until it is executed in AWS and recorded with evidence.

## 8. Service independence

User Management, Client Management and Account Management remain separate deployable microservices. Each owns its Spring Boot artifact, container image, database schema, configuration namespace and infrastructure lifecycle. The root Maven POM and unified CI workflow orchestrate repository-wide verification only; neither creates a combined runtime artifact.

Each producer keeps a local canonical audit fixture so its own tests run without reading another service's source tree. `scripts/check-shared-audit-contracts.py` performs fixture equality at repository level, preserving contract drift detection without introducing a service-to-service build dependency.
