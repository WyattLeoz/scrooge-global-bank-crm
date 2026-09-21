# Operations

Run all commands in this guide from `services/account-mgmt` (from the repository root: `cd services/account-mgmt`).

Local without AWS: `docker compose up -d postgres`, then `SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run`. The `local` profile accepts only the synthetic client `11111111-1111-4111-8111-111111111111`, supplies local Client/Transaction/Audit adapters, and accepts a non-empty development bearer token. It is never active by default. The UI is at `http://localhost:8080/accounts.html`; set `sessionStorage.accessToken` to `local-demo` in browser Developer Tools before using it.

If the shell exports a `DEBUG` environment variable for another tool, run with `DEBUG=false`. Spring Boot treats any such variable as its application debug switch, which enables verbose framework and Hibernate SQL output on every audit-outbox poll.

Production-like local execution omits the `local` profile and requires real `COGNITO_ISSUER`, `COGNITO_CLIENT_ID`, `COGNITO_TOKEN_URI`, `USER_MANAGEMENT_CLIENT_ID`, `USER_MANAGEMENT_CLIENT_SECRET`, `CLIENT_MANAGEMENT_CLIENT_ID`, `CLIENT_MANAGEMENT_CLIENT_SECRET`, `CLIENT_MANAGEMENT_CALLER_CLIENT_ID`, `CRM_LEGAL_ENTITY_ID`, `USER_SERVICE_URL`, `CLIENT_SERVICE_URL`, and Transaction Service configuration. Audit events are delivered to User Management at `USER_SERVICE_URL`; there is no separate audit service URL. Outbound machine registrations require `user-management/authorization.check`, `user-management/audit-events.write` (the same User Management machine client, via the `user-management-audit` registration), and `client-management/internal.access`; the configured Client Management caller requires `account-management/internal.access`. Never commit real tokens or credentials.

Audit delivery is tuned with `crm.account.audit.delivery-delay` (poll interval, default `PT5S`), `crm.account.audit.retry-backoff` (`5s`), and `crm.account.audit.max-backoff` (`1m`). `crm.account.audit.max-attempts` must stay `3`; startup fails on any other value. Prometheus exposes these metrics, none of which carry event, actor, client, or account identifiers:

- `crm.audit.delivery.attempts{outcome}`
- `crm.audit.delivery.terminal{category}`, where `category` is `INTEGRITY_CONFLICT`, `PERMANENT_REJECTION`, or `RETRY_EXHAUSTED`
- `crm.audit.delivery.backlog{status=PENDING|FAILED}`

Alert on any terminal increment, on `FAILED` backlog above zero, and on a steadily growing `PENDING` backlog. Error logs carry only the event ID and action. After fixing the cause, redrive failed events with the `redrive-audit-event` maintenance command. It runs as a one-off, non-web ECS task using the service's task definition and exits when done, so it adds no HTTP surface. Repeat `--event-id` to redrive several events. Every ID is validated before any event changes, and each event is redriven in its own transaction. Only `FAILED` events can be redriven. Never redrive an `INTEGRITY_CONFLICT` before establishing why User Management holds different content for that event ID.

```bash
aws ecs run-task --cluster <cluster> --task-definition <entity>-account-management \
  --launch-type FARGATE --network-configuration '<same private subnets/security group as the service>' \
  --overrides '{"containerOverrides":[{"name":"account","command":[
    "--spring.main.web-application-type=none",
    "--crm.maintenance.command=redrive-audit-event",
    "--event-id=<failed-event-uuid>"]}]}'
```

`CLIENT_MANAGEMENT_CALLER_CLIENT_ID` must equal the OAuth client ID configured as Client Management's `CRM_ACCOUNT_MANAGEMENT_CLIENT_ID`. They name the same Client Management machine identity from the resource-server and OAuth-client perspectives.

Build/test with Java 25: `JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home ./mvnw clean verify`; container: `./mvnw package && docker build -t account-management:local .`. Deploy each legal entity from a distinct Terraform backend/state and distinct variables/secrets: `terraform -chdir=infra init`, `terraform -chdir=infra plan -var-file=<entity>.tfvars`, `terraform -chdir=infra apply <saved-plan>`. The service runs through the shared module `infra/terraform/modules/crm-ecs-service` and creates its own internal HTTPS load balancer. Supply `alb_subnet_ids`, `certificate_arn` (covering `service_dns_name`), `private_zone_id`, `service_dns_name` and `allowed_caller_security_group_ids` (Client Management and the public edge). The `service_url` output is Client's `CRM_ACCOUNT_MANAGEMENT_BASE_URL`.

Rollback the ECS task definition to the prior image digest. Do not reverse V1; migrations must remain backward-compatible. Backup uses automated Aurora retention plus final snapshots. Restore drill: restore the chosen snapshot/PITR to a new cluster, run Flyway validation and read-only record/count checks, switch a staging service secret/endpoint, exercise health and CRUD, then record measured RTO/RPO. Never overwrite the source cluster. This procedure is executable only with AWS credentials and was not run here.

Synthetic demo values: client `11111111-1111-4111-8111-111111111111`, type `Savings`, status `Pending`, opening date `2026-09-12`, deposit `1250.5000`, currency `SGD`, branch `SG-CBD-01`. The client must also exist and be authorized in Client Management.
