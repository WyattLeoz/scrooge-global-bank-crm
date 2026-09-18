# Client Management runbook

## Application and management endpoints

Business APIs use `/api/v1/**`; service-to-service APIs use `/internal/v1/**`. Both require real Cognito bearer access tokens and never accept the test security helpers used by MVC tests.

Actuator is outside the business OpenAPI contract. The service exposes only:

- `/actuator/health`, including Kubernetes-style liveness and readiness probe groups;
- `/actuator/info` for non-sensitive build/application metadata.

Do not expose other Actuator endpoints without a separate security and operational review.

## Local API documentation

Start PostgreSQL and the local profile:

```powershell
docker compose up -d postgres
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
```

The local profile imports ignored `.env` configuration. Docker Compose reads the same file for `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`, and `DB_HOST_PORT`; Spring reads the datasource, pool, server, shutdown, region, Cognito, User Management, and legal-entity variables documented in `.env.example`. Keep `.env` local and untracked, keep `DB_URL` aligned with `DB_HOST_PORT`, and never use `.env` for production secrets. Production must supply the `spring.security.oauth2.client.registration.user-management.client-secret` property from the Secrets Manager-backed deployment configuration, not a task environment variable. The profile exposes:

- `/swagger-ui.html` for interactive Swagger UI;
- `/v3/api-docs` and `/v3/api-docs.yaml` for the complete contract;
- `/v3/api-docs/public` for agent-facing operations;
- `/v3/api-docs/internal` for service-to-service operations.

Swagger authorization accepts a real Cognito access token. It does not bypass issuer, signature, expiry, app-client, token-type, scope, or later live User Management authorization checks.

User Management authorization checks are fail-closed, have no decision cache or automatic retry, and use the configured timeout capped at 250 ms. A timeout, transport error, malformed response, or machine-token error returns `503`; an authoritative session denial returns `401`; account, role, and local entity denials return `403`. Only the machine access token is cached until renewal. Check `authorization_audit_event` and `authorization_audit_outbox` when investigating a denied or failed decision; they deliberately exclude bearer tokens and session identifiers.

The default and `prod` profiles disable both Swagger UI and API-doc endpoints. Production must keep these settings unless authenticated internal deployment controls are designed, reviewed, and tested.

## Outbox ownership

`audit_event`, `email_event`, `email_recipient`, and `authorization_audit_event` are append-only local intent tables. `audit_outbox`, `email_outbox`, and `authorization_audit_outbox` hold mutable delivery state and attempt counts. A business transaction must persist its local event intent in the same PostgreSQL transaction; local intent failure rolls back the business change. Failure in the later external DynamoDB or SES delivery must not roll back committed business data.

Do not operationally log change ciphertext, recipient ciphertext, access tokens, or raw client contact data. Failed records remain available for the T21/T22 redrive workflow.

The design relies on PostgreSQL's documented [transaction atomicity](https://www.postgresql.org/docs/current/tutorial-transactions.html) and row-level [`BEFORE UPDATE OR DELETE` triggers](https://www.postgresql.org/docs/current/sql-createtrigger.html).
