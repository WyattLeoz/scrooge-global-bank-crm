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
