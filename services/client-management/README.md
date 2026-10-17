# Client Management service

## Shared dev dependency transport

The `aws` profile explicitly permits only `http://user-management.crm.local:8080`
as the User Management private HTTP base URL through
`crm.user-management.allowed-private-http-base-url`. This is a temporary shared
dev exception: traffic on that connection is not encrypted. Other profiles keep
HTTPS or loopback HTTP validation by default; local developers can continue to
use `http://127.0.0.1:8081` for User Management. URL credentials, query strings,
fragments and non-root paths remain invalid even with an explicit allowance.

Account Management is not deployed in shared dev. Its AWS profile uses the
unavailable loopback endpoint `http://127.0.0.1:8082` so startup succeeds while
Account-dependent operations fail closed. This does not enable that service.

## CI quality gates

The opt-in backend workload, local baseline, and recovery probes are documented in [`load/README.md`](load/README.md).

The repository workflow at `.github/workflows/client-management-ci.yml` runs on every push and pull request. It uses a clean Ubuntu runner, Java 25, and the runner's Docker daemon. `mvn clean verify` runs unit, MVC, architecture, consumer-contract, OpenAPI, and PostgreSQL Testcontainers tests. The PostgreSQL integration tests apply all Flyway migrations; CI fails if none actually execute. Surefire and Failsafe XML reports are uploaded even when tests fail, and the verified jar is passed to the image job. Only Maven dependencies and the scanner's public vulnerability database are cached; no credentials, test reports, or built images are cached.

Independent jobs validate the versioned OpenAPI 3.1 artifact, reject breaking contract changes against the pull request base or previous push, lint all CloudFormation templates, scan the checked-out source for secrets, build the production image, and reject high or critical image vulnerabilities. Deployment is separate from this workflow. The workflow grants only read access to repository contents and supplies no cloud credentials. A new branch's first push has no previous revision to compare; its pull request runs the compatibility check against its base branch.

To reproduce the principal gates locally from this service directory:

```powershell
docker info # Docker must be running; otherwise Testcontainers tests can be skipped locally.
mvn clean verify
docker build -t client-management:ci .
```

From the repository root, run `cfn-lint -t infra/*.yaml` in a shell that expands the glob. Review `target/surefire-reports/` and `target/failsafe-reports/` for test evidence. The [oasdiff validation and breaking-change actions](https://github.com/oasdiff/oasdiff-action), [cfn-lint](https://github.com/aws-cloudformation/cfn-lint), and [Trivy](https://github.com/aquasecurity/trivy-action) document the corresponding CI tools. A failed architecture dependency rule or removed OpenAPI operation fails the verification or compatibility job; high-severity image findings and detected secrets fail their scanning jobs.

T29 local gate evidence (2026-09-19): `mvn clean verify` passed 247 unit/slice/architecture tests; all 100 Docker-backed integration tests were skipped because Docker Desktop's daemon was unavailable. `cfn-lint 1.56.3` passed all three CloudFormation templates. To prove a representative failure, a temporary `api.ClientController` field typed as an `infrastructure.config` class made `ArchitectureRulesTest.apiDoesNotDependOnInfrastructure` fail with one violation; the field was removed afterward. The GitHub-hosted workflow, image scan, secret scan, and PostgreSQL integration run have not been executed locally.

Requires Java 25, Maven 3.9+, and PostgreSQL 18 (18.6). The ECS task definition injects production secrets from Secrets Manager at task launch; the local profile contains synthetic local-only credentials.

The local profile imports the ignored `.env` file. Copy `.env.example` to `.env`, then configure the PostgreSQL connection, host port, application port, timeouts, deployment region, Cognito issuer, JWKS URI, allowed frontend app-client ID, User and Account Management base/token URLs and machine client credentials, payload-encryption key ID and key, and trusted legal-entity ID there. Compose reads the same `.env` automatically, so the database container and application share credentials without tracked secrets. `DB_URL` must use the same host port as `DB_HOST_PORT`. The committed example contains synthetic values only; production secrets must come from the deployment secret mechanism rather than an `.env` file. The default custom scopes are:

- `client-management/clients.read`
- `client-management/clients.write`
- `client-management/internal.access`

Create these scopes on a Cognito resource server and allow the appropriate scopes on each app client. Access tokens must have `token_use=access`; ID tokens are rejected.

Validation follows the official [Amazon Cognito JWT verification guidance](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-tokens-verifying-a-jwt.html), [Cognito access-token claim reference](https://docs.aws.amazon.com/cognito/latest/developerguide/amazon-cognito-user-pools-using-the-access-token.html), and [Spring Security resource-server JWT guidance](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html). Cognito identifies the issuing app client in an access token with `client_id`; an optional `aud` is a separate resource-binding claim and is not substituted for that check.

Every `/api/**` request also calls User Management `POST /internal/v1/authorization-checks` with token-derived `sub`, `origin_jti`, and `auth_time`. Client Management obtains and caches only its own client-credentials access token, never forwards the human bearer token, never caches authorization decisions, never retries a check, and applies a maximum 250 ms connection/read timeout. Only an authoritative `ACTIVE` `AGENT` decision is accepted. Session denials map to `401`, account/role/entity denials to `403`, and timeout, outage, malformed response, or machine-authentication failure to `503`. The actor's legal entity always comes from trusted deployment configuration. Mutating use cases must call `ClientOperationAuthorizationService.reauthorizeMutation` inside their transaction immediately before changing locked state.

```powershell
docker compose up -d postgres
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
mvn verify
```

The API base path is `/api/v1`; business endpoints begin in Phase 2.

With the local profile running, interactive documentation is available at `http://localhost:<SERVER_PORT>/swagger-ui.html`. The complete JSON and YAML contracts are at `/v3/api-docs` and `/v3/api-docs.yaml`; grouped contracts are at `/v3/api-docs/public` and `/v3/api-docs/internal`. Documentation endpoints are disabled in the default and production profiles.

The consumer integration guide for the shared CRM frontend and Account Management service is published in [`INTEGRATION.md`](INTEGRATION.md).

The authoritative architectural compliance record covering NFRs 1–13 and the ten Appendix 1 Digital Principles is documented in [`COMPLIANCE.md`](COMPLIANCE.md).

## Deployment prerequisites

Complete this checklist before deploying the service. Do not put passwords, client secrets, private keys, or other secret values in source control or chat; create and reference them through AWS Secrets Manager.

- AWS account access through an IAM role or IAM Identity Center, in `us-east-1`.
- The target VPC ID, private subnet IDs spanning at least two Availability Zones, and security group IDs for the frontend gateway and backend services that are allowed to call Client Management.
- Immutable ECR image URIs for the application image and database-bootstrap image (`infra/db-bootstrap`).
- An ACM certificate ARN and an internal DNS name for the private HTTPS Application Load Balancer.
- Cognito issuer URI, JWKS URI, token endpoint, client IDs, and final OAuth scopes after the User Management and Account Management contracts are agreed.
- Verified SES identity and the production sender address used by the notification task role.

The frontend server or gateway and backend services must call Client Management from the same VPC. User browsers must not call this service directly. The application stack intentionally requires the network, certificate, OAuth, and secret references as deployment parameters so an incomplete environment cannot be mistaken for a production-ready deployment. Use the data stack first, then the application stack. Client Management applies its Flyway migrations when the application starts, consistently with the other database-owning services.

The generated consumer artifact is `openapi/client-management-v1.json`. Regenerate it from a running local profile after every application endpoint change:

```powershell
$serverPort = 8080 # Use the SERVER_PORT value configured in .env.
$contract = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:$serverPort/v3/api-docs"
$contract.Content | ConvertFrom-Json | ConvertTo-Json -Depth 100 | Set-Content -LiteralPath 'openapi/client-management-v1.json' -Encoding utf8
```

## Local event outboxes

Business transactions append encrypted/minimized audit intent and encrypted notification recipients to PostgreSQL through provider-neutral domain ports. Denied and dependency-failed current-state authorization checks append a separate minimal event containing no bearer token, refresh-family identifier, authentication time, role, or account-status snapshot. Immutable event history is separated from mutable delivery state. The audit dispatcher delivers to User Management's shared audit API (see `INTEGRATION.md` §6), and the SES dispatcher delivers email. Both provide retries and redrive; the local outboxes guarantee durable local capture.

## Container build and runtime operations

The service provides a reproducible, non-root multi-stage Dockerfile optimized for AWS ECS Fargate and local containerized deployment:

- **Build Image**:
  ```powershell
  mvn package -DskipTests
  docker build -t scrooge/client-management:latest .
  ```
- **Local Compose Execution**:
  ```powershell
  docker compose up -d
  ```
- **Runtime Health Probes**:
  - **Liveness** (`GET /actuator/health/liveness`): Monitors process health without dependency cascading. Returns `200 OK` (`{"status":"UP"}`) when the process is alive.
  - **Readiness** (`GET /actuator/health/readiness`): Monitors service and database readiness. Returns `200 OK` (`{"status":"UP"}`) when PostgreSQL connectivity is verified; returns `503 Service Unavailable` (`{"status":"DOWN"}`) if the database is unreachable.
  - Public probe endpoints enforce `show-details: never` to prevent sensitive internal connection or stack trace leakage.
- **Graceful Shutdown**:
  Containers handle `SIGTERM` with graceful connection draining up to `SERVER_SHUTDOWN_TIMEOUT` (default `20s`).

## Legal-Entity Data Infrastructure

The service durable storage is provisioned via the AWS CloudFormation template [`infra/legal-entity-data-stack.yaml`](../../infra/legal-entity-data-stack.yaml):

- **Aurora Serverless v2 PostgreSQL**: Auto-scales dynamically between 0.5 and 16.0 ACUs in place without disruption.
- **Multi-AZ Failover**: 2 `db.serverless` instances (`AuroraPrimaryInstance` writer and `AuroraStandbyInstance` reader with `PromotionTier: 1`) across distinct AZs for automated sub-30-second failover.
- **Security & Private Networking**: Zero public access (`PubliclyAccessible: false`), isolated DB subnets across 2+ AZs, and TLS in transit enforced by parameter group (`rds.force_ssl = 1`). The application stack adds the port-5432 ingress rule scoped to its ECS security group after the data stack exists.
- **Encryption & Backups**: Customer-managed KMS key with annual rotation (`EnableKeyRotation: true`), 30-day continuous PITR automated backups, and deletion protection enabled.
- **Secrets Management & Connection Pool Refresh**: The master credential is managed by RDS and the application credential is stored in Secrets Manager. HikariCP retires database connections after at most 15 minutes, but injected ECS secret values are fixed for the life of each task and credential rotation requires task replacement. The database application role must be provisioned and granted before the application can connect.

## Legal-Entity Application Infrastructure

The service compute and networking tier is provisioned via the AWS CloudFormation template [`infra/legal-entity-app-stack.yaml`](../../infra/legal-entity-app-stack.yaml):

- **Application Load Balancer (ALB)**: Internal load balancer deployed across private subnets. Only security groups supplied as approved frontend-gateway or backend callers can connect on port 443. The load balancer has no HTTP listener and requires an ACM certificate for its TLS 1.3/1.2 HTTPS listener (`ELBSecurityPolicy-TLS13-1-2-2021-06`).
- **Required deployment inputs**: The app stack requires an ACM certificate ARN and the Cognito token endpoint, machine client IDs, machine client secret ARNs, and their KMS key ARNs. The execution role reads `clientSecret` from each machine-client JSON secret and `keyId`/`secretKey` from the payload-encryption JSON secret. The encryption key must be a base64-encoded 256-bit key. ECS resolves these secret values at task launch, so changed secret versions require a new task deployment. Keep prior payload-encryption keys available until all encrypted outbox records using them have been delivered or migrated; the current adapter decrypts only its configured key ID.
- **Target Group & Readiness Routing**: Routes traffic to ECS Fargate IP targets on port 8080 with health checks targeted at `/actuator/health/readiness` (15s interval, 5s timeout, 2 healthy / 3 unhealthy thresholds). Tasks receive traffic only when both the application and database connectivity are healthy. Deregistration delay is set to 20 seconds to match the container's graceful shutdown window.
- **Private Multi-AZ ECS Fargate Deployment**: Tasks run in private isolated subnets across 2+ AZs with `AssignPublicIp: DISABLED`. The application security group allows inbound traffic strictly and exclusively from the ALB security group on port 8080.
- **Deployment Circuit Breaker & Automatic Rollback**: ECS service configured with `MinimumHealthyPercent: 100`, `MaximumPercent: 200`, and `DeploymentCircuitBreaker` with `Enable: true` and `Rollback: true`, guaranteeing zero-downtime rolling updates and automatic rollback on container startup or health check failures.
- **Application Autoscaling**: Managed via Application Auto Scaling with a baseline of 2 tasks (multi-AZ) up to 10 tasks, driven by target tracking scaling policies on average CPU utilization (70%) and average memory utilization (70%). Application autoscaling is explicitly decoupled from Aurora Serverless v2 database capacity scaling.
- **Least-Privilege IAM Roles**:
  - `TaskExecutionRole`: Grants permissions for ECR image pull, CloudWatch logging (`awslogs`), and Secrets Manager secret resolution at container launch.
  - `TaskRole`: Attaches the data stack access policy (`ClientManagementDataStackAccessPolicy`) for database secret access, plus scoped SES send permissions. Client Management has no DynamoDB permission; shared audit goes through User Management for the legal-entity sender address.
- **Operational Logging**: CloudWatch Log Group `/ecs/crm-${LegalEntityId}-${Environment}-client-management` with 30-day retention matching the project operational log lifecycle (LCC08).
