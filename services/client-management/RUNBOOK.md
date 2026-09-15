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
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

The local profile imports ignored `.env` configuration and exposes:

- `/swagger-ui.html` for interactive Swagger UI;
- `/v3/api-docs` and `/v3/api-docs.yaml` for the complete contract;
- `/v3/api-docs/public` for agent-facing operations;
- `/v3/api-docs/internal` for service-to-service operations.

Swagger authorization accepts a real Cognito access token. It does not bypass issuer, signature, expiry, app-client, token-type, scope, or later live User Management authorization checks.

The default and `prod` profiles disable both Swagger UI and API-doc endpoints. Production must keep these settings unless authenticated internal deployment controls are designed, reviewed, and tested.
