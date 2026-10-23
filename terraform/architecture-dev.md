# Development architecture and operations

## Infrastructure

The disposable dev root creates a Singapore VPC across AZs a and b, one NAT gateway per AZ, private ECS Fargate workloads, Cloud Map discovery, an internal ALB exposed through a CloudFront VPC origin, CloudFront HTTPS with WAF, private S3 buckets, Cognito, DynamoDB audit storage, and event/queue infrastructure. An Aurora PostgreSQL Serverless v2 writer in AZ a and reader in AZ b store four service databases with separate application and migration roles. Each instance uses the cluster scaling range of 0.5-4 ACUs. Valkey has a primary and replica across the two AZs with automatic failover. No Hong Kong resources are created.

User Management, Client Management, Client Request Case Management and Engagement Outreach are the default workloads. Each runs at least two Fargate tasks when started, with AZ rebalancing and CPU target tracking at 60% (maximum ten tasks). Outreach uses its own `engagement_outreach` database and schema on the existing Aurora cluster; its runtime role cannot run migrations.

## Outreach deployment and automatic synchronization

The ALB forwards `/api/v1/outreach` and `/api/v1/outreach/*` at priority 40 to Outreach. Client paths remain at priority 30, accounts at 31 and transactions at 32. Internal APIs, including immutable client snapshot exports, have no public ALB rule.

Outreach runs in integrated mode. It calls User and Client Management through Cloud Map at `http://user-management.crm.local:8080` and `http://client-management.crm.local:8080`. The explicit `CRM_OUTREACH_ALLOWED_PRIVATE_HTTP_ORIGINS` setting allows only those exact origins; other environments retain HTTPS/loopback defaults, and the exception never applies to the Cognito token endpoint. Database connections require TLS. Human sign-in remains the existing password/MFA flow with additional Outreach read/write scopes. A separate Outreach machine identity is registered by both receivers and receives only authorization-check, audit-write, client-access and Outreach-facts scopes.

For the first upgrade from a release without Outreach, publish all application, migration and database-tools images, then run **Dev Environment > target=dev > operation=plan**. Review the plan for unintended replacement/deletion of retained resources. After approval run **operation=apply**, leaving **enable_outreach_sync=false**. This full setup provisions the isolated database, runtime/migrator roles and runtime secret references, runs migrations and updates receiver services before Outreach. Automatic CD and resume reject a pre-Outreach release until this first setup is complete. Existing audit keys and machine credentials are preserved on repeated setup. No Outreach demo facts are seeded.

Before enabling sync, verify the new service's readiness and the real Cognito identity/scopes, User Management authorization/audit receiver, Client Management access/export receiver, database roles and private HTTP configuration. Through a separately approved **operation=apply**, set **enable_outreach_sync=true** while preserving the chosen Gmail/lake inputs. The switch is recorded in release metadata and preserved by subsequent CD, pause and resume operations. Migrations V1-V4 belong to Outreach; Client Management must have V19 snapshot exports. Do not modify existing Flyway history or checksums.

Sync captures Client Management facts through its API, never through source database credentials. The existing worker checks at startup and every minute, and starts another capture once 15 minutes have elapsed since the last publication. PostgreSQL advisory locking coordinates replicas; the pool keeps at least three idle connections, with five maximum, for the lock plus transactional work. Until the first complete publication, client-dependent/count-producing workflows return 503 intentionally. Readiness alone does not prove workflow readiness.

Acceptance after enablement requires a complete publication, real Agent/Admin queue/campaign reads, a contact action with fresh ownership authorization, and final shared audit delivery. Record only non-sensitive outcomes. Observe snapshot run failures, last successful publication/source age, connection/lock contention and audit backlog using the existing service logs and application metrics; do not expose internal metrics or test controls publicly. A source-age alarm must precede the one-hour freshness cutoff. See `docs/features/engagement-outreach/checkpoint-4-live-acceptance.md` for the full live checklist.

To stop new captures, apply with **enable_outreach_sync=false**; pause dev or stop Outreach workflows if recovery requires it. Disabling sync retains the last publication until the existing freshness cutoff. Preserve Aurora data, V19 receipts, V3 audit envelopes, V4 checkpoints/publications, history and keys; do not roll back to stale-unaware or nondurable application revisions. Key rotation is an explicit recovery operation, not a side effect of setup.

## Modules and state boundaries

The dev root calls eight child modules. They share the dev state; extracting a module introduces no new apply command.

| Module | Ownership |
| --- | --- |
| `network` | VPC, subnets, routes, zonal NAT, S3 endpoint |
| `ecs-service` | One service task, task IAM, discovery registration, ECS service and scaling |
| `internal-alb` | ALB security group, listener, target groups and routes |
| `aurora` | Database access rules, subnet group, cluster, writer and reader |
| `valkey` | Cache access rules, subnet group and replication group |
| `cognito` | Pool, domain, resource servers and app clients |
| `sqs` | One queue, its DLQ and redrive configuration |
| `api-edge` | CloudFront VPC origin, distribution, WAF, SPA routing and frontend bucket policy |

Environment wiring stays at the root. `main.tf` contains environment lookups and all eight module calls. `services.tf` contains service settings, permissions, container environment and routes. `platform.tf` owns shared ECS/Cloud Map/security/execution permissions; `database-jobs.tf` owns provisioning, migrations and bootstrap. `storage.tf` groups object storage, its shared encryption, audit storage and runtime secret metadata. `events.tf`, `observability.tf`, `model.tf` and `release.tf` cover event integrations, monitoring, optional inference and release tracking. Standard backend, provider, Terraform requirements, locals, variables, outputs and migration files remain separate. This follows [HashiCorp file organisation guidance](https://developer.hashicorp.com/terraform/language/style#file-names): standard filenames with logical groups where configuration size warrants them. File boundaries do not introduce additional state or apply commands. Root log groups cover disabled implemented services so disabling a workload retains its logs. The User bootstrap task reuses the service module's rendered container configuration and role.

The ALB module owns target groups independently of running tasks. Its listener-ready target outputs feed ECS, and its origin output feeds CloudFront. CloudFront can therefore appear in a service's environment without a module dependency cycle. Providers stay in the roots; `api-edge` receives the existing `aws.edge` alias.

State boundaries remain bootstrap, foundation, security, dev, and the independent document tester. The tester's configuration, deployment procedure and state are unchanged. CI validates it, but Dev Environment never applies or destroys it. Application source, service `infra` folders and Account Management remain outside this refactor.

## Database migrations

SQL remains alongside its service under `services/<service>/src/main/resources/db/migration/`. The four implemented services each publish a Flyway migration image alongside their application image from the same Git SHA. Shared task provisioning and deployment utilities live under `scripts/db/` and `scripts/deploy/`; deployment infrastructure remains under `terraform/`.

Dev Apply creates databases and roles in a private one-off ECS task. ECS injects the Aurora administrator credentials; GitHub does not connect to the database or retrieve those credentials. Only enabled services receive Flyway tasks; each runs validate and migrate using its own migration login. Dev Apply then invokes User Management's existing non-web `bootstrap-root` command in a one-off task, with all dispatchers disabled for that command. API tasks subsequently deliver identity, notification and audit outboxes through the existing implementations. After successful migrations, applications start using restricted application logins with startup Flyway disabled. Applications cannot access the Flyway history table. Ordinary deployment does not rotate database passwords or encryption keys. Explicit dev Apply stops existing workloads before reprovisioning and can recover incomplete setup.

Flyway Community uses forward corrective migrations. It does not provide automatic rollback of application data. Never edit an applied versioned migration; add another version. Keep changes compatible with the currently running service during rolling deployment, and remove old columns only after callers have stopped using them. Optional disposable demo data is deferred; production migrations must not insert demo records.

## Initial operator setup

1. Review the plans for the persistent foundation extension and security root. The first dev cloud plan needs the foundation repositories and secret metadata to exist, so this initial extension must be reviewed and applied by an operator before the first PR can pass its cloud plan. Use a local foundation plan and explicitly approved apply from this branch for that one-time setup; after merge, Dev Environment with target foundation/security manages subsequent changes. CI intentionally fails rather than skipping a missing prerequisite. Bootstrap remains untouched.
2. Configure repository variable `AWS_TERRAFORM_ROLE`. Its OIDC trust must cover this repository’s main branch, test/terraform-test branch, and pull-request subject. Give it the actions required by the declared Terraform resources, ECR/S3 artifact publishing, ECS task execution and service updates, and SSM status/configuration updates. Include Application Auto Scaling access, including permission to create its service-linked role when absent. This change does not alter bootstrap or the pre-existing deployment role.
3. Populate `scrooge-crm/operator/root-email` and `scrooge-crm/operator/sender-address` in Secrets Manager with raw email strings. Values are entered outside Terraform. Verify the sender identity in Singapore SES. User Management notification dispatch is enabled for onboarding and recovery; SES sending must be enabled. In the SES sandbox, verify the root onboarding recipient and every additional test recipient. Email configuration and SES verification are application/operator responsibilities. CI/CD does not accept email inputs or check SES sending/recipient readiness; application tasks use their existing Secrets Manager configuration. Email configuration or delivery failures are diagnosed through application logs and SES.
4. CD publishes a complete revision after checks pass. Use the manual Dev Environment Apply operation on main or test/terraform-test to create the shared environment from that revision. No local AWS apply has been performed.

Terraform-managed Cognito machine-client secrets are present in encrypted remote state. Secret values must never be committed or uploaded as plan artifacts; runtime secrets otherwise use metadata in Terraform and values supplied by operators or private setup tasks.

## Workflows

There are exactly three workflow files:

| Workflow | Trigger and purpose |
| --- | --- |
| **CI** (`ci.yml`) | Pull requests, manual runs and reusable calls. Tests, scans, migration integration checks, formatting, validation, mocked Terraform tests, and live foundation/security/dev plans. Required check remains `ci-gate`. |
| **CD** (`cd.yml`) | Every push to main or test/terraform-test publishes Git-SHA application/migration/provisioning images to ECR and frontend builds to S3. It deploys only when dev is already running. |
| **Dev Environment** (`dev-environment.yml`) | Manual plans and lifecycle operations for dev, foundation or security. Shares the mutation concurrency group with CD. |

CI has no standalone main-push trigger, and CD does not invoke CI again. Protect main with the required `ci-gate` check, require branches to be up to date before merging, and restrict bypass/direct pushes. Missing AWS role/OIDC access or foundation prerequisites fail the live-plan jobs; fork PRs without authorized AWS access also fail rather than silently omitting plans. Never use `pull_request_target` to give untrusted PR code credentials. OIDC trust changes require separate administration because bootstrap is unchanged. A local successful plan does not prove GitHub OIDC access; run CI after the repository role variable/trust are configured.

For the dev iteration loop, push test/terraform-test and wait for CD to build and publish that commit. CD deploys automatically only when the shared dev status is running. When absent, artifacts are published without startup; when status is provisioning or deploying after a failure, the deploy job fails and manual recovery is required. After all artifact jobs succeed, select test/terraform-test in Dev Environment, review dev + plan, then run dev + apply with the intended optional inputs. Destruction accepts the same branch and still requires destroy-dev confirmation after reviewing destroy-plan. Both branches operate on the same shared state and release; the existing shared concurrency group serializes their workflows. No separate test environment is created. AWS_TERRAFORM_ROLE must allow the selected branch under the repository OIDC subject configuration; trust administration remains separate from this code change.

Dev Environment defaults to **dev + plan**:

| Target | Operations |
| --- | --- |
| dev | plan, apply, destroy-plan, destroy |
| foundation, security | plan, apply, destroy-plan, destroy |

Invalid combinations are rejected before AWS credentials are requested. Dev Apply and Destroy accept exactly main or test/terraform-test and use the selected branch commit. Foundation and security Apply and Destroy still require main. No commit SHA input or preceding plan-run artifact is required. Plan remains available to preview changes before Apply. Apply generates a fresh saved plan; normal persistent Apply rejects every deletion/replacement. Dev Apply runs the full infrastructure, provisioning, migration and application startup sequence (internally named `start` in the deployment runner). Review a fresh Plan when infrastructure or inputs change; Apply does not pause for another approval after generating its saved plan.

For Destroy, run Destroy Plan first, review all affected resources/data and launch Destroy with target-specific confirmation (`destroy-dev`, `destroy-foundation` or `destroy-security`). A normal persistent destroy plan may fail because `prevent_destroy` is intentionally retained. At end of project, submit a separately reviewed final unlock change, then generate a successful Destroy Plan from that commit. The runner does not remove protections, empty buckets, delete images or purge retained data. Nonempty ECR/S3 resources can still block teardown. Foundation and security stay running during normal development; dev destruction never invokes their roots.

Pull requests run service tests, deployment safety tests, fresh/repeated PostgreSQL migrations, and Terraform plans. Main CD relies on required PR CI and up-to-date branch protection before merging. Test branch operators must run CI successfully on the intended revision before deploying; CD does not invoke CI. CD publishes immutable application/migration/provisioning images and frontend artifacts, then reads `/scrooge-crm-dev/status`. If absent, it leaves dev destroyed. If provisioning or a prior deployment is incomplete, it fails and requires manual dev Apply recovery. A deployment marks the status `deploying` before its infrastructure/migration stage so a failure cannot silently turn its intended release into the next known-good baseline. If running, it applies infrastructure, runs migrations, updates ECS revisions, checks successful rollout, and publishes the frontend. Failed migrations stop deployment before application revisions switch.

Manual dev Apply validates enabled application/migration images, provisioning image and frontend artifacts first. It creates infrastructure with autoscaling suspended, explicitly scales API tasks to zero and waits for them to stop, provisions roles, runs enabled migrations, bootstraps the root identity, resumes scaling, starts selected workloads, checks rollout and publishes the frontend. Existing unsupported integrations remain unavailable rather than being replaced by demo services. Manual Destroy requires `destroy-dev` confirmation and generates a fresh destruction plan before applying it; review Destroy Plan separately beforehand. It destroys only the disposable root. S3 data, database data, runtime secrets, Cognito, and the disposable status/release parameters are removed. Persistent artifacts/operator configuration, CloudTrail/GuardDuty, bootstrap, and document tester survive. Recreating Aurora means Flyway runs all migrations against empty databases.

The release manifest retains optional feature choices for subsequent main deployments. ECS task revisions are explicitly switched by the deployment runner after migration; Terraform ignores service task-definition drift for that purpose and leaves live desired counts to Application Auto Scaling. Ordinary deploys preserve desired counts; explicit dev Apply restores the two-task minimum. The previous manifest is saved in `/scrooge-crm-dev/previous-release` after the infrastructure stage and before migrations. If that stage itself fails, use SSM release parameter version history as the recovery source. The status parameter is an operational readiness marker; Terraform remote state remains the authority for infrastructure planning and destruction.

## Integration limits

Supporting resources do not imply application consumers are implemented. Valkey, queued notifications, engagement events, and future workers need subsequent service integration. No placeholder Lambda code or Bedrock adapter is generated. User Management currently writes audit records directly to DynamoDB. Existing service API routes are preserved.

Review the complete live plan before applying over a legacy deployment. Module extraction must not add, delete or replace resources; earlier architecture changes may still have outstanding additions or replacements, which must be reviewed separately. No live resource migration or state import has been performed.

## Validation and rollout evidence

CI validates bootstrap, foundation, security, shared dev and the independent document tester without remote state access, checks Terraform formatting recursively, and runs AWS-mocked architecture/network tests. Cloud plans remain a separate authenticated stage. Provider lockfiles are retained; CI pins Terraform 1.14.0 with AWS provider 6.x. Local checks use Terraform 1.16.4; no provider upgrade is included.

Before apply, review a saved plan for the dev root using the intended release inputs. The network has moved blocks preserving the original first-AZ NAT/EIP/route-table/route addresses and fixed AZ-to-CIDR offsets. The second-AZ route table and NAT are new. Pinning the original writer to AZ a can replace it if an existing writer is elsewhere: inspect the plan and take a reviewed snapshot/restore path before accepting replacement. Reader, replica and second-NAT additions increase running costs.

The first deployment uses the CloudFront HTTPS hostname. Custom-domain DNS/certificates, internal service TLS, mandatory-MFA policy changes, Bedrock migration, scheduled worker code, shared cache integration and new event consumers are follow-ups. The frontend must be built with `VITE_API_MODE=gateway`; public runtime configuration is published before cache invalidation. The public Cognito client permits the frontend's password flow, SRP and refresh authentication without a client secret.

After an explicitly approved apply, verify root onboarding/sign-in, client create/read/update, audit delivery, both-AZ task placement, desired capacity and zero unhealthy ALB targets. Health checks alone do not establish SES delivery or complete business functionality. No AWS apply/destroy or live smoke test is performed by local validation.

To recover a failed application release, use the retained previous manifest and matching immutable application/migration/frontend artifacts, review the resulting plan, and roll forward with compatible database migrations. Container rollback never reverses schema/data changes. Persistent artifacts are subject to retention; check that rollback artifacts still exist. Rebase recovery is available on local branch `codex/backup-infra-before-dev-refactor`.

## Bootstrap administration and final teardown

There is no bootstrap workflow. For a rare state-foundation change, an administrator reviews `terraform/bootstrap`, authenticates locally, runs `terraform -chdir=terraform/bootstrap init`, validates, and creates a local saved plan with `terraform -chdir=terraform/bootstrap plan -out=bootstrap.tfplan`. Apply that exact saved plan only after separate explicit approval. Never upload state or binary plans. Existing bootstrap resources and configuration are unchanged by this refactor.

At project end, first destroy disposable dev using the reviewed procedure. Review remaining resources and retention obligations, including CloudTrail logs, artifact/object versions, ECR images, operator configuration and the separately operated document tester. Submit the final persistent unlock change where needed; explicitly handle retained data under a reviewed procedure, then use target-specific Destroy Plan/Destroy. Keep CloudTrail protections until that explicit final teardown decision. Bootstrap is last, handled locally and separately; preserve recovery copies before touching state storage.

## Refactor rollout and recovery

The module moves are recorded in `terraform/environments/dev/moved.tf`; existing network migrations remain in the network module. Keep these blocks for older state snapshots. Before applying, record the current Git commit and encrypted backend state version/recovery reference securely, then inspect a live plan with the intended release settings. Require no creation, deletion or replacement attributable to extraction. Do not publish state, plan JSON or saved plans, which can contain Cognito secrets.

Before module moves have been applied, revert un-applied refactor commits normally. After they have been applied, reverting code alone restores obsolete addresses and can cause recreation. Prepare reviewed reverse `moved` blocks from the module addresses to the original addresses and inspect the live reverse-migration plan. Do not use an unreviewed state restore to undo a release.

Local verification for this refactor: all eight mocked architecture/network tests, 27 deployment safety tests, Terraform formatting/validation and actionlint pass. A temporary baseline comparison against commit `00bce67`, using identical deterministic AWS mock inputs, verified matching moved addresses, known resource attributes and root outputs for 942 resource instances across the eight scenarios. Mocked comparisons do not establish the absence of live drift or replacement; the complete dev live plan remains required before apply. Live foundation and security plans each report seven additions, zero changes and zero deletions; these are outstanding setup resources from the earlier architecture work, not module extraction. The live dev plan fails on the missing database-tools repository and root-email/sender-address metadata; it cannot complete until that foundation setup is separately reviewed and applied. No apply/destroy or Git push is part of implementation. Local Terraform is 1.16.4; CI remains pinned to 1.14.0. The gateway frontend build and four frontend tests pass. Docker-based migration integration tests could not run because the Docker daemon is stopped.

The independent tester was validated from an unchanged temporary copy using the same locked AWS 6.68.0 provider and its verified Windows checksum. Its committed lockfile contains a different platform checksum and was left unchanged. CI initializes in a disposable Linux checkout.

Dev Environment optional workload inputs are labelled `OPTIONAL`: Gmail access for the case service and the data lake. They apply only to dev Apply.
