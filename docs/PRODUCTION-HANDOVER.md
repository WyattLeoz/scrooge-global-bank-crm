# Production AWS account handover checklist

Prepared against the repository configuration on 19 October 2026. This checklist covers moving the CRM to a separate AWS production account. It records configuration and readiness requirements; it does not authorize a deployment or represent completed production verification.

## 1. Account and deployment details

- [ ] Production AWS account ID and approved AWS region.
- [ ] Infrastructure owner, application owner, security contact, and incident contact.
- [ ] Approved deployment identity/role and how operators obtain access.
- [ ] Production application URL, API URL, DNS zone, and TLS certificate ARN.
- [ ] Release commit, image tags/digests, ECR repository URLs, and build instructions.
- [ ] Terraform root, backend/state location, lock mechanism, variables, and deployment commands.
- [ ] Document which resources already exist and which must be provisioned in the production account.
- [ ] Keep production state, databases, secrets, and credentials separate from development.

**Current gap:** `terraform/environments/prod/` does not exist. The existing development Terraform configuration is a reference for review, not a production deployment root. Do not apply it to production unchanged. All AWS infrastructure changes must use Terraform; changes to existing infrastructure require approval under `AGENTS.md`. Shared bootstrap infrastructure must not be changed during routine deployment work.

## 2. Production resources and identifiers

- [ ] PostgreSQL endpoints, database names, service-specific credentials, TLS requirements, network access, and migration runner.
- [ ] Cognito user-pool ID, issuer URL, hosted-login domain, public SPA app-client ID, machine app-client IDs, and OAuth scopes.
- [ ] Production Cognito callback/logout URLs matching the frontend. The sign-in callback path is `/sign-in/callback`.
- [ ] MFA configuration, invitation delivery, password policy, and account-recovery procedures.
- [ ] User/admin audit DynamoDB table name or ARN.
- [ ] Client/account/transaction/import audit DynamoDB table name or ARN.
- [ ] Both tables have String partition key `event_id` and the `audit-list-by-occurred-at` index: partition `audit_list_partition`, sort `audit_list_sort`, projection ALL.
- [ ] The client audit table also has `audit-by-source-resource`: partition `source_resource_partition`, sort `source_resource_sort`, projection ALL.
- [ ] DynamoDB encryption, backup/PITR, and retention settings are documented.
- [ ] Secrets Manager secret names/ARNs and required JSON fields are documented; hand over access instructions rather than plaintext values.
- [ ] SES sender/domain verification, delivery permissions, and production recipient readiness in the chosen region.
- [ ] EventBridge bus, import schedule, retry/dead-letter destinations, and monitoring.
- [ ] Real external core-banking URL, OAuth token URL, credentials, source identifier, and connectivity requirements.

The two audit tables must be accessible through the region configured for User Management. Their schema and IAM grants must match the application. Changing a table setting does not copy existing audit records.

## 3. User Management production configuration

Configure these variables on the deployed runtime. The local reference is `services/user-management/.env.example`.

| Settings | Production values to provide |
| --- | --- |
| `AWS_REGION` | Production resource region |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | User Management PostgreSQL connection and credentials; use TLS as required |
| `COGNITO_USER_POOL_ID`, `COGNITO_ISSUER_URI` | Production pool and matching issuer |
| `COGNITO_HUMAN_CLIENT_ID` | Production public SPA client ID |
| `COGNITO_CLIENT_SERVICE_CLIENT_ID`, `COGNITO_ACCOUNT_SERVICE_CLIENT_ID`, `COGNITO_TRANSACTION_SERVICE_CLIENT_ID` | Approved distinct machine-client IDs; retain configured contract identities without inventing new service implementations |
| `LEGAL_ENTITY_ID` | Deployment legal-entity identifier, matching Client Management and stored data |
| `AUDIT_TABLE_NAME` | User/admin audit table name or ARN |
| `CLIENT_AUDIT_TABLE_NAME` | Separate client/account/transaction/import audit table name or ARN |
| `VERIFICATION_SECRET_ID` | Email-verification secret name or ARN |
| `ROOT_BOOTSTRAP_EMAIL_SECRET_ID` | Root bootstrap email secret name or ARN; secret plaintext contains only the approved Root email |
| `NOTIFICATION_SENDER_ADDRESS` | Verified production sender |
| `CLIENT_MANAGEMENT_BASE_URL` | Reachable production Client Management service URL |
| `IDENTITY_DISPATCHER_ENABLED`, `AUDIT_DISPATCHER_ENABLED`, `NOTIFICATION_DISPATCHER_ENABLED` | Explicit worker settings; identify which runtime instances own each enabled worker |

Keep the legal-entity identifier consistent with any migrated records. It is a data/authorization boundary, not a label to rename automatically from `TEST` to `PROD`.

## 4. Client Management production configuration

Use `SPRING_PROFILES_ACTIVE=prod`. Check `services/client-management/src/main/resources/application-prod.yml`; its variable names differ from the local profile.

| Settings | Production values to provide |
| --- | --- |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Client Management production database and injected credentials |
| `AWS_REGION`, `CRM_LEGAL_ENTITY_ID` | Production region and matching legal entity |
| `CRM_USER_MANAGEMENT_BASE_URL` | Reachable internal User Management URL; no `localhost` between separate containers |
| `CRM_USER_MANAGEMENT_CLIENT_ID`, `CRM_USER_MANAGEMENT_CLIENT_SECRET` | Cognito machine client and injected secret |
| `CRM_COGNITO_ISSUER_URI`, `CRM_COGNITO_JWK_SET_URI`, `CRM_COGNITO_ALLOWED_CLIENT_IDS` | Production issuer, its JWKS URL, and approved public app-client IDs |
| `CRM_COGNITO_TOKEN_URI` | Production Cognito OAuth token endpoint; the `prod` profile uses this instead of local `CRM_USER_MANAGEMENT_TOKEN_URI` |
| `CRM_CRYPTO_KEY_ID`, `CRM_CRYPTO_SECRET_KEY` | Production payload-encryption key identifier and secret; preserve the correct keys for any migrated ciphertext |
| `CRM_EVENTBRIDGE_BUS_NAME` | Production business-event bus |
| `CRM_SES_REGION`, `CRM_SES_FROM_ADDRESS` | SES region and verified sender |
| `CRM_AUDIT_DISPATCHER_ENABLED`, `CRM_ACCOUNT_AUDIT_DISPATCHER_ENABLED`, `CRM_TRANSACTION_READ_AUDIT_DISPATCHER_ENABLED`, `CRM_IMPORT_AUDIT_DISPATCHER_ENABLED` | Enable delivery on the intended service runtime once its dependencies are verified |
| `CRM_EMAIL_DISPATCHER_ENABLED`, `CRM_ACCOUNT_NOTIFICATION_DISPATCHER_ENABLED` | Explicit notification worker settings |
| `crm.client.business-events.dispatcher-enabled` | Business-event worker setting; inject through a supported deployment configuration property/environment mapping |
| `CRM_REGION_COUNTRY`, `CRM_REGION_STATE`, `CRM_REGION_CALENDAR_ZONE` | Business region/calendar; existing defaults are Singapore and Asia/Singapore |

Client Management retains local PostgreSQL audit outboxes and sends events to User Management's authenticated audit API. Both DynamoDB table settings belong to **User Management**; Client Management does not write directly to DynamoDB.

The `prod` profile disables automatic Flyway migration. Hand over the approved migration-task procedure and run it before starting the corresponding application version.

## 5. Transaction importer

- [ ] Record the importer image/version, execution schedule, task/Lambda identity, and database network access.
- [ ] Supply database URL/configuration and `CRM_IMPORT_DB_SECRET_ARN`; its secret JSON requires `username` and `password`.
- [ ] Supply `CRM_CORE_BANKING_OAUTH_SECRET_ARN`; its secret JSON requires `client_id` and `client_secret`.
- [ ] Supply `CRM_CORE_BANKING_BASE_URL`, `CRM_CORE_BANKING_TOKEN_URI`, `CRM_CORE_BANKING_SOURCE_SYSTEM`, and `CRM_LEGAL_ENTITY_ID`.
- [ ] Document page-size, timeout, maximum-pages-per-run, checkpoint, retry, and rejection handling.
- [ ] Keep `CRM_IMPORT_TRIGGER_ENABLED=false` when the external scheduler owns the import trigger.
- [ ] Keep production banking credentials on the importer; the existing ECS design uses disabled sentinels for its inactive banking registration.
- [ ] Do not run the dummy transaction bootstrap or loopback simulator in production.
- [ ] If migrating banking history, retain source identities and review checkpoint/cursor compatibility with the production source before resuming imports.

## 6. Frontend runtime configuration

Supply production values in the deployed `/runtime-config.json`. The reference file is `frontend/public/runtime-config.json`.

- [ ] `environment`: production label.
- [ ] `apiBaseUrl`: production API base; `/api` works only when production routing supports it.
- [ ] `awsRegion`: production Cognito region.
- [ ] `cognitoUserPoolId`: production pool.
- [ ] `cognitoClientId`: production public SPA app client.
- [ ] `cognitoDomain`: production hosted-login domain.
- [ ] `cognitoScopes`: scopes registered and granted in the production pool.
- [ ] Verify callback/logout registration, HTTPS, API proxy routing, CORS where applicable, and SPA deep-link handling.
- [ ] Keep secrets out of the frontend runtime JSON.

## 7. IAM and secret delivery

- [ ] Use production workload roles for deployed services. A developer's local `AWS_PROFILE=itsa` does not configure production access.
- [ ] Separate the ECS **task role** (application AWS calls) from the **execution role** (image pull, log setup, and configured secret injection).
- [ ] User Management task role: `dynamodb:PutItem` and `dynamodb:GetItem` on both audit tables, and `dynamodb:Query` on their required indexes. `DescribeTable` is useful for operational checks.
- [ ] Scope all production policies to the production account, region, table/index ARNs, secrets, user pool, sender resources, and bus.
- [ ] Verify Cognito administrative permissions against the implemented invitation, password, account-status, and MFA workflows, including `AdminSetUserMFAPreference` where used.
- [ ] Grant each runtime only its required Secrets Manager, SES, EventBridge, and banking permissions.
- [ ] Verify execution-role `secretsmanager:GetSecretValue` and any required KMS decryption permission for ECS-injected secrets; verify task-role access for secrets fetched by application code.
- [ ] Document secret rotation. ECS environment-injected secret updates require new tasks to receive the updated values.
- [ ] Keep access keys, passwords, tokens, populated `.env` files, Terraform state/plans, and secret values out of Git and the handover document.

For ECS, distribute runtime settings through task definitions and Secrets Manager references. A production `.env` may be an inventory template, but the existing containers do not automatically load a developer's workstation `.env`.

## 8. Data and identity migration decision

- [ ] Explicitly choose a fresh production database or a controlled migration; do not mix test data into production implicitly.
- [ ] Record PostgreSQL backup/restore steps, schema versions, ownership records, and restore evidence.
- [ ] Decide whether existing audit history stays archived or is migrated, preserving event IDs and append-only integrity. Changing table names alone does not move it.
- [ ] A new Cognito pool requires a user migration/re-enrollment plan. Database user mappings reference provider subjects; changing only issuer/client IDs does not relink existing users.
- [ ] Document password/MFA handling and production Root setup, with the correct production bootstrap email secret.
- [ ] For migrated encrypted records, preserve their encryption material and key identifiers, or perform an explicitly designed re-encryption migration. Generating a new key alone cannot decrypt old ciphertext.
- [ ] Record cutover time, write/import freeze if applicable, reconciliation checks, rollback conditions, and who makes the cutover decision.

## 9. Deployment and acceptance checks

- [ ] Build and record immutable release artifacts; review the Terraform plan before any approved apply.
- [ ] Provision/verify resources and network reachability, then run the approved database migrations.
- [ ] Start User Management, verify identity configuration and health, and perform Root setup if required.
- [ ] Start Client Management and verify its internal authorization and audit machine scopes.
- [ ] Publish the frontend runtime configuration and test sign-in, MFA, logout, and role boundaries.
- [ ] Create/update/verify a controlled client and confirm local audit outbox entries are delivered to the client DynamoDB table.
- [ ] Confirm client activity contains only the owning agent's client events.
- [ ] Confirm user/admin events reach the user audit table and authorized admin history reads both stores.
- [ ] Run a controlled transaction import; verify run status, counts, rejections, checkpoints, and audit delivery.
- [ ] Test audit dependency failure, recovery/redrive, notification delivery, and worker backlog monitoring.
- [ ] Verify backup restore, application rollback compatibility, alert routing, and operator access.

## 10. Operational handover contents

- [ ] Resource inventory: account, region, ARNs, URLs, image digests, and owners.
- [ ] Environment-variable inventory with purpose, source, sensitivity, and per-service destination.
- [ ] Secret-reference inventory and rotation/access procedure; no plaintext secrets.
- [ ] Terraform and database migration instructions, release order, and rollback limitations.
- [ ] CloudWatch log groups, dashboards, alarms, retention, and incident contacts.
- [ ] Runbooks for unavailable dependencies, failed outboxes, safe redrive, import failures, and credential recovery.
- [ ] Backup/restore procedures and results; access-review and credential-rotation responsibilities.
- [ ] Test evidence, unresolved defects, blocked checks, and the exact deployed release.

**Known repository gaps to carry forward:** no production Terraform root; the current development Terraform wiring defines one audit table and does not yet supply `CLIENT_AUDIT_TABLE_NAME` or permissions for a second table. Review the production role permissions against the actual application APIs. Recent application changes are uncommitted until a release commit is created. This checklist does not change any infrastructure or claim production readiness.

## References

- Repository: `services/user-management/.env.example`, `services/client-management/.env.example`, `services/client-management/src/main/resources/application-prod.yml`, `frontend/public/runtime-config.json`.
- Operations: [Local setup](LOCAL-SETUP.md), [Shared audit operations](shared-audit-operations.md), [Client Management runbook](../services/client-management/docs/RUNBOOK.md).
- AWS: [ECS task IAM roles](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/task-iam-roles.html).
- AWS: [Inject Secrets Manager secrets into ECS](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/secrets-envvar-secrets-manager.html).
- AWS: [Cognito user migration](https://docs.aws.amazon.com/cognito/latest/developerguide/cognito-user-pools-import-using-lambda.html).
