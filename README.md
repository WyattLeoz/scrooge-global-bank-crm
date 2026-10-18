# Scrooge CRM

## Dev environment

Start, sign in to, test on and stop the shared AWS dev environment: **[docs/DEV-ENVIRONMENT.md](docs/DEV-ENVIRONMENT.md)**.

## Services

- [User Management](services/user-management) — CRM users, sessions, authorization checks and the shared audit store.
- [Client Management](services/client-management/README.md) — client profiles, verification and lifecycle.
- [Account Management](services/account-mgmt/README.md) — bank-account records and lifecycle.

Build and test everything from the repository root (Java 25 and Docker required):

```sh
mvn verify
```

Each service builds, tests, versions and deploys independently from its own directory; Account uses `./mvnw`. The root Maven POM is an optional repository-wide build orchestrator and does not produce a combined application. See [CONTRIBUTING.md](CONTRIBUTING.md) for the trunk-based workflow and CI.
