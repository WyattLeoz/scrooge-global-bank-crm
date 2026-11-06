# User Management setup

Use Java 25, Maven 3.9+, Docker, Bash and the intended authenticated AWS profile. Copy the service's `.env.example` to `.env` and configure it before startup.

If also running the case service, avoid its PostgreSQL port 5433: choose another `DB_HOST_PORT` in User Management's `.env` (for example 55431) and use that same port in `DB_URL`, retaining the configured database name.

For a fresh local database, bootstrap the Root once from the repository root:

```bash
bash services/user-management/start-local.sh --bootstrap-root
```

This requires `ROOT_BOOTSTRAP_EMAIL_SECRET_ID` in `.env`. Bootstrap exits after recording the initial Root; then run the normal launcher to start the API and identity delivery:

```bash
bash services/user-management/start-local.sh
```

The launcher starts PostgreSQL and keeps the service in the foreground. Use the invitation sent to the configured Root email to complete account setup.

## Shared-dev connection-pool experiment

The dev Terraform configuration sets User Management's minimum and maximum Hikari pool size to 20 per task to test authorization behaviour during sudden load. Both `DB_POOL_MAX`/`DB_POOL_MIN` and the higher-precedence `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`/`SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE` are overridden. Other core services retain their five-connection maximum. The pool-acquisition timeout remains three seconds and Client Management's authorization timeout remains 250 ms.

Keeping the pool fully warm preserves the existing startup policy and avoids opening the extra connections during the measured burst. Two tasks can hold 40 User Management connections; at the configured ten-task scaling maximum, the budget is 200, in addition to other services and workers. Review Aurora's total connection budget before deployment. This is an experiment, not a confirmed fix: after an approved deployment, compare the same burst workload, authorization failures and database load. Roll back this experiment to restore the five-connection warm pool if it does not help. Local Terraform checks do not establish deployed performance.
