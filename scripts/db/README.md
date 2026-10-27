# Database release tooling

Migration SQL belongs to its service under `src/main/resources/db/migration/`. `migration.Dockerfile` packages that SQL and the shared history-permission callback into an immutable Flyway image.

See [cloud migration tasks](../../docs/cloud/operations.md#database-tasks) or [local migration checks](../../docs/local-start.md#local-migration-checks).
