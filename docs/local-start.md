# Local start

Use Java 25 and Docker for Java service integration checks, Node.js 24 for the frontend, and Python for the lake exporter/document reader. Install Maven for services without a wrapper. Each component builds and runs independently; there is no root Maven build.

## Choose a path

For the browser demo, follow [frontend setup](frontend/setup.md#demo-mode). Client/account/transaction data is fictional and local; case-service calls still require their backend. Outreach screens are previews. Mock sign-in does not establish real Cognito authentication.

For service-backed development, prepare the ignored configuration files from each component's examples, then start dependencies in this order:

1. [User Management](services/user-management/setup.md): configure PostgreSQL ports, bootstrap Root for a fresh database, then start the staff/authorization service.
2. [Client Management](services/client-management/setup.md): clients, accounts and transaction import.
3. [Client Request & Case Management](services/client-request-case-management/setup.md), if using cases or Gmail.
4. [Frontend gateway mode](frontend/setup.md#cognito-and-real-service-mode), using the running service URLs and the intended Cognito callback configuration.

The [document reader](services/document-reader/setup.md) is an asynchronous integration, not another local HTTP server. For local lake/export work, follow [lake setup](services/lake-exporter/setup.md). To work on Outreach, follow its [local setup](services/engagement-outreach/setup.md) after starting User and Client Management for integrated mode.

## Local data and identities

Keep private values in ignored local configuration and outside documentation/chat. Never enable local identity shortcuts in deployed environments. Preserve existing database volumes when stopping/restarting work; a destructive reset is a separate intentional action.

For AWS deployment rather than local startup, use [cloud setup](cloud/setup.md).

## Local migration checks

Run these only against a disposable PostgreSQL 17 instance: the checker creates service databases and changes roles. It also needs Docker for the Flyway image. From the repository root, install the Python dependencies and select a service:

```bash
python -m pip install -r scripts/db/requirements.txt
python scripts/db/check_migrations.py --service client-management
```

The defaults match CI: PostgreSQL on `localhost:5432`, administrator `postgres` and the synthetic password `ci-only-password`. Override `DB_HOST`, `PGPORT`, `ADMIN_USERNAME` and `ADMIN_PASSWORD` for your disposable instance. The Flyway container uses host networking by default; on Docker Desktop use `FLYWAY_TEST_NETWORK=bridge` and `FLYWAY_TEST_HOST=host.docker.internal` so it can reach the host port. Omit `--service` to check all four Java services.

The checker exercises fresh migrations, repeated validation, restricted application roles and demo seeding. Previous-release schema compatibility still needs the affected service's upgrade checks.
