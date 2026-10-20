# Scrooge CRM

## Dev environment

Start, sign in to, test on and stop the shared AWS dev environment: **[docs/DEV-ENVIRONMENT.md](docs/DEV-ENVIRONMENT.md)**.

## Services

- [User Management](services/user-management) — CRM users, sessions, authorization checks and the shared audit store.
- [Client Management](services/client-management/docs/README.md) — the consolidated application that owns **client profiles, bank accounts, and imported transaction history** in one deployable service and one database. It provides client CRM and lifecycle (create, read, update, soft-delete, agent ownership, and agent-only identity verification), bank-account records and lifecycle, and read-only transaction history imported hourly from an external core-banking source by a scheduled worker. Every protected request is authorized per client with a fresh User Management decision, audit is delivered as sanitized records through the shared User Management audit store, and all data is isolated per legal entity. It replaces the former standalone Account Management service and the planned standalone Transaction service.

Build and test everything from the repository root (Java 25 and Docker required):

```sh
mvn verify
```

Each service builds, tests, versions and deploys independently from its own directory. The root Maven POM is an optional repository-wide build orchestrator. Client, Account and Transaction behavior runs in the one Client Management application. See [CONTRIBUTING.md](CONTRIBUTING.md) for the trunk-based workflow and CI.
