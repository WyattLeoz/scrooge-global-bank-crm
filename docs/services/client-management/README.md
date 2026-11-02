# Client Management

One deployable service owns client profiles, bank accounts and read-only transactions imported from the bank's transaction files. Agents manage their own clients and record manual identity reviews; administrators read clients across their legal entity. Changes are audited. Account and Transaction are capabilities of this service, not separate applications.

The Spring Boot application keeps API, domain and infrastructure code together and uses service-owned PostgreSQL persistence with Flyway migrations. User Management supplies current authorization and shared audit ingestion. A separately runnable simulator plays the bank, writing transaction files to the file store.

## Service boundary

- **Owner of:** client profiles, lifecycle, verification state, assigned-agent
  ownership; bank-account records and lifecycle; read-only transaction history
  imported from the bank's transaction files; transaction-import runs (one per
  file), checkpoints, and rejected-record evidence; client, account, and transaction
  access decisions; Agents' notes and pinned facts about each client; audit and
  notification outboxes.
- Other services — and the frontend gateway — read Client, Account, and
  Transaction data only through Client Management APIs. Normal business consumers use these APIs; the lake exporter is a separate read-only, de-identified export integration.
- Transaction import is part of the Client Management bounded context: the
  headless `CoreBankingImportApplication`, from the same image, invokes Client
  Management ingestion logic. It is a worker, not a second owner of transaction
  data. It reads CSV files from the bank file store (`inbound/` in an S3 bucket in
  dev, a local directory otherwise), imports each as its own run, and files it
  under `processed/` or `failed/`; the HTTP change stream remains selectable with
  `CRM_TRANSACTION_IMPORT_SOURCE=api` while it is retired. In dev a scheduled ECS
  task runs it every 5 minutes, logging in as `crm_client_importer`, whose grants
  cover only the import tables; the local transaction bootstrap runs it once. The
  in-service timer (`CRM_IMPORT_TRIGGER_ENABLED`) is off in deployments. See
  [transaction import](api.md#transaction-import).
- One import runs at a time per source and legal entity. A run first takes a
  PostgreSQL advisory lock; a run that can't take it skips without recording a run,
  an audit entry or an alert. PostgreSQL frees the lock if the runner dies.
- No standalone Account or Transaction ECS service exists in the target runtime.

## Domain model

- A client owns zero or more accounts; an account belongs to exactly one client.
- A transaction belongs to exactly one account and one client; its `clientId`
  must equal the client that owns its `accountId`, or the import rejects it.
- Clients and accounts use soft deletion. Deletion never cascades into immutable
  transaction history, and account deletion no longer fails because historical
  transactions reference the account. Hard deletion and cascading transaction
  deletion are prohibited.

### Transaction record

| Field | Rule |
| --- | --- |
| `transactionId` | CRM-generated UUID; stable for the record's life. |
| `sourceSystem`, `bankTransactionId` | Source identity; `(sourceSystem, bankTransactionId)` is unique and is the import idempotency key. |
| `clientId`, `accountId` | Required references; association is immutable after create. |
| `type` | `DEPOSIT` or `WITHDRAWAL`. |
| `amount` | Positive `NUMERIC(19,4)` decimal serialized as a JSON number; binary floating point is prohibited. |
| `currency` | ISO 4217 code, validated against the account currency. |
| `occurredAt`, `sourceUpdatedAt`, `importedAt` | Instants stored as `TIMESTAMPTZ`. |
| `status` | `COMPLETED`, `PENDING`, or `FAILED`. |

CRM users cannot create, modify, or delete transactions; the external source is
authoritative for transaction content.

## Onboarding document checks

A new client's identity document and proof of address are read by the [document reader](../document-reader/api.md), and fixed rules in [`OnboardingChecks`](../../../services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/OnboardingChecks.java) check them against the profile. The client is approved automatically only when every check passes.

- Each document also gets a **Reader Warnings** check. It passes when the reader flagged nothing. When it flagged something (text addressed to the checker, one side of an ID card, impossible or future dates), it is "can't tell", with the reason. The client is then held for an agent to review, whatever the other checks found.
- The checks say what a document shows, not that it is genuine.

## Legal-entity isolation

Each deployment processes exactly one configured legal entity (Singapore is the
first; another entity is deployed separately from the same Terraform modules).
The legal entity comes from trusted configuration, never from a request body.
Records that do not belong to the configured entity are rejected and audited.

## Persistence

One service-owned schema, `client_management`, inside the shared Aurora
Serverless v2 PostgreSQL cluster. Flyway migrations live under
`src/main/resources/db/migration/client-management/`. Soft deletion everywhere;
instants stored `TIMESTAMPTZ` in UTC.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
- [Manual identity review](manual-verification.md)
- [Quality requirements and project traceability](requirements.md)
- [Transaction scenarios](transaction-scenarios.md)
- [Transaction simulator](transaction-simulator.md)
- [Load and recovery testing](load-testing.md)
