# Shared audit operations

User Management owns the audit storage API per legal-entity deployment. Client Management
produces Client, Account, and Transaction audit intent in local PostgreSQL outboxes and delivers it
through User Management's internal API. Client Management never writes directly to DynamoDB.
The owner can route User Management events and Client Management events to separate DynamoDB tables.
Both use the same canonical event schema, append-only writes, retry/idempotency rules, and read APIs.

The former standalone Account contract fixtures are preserved under
`services/client-management/src/test/resources/contracts/audit/legacy-account/`. They are
compatibility evidence, not a deployed Account service.

```text
Client, Account, and Transaction outboxes
                  |
                  | POST /internal/v1/audit-events
                  v
          User Management ------> Client audit DynamoDB table (create-only)
                  ^
                  | GET /internal/v1/clients/{id}/audit-events
          Client activity view

User Management's own PostgreSQL outbox
                  |
                  v
          User Management ------> User/admin audit DynamoDB table (create-only)
```

Administrator audit listing merges both configured tables in descending occurrence-time/event-ID
order. Client activity reads only the configured Client table, scoped by legal entity and client.
An unavailable table fails the read with `503 AUDIT_STORE_UNAVAILABLE`; it does not silently omit
events or report a domain conflict.

## Local two-table configuration

Put both table settings in `services/user-management/.env`, because that service owns DynamoDB
access. `AUDIT_TABLE_NAME` selects the user/admin table; `CLIENT_AUDIT_TABLE_NAME` selects the Client,
Account, Transaction, and import table. Use an existing table **name or ARN**, not an AWS console URL:

```dotenv
AUDIT_TABLE_NAME=your-user-audit-table
CLIENT_AUDIT_TABLE_NAME=your-client-audit-table
AWS_REGION=ap-southeast-1
AUDIT_DISPATCHER_ENABLED=true
```

If `CLIENT_AUDIT_TABLE_NAME` is omitted or blank, routing retains the original single-table behavior.
Both tables use the same region and AWS credentials. The required schema is documented in
`docs/LOCAL-SETUP.md`: String partition key `event_id`, index `audit-list-by-occurred-at`
(`audit_list_partition`, `audit_list_sort`, ALL projection), and client-table index
`audit-by-source-resource` (`source_resource_partition`, `source_resource_sort`, ALL projection).
The local identity needs `dynamodb:PutItem` and `dynamodb:GetItem` on both tables and `dynamodb:Query`
on the applicable indexes. Export the approved `AWS_PROFILE` in the shell running User Management;
setting it only in a Spring `.env` does not select the Java SDK profile.

In `services/client-management/.env`, enable the existing producers only after storage, machine
authentication, and IAM are ready:

```dotenv
CRM_AUDIT_DISPATCHER_ENABLED=true
CRM_ACCOUNT_AUDIT_DISPATCHER_ENABLED=true
CRM_TRANSACTION_READ_AUDIT_DISPATCHER_ENABLED=true
CRM_IMPORT_AUDIT_DISPATCHER_ENABLED=true
```

Restart User Management and Client Management. Check that pending outbox events become delivered,
then check the Client Activity tab and administrator audit history. Leave delivery disabled while
the destination is unavailable to avoid exhausting pending events' bounded retry budget.
No table is created and no existing audit history is copied or deleted by this configuration.
Switching tables does not migrate older client events that have already been delivered to the
previous table; review that history separately before switching a populated deployment.

## 1. Infrastructure ownership

All deployable AWS infrastructure is defined in Terraform. The active development root is
`terraform/environments/dev/`; reusable child modules are under `terraform/modules/`.

The development root defines:

- `aws_dynamodb_table.audit`, including the combined activity and source-resource indexes;
- the User Management task role permissions required to put, get, and query audit records;
- the Cognito resource-server scopes `user-management/audit-events.write` and
  `user-management/audit-events.read`;
- the Client Management machine client scopes used for authorization and audit delivery; and
- the User Management and combined Client Management ECS workloads.

The Account and Transaction Cognito client entries remain reserved placeholders. The active
combined producer uses the Client Management machine identity. Do not deploy a standalone Account
runtime from `terraform/reference/account-mgmt/main.tf.txt`; that file is non-deployable archival
text.

Never run `terraform apply` or `terraform destroy` without explicit approval. No AWS verification
has been performed for this repository state.

## 2. Runtime wiring

User Management and Client Management must use the same legal-entity value. User Management rejects
audit ingestion when the trusted deployment value does not match the event envelope.

| Runtime | Setting | Purpose |
|---|---|---|
| User Management | `AUDIT_TABLE_NAME` | User/admin audit DynamoDB table; original single-table default |
| User Management | `CLIENT_AUDIT_TABLE_NAME` | Optional separate Client/Account/Transaction/import audit table |
| User Management | `LEGAL_ENTITY_ID` | Trusted legal-entity identifier |
| User Management | `COGNITO_CLIENT_SERVICE_CLIENT_ID` | Identifies the active combined producer |
| Client Management | `CRM_LEGAL_ENTITY_ID` | Same trusted legal-entity identifier |
| Client Management | `CRM_USER_MANAGEMENT_BASE_URL` | User Management internal endpoint |
| Client Management | `CRM_USER_MANAGEMENT_CLIENT_ID` | Client Management machine client ID |
| Client Management | `CRM_USER_MANAGEMENT_CLIENT_SECRET` | Secret injected from Secrets Manager |

The active Client Management machine client carries:

- `user-management/authorization.check`
- `user-management/audit-events.write`
- `user-management/audit-events.read`

The source service is derived from the authenticated machine client's `client_id`; callers cannot
assert it in the request body. Consolidated Client, Account, and Transaction actions are accepted
from the `CLIENT_MANAGEMENT` audit source.

## 3. Deployment and verification order

Nothing is currently deployed to AWS. When deployment is authorized:

1. Review and plan `terraform/environments/dev/` without applying it.
2. Confirm the plan contains one shared audit table, User Management, and one combined Client
   Management runtime; it must not create a standalone Account runtime.
3. After separate approval, apply the Terraform root and confirm both workloads are healthy.
4. Verify `POST /internal/v1/audit-events` returns `401` without a token and `403` when the token
   lacks the write scope.
5. Submit synthetic Client, Account, and Transaction events through Client Management and confirm
   delivery plus idempotent replay.
6. Record AWS-only evidence before claiming cloud readiness.

Local verification does not prove AWS IAM, Cognito, ECS, KMS, or DynamoDB behavior.

## 4. Failure and redrive

Client Management commits audit intent locally with the business operation. If User Management is
unavailable, the outbox retains pending work and the dispatcher retries with bounded backoff.

Fix the cause before redrive: owner health, credentials, scopes, legal-entity configuration, or an
integrity conflict. The event ID remains unchanged, so an event already stored returns
`ALREADY_PRESENT` and can be marked delivered safely.

- Client, Account, and Transaction events: follow `services/client-management/docs/RUNBOOK.md`.
- User Management's own outbox has no authenticated redrive endpoint by design.
- Never delete or overwrite an immutable shared-audit record to force a replay.

An idempotency conflict means the owner already holds different content for the event ID. Treat it
as an integrity incident and investigate it before any retry.

## 5. Observability

Metrics and logs must not contain payloads, tokens, actor IDs, client IDs, account IDs, or
transaction IDs.

| Runtime | Signals |
|---|---|
| User Management | `crm.audit.ingestion{source,outcome}` and audit-store availability |
| Client Management | Client, Account, Transaction, and import outbox success, retry, terminal failure, and backlog signals |
| AWS platform | ECS health, task count, DynamoDB errors/throttling, and approved alarms defined by Terraform |

Alert on integrity conflicts, forbidden ingestion caused by configuration drift, sustained owner
unavailability, terminal delivery failures, and a growing pending backlog. Telemetry that has not
yet been exported must remain an explicit operational gap; do not create empty placeholder alarms.

## 6. Local contract checks

Each active producer contract fixture lives within Client Management. The preserved legacy Account
fixture remains available for compatibility comparison without creating a build dependency on the
removed service folder.

Run:

```bash
python3 scripts/check-shared-audit-contracts.py
```

Also run the affected Maven suites, parse the committed OpenAPI artifact, and use
`terraform fmt -check -recursive terraform`. These checks are repository evidence only and must not
be reported as an AWS deployment result.
