# Database release tooling

Migration SQL belongs to its service under `src/main/resources/db/migration/`. `migration.Dockerfile` packages that SQL and the shared history-permission callback into an immutable Flyway image.

`Dockerfile` packages the private ECS provisioning task. It creates service databases, isolated application/migrator logins and schema privileges, then stores generated credentials in Secrets Manager. Only explicit Start runs provisioning. Regular updates run each service’s migration task before switching its application revision.

`seed_demo.py` ships in the same image and runs as the dev-only `seed-demo` task after staff seeding on Start, Resume and Deploy. It gives every Agent five fake clients with accounts and about three months of transactions (source `DEMO`), skips Agents that already have them, and only warns if it fails. `tests/` holds its unit tests; `check_migrations.py` also runs it against the real Client Management schema.

`check_migrations.py` is for disposable local/CI PostgreSQL only. It tests fresh migrations, repeat validation and restricted application privileges for all five implemented services. CI starts PostgreSQL 17 on localhost with the fixed CI-only password. Install `requirements.txt`, then run `python scripts/db/check_migrations.py`. See `terraform/architecture-dev.md` for operator setup and lifecycle details.

Client Management provisioning also creates the restricted `crm_client_importer` role before V12 grants its table privileges. With transaction import disabled, a new role has no login. When enabled, provisioning generates its database password into the importer secret once; repeat Start preserves it. Bank OAuth credentials are populated separately by the operator. No importer credentials are written into Terraform state.
