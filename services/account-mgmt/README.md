# Scrooge CRM — Account Management

Run all commands below from `services/account-mgmt` (from the repository root: `cd services/account-mgmt`).

Spring Boot 4.1.1 / Java 25 microservice owning bank-account records and lifecycle. It provides create, authorized read/list, and guarded soft deletion; it intentionally does not implement identity, client verification, transaction ingestion, payments, balances, or a ledger.

- [Requirement matrix](docs/requirements-matrix.md)
- [OpenAPI contract](openapi/account-management.yaml)
- [Integration contracts](docs/integrations.md)
- [Machine-token authority ADR](docs/adr/0001-machine-token-authority-boundaries.md)
- [NFR and principle review](docs/nfr-and-principles.md)
- [Run, deploy, rollback and restore](docs/operations.md)

Format Java sources with `./mvnw spotless:apply`. The formatter uses the Eclipse profile shipped by Red Hat's Java tooling, and `./mvnw clean verify` checks it automatically.

Verify with `JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home ./mvnw clean verify`. The Maven wrapper honors whatever Java 25 `JAVA_HOME` CI provides.

For an AWS-free UI demonstration, start PostgreSQL with `docker compose up -d postgres`, run `SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run`, open `http://localhost:8080/accounts.html`, and set `sessionStorage.accessToken = 'local-demo'`. Use demo client ID `11111111-1111-4111-8111-111111111111`.
