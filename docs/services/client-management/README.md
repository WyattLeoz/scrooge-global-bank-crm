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

## NRIC/FIN handling

Every new client has a Singapore NRIC or FIN. It identifies the client and matches their identity card; it is never used to authenticate anyone.

- **Validation** ([`Nric`](../../../services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/Nric.java)): spaces are removed and letters upper-cased. The value must be S, T, F, G or M, seven digits and the right check letter (the de-facto algorithm, as SAP note 2572734 documents it). The leading digits are not checked against the birth year, which they follow only for citizens registered at birth from 1968.
- **Storage:** the full number is kept only encrypted, with AES-256-GCM under the client payload key (`CRM_CRYPTO_SECRET_KEY`). The ciphertext is bound to its row by the associated data `client-nric:v1:<legalEntityId>:<clientId>`, so a copy decrypts nowhere else. Beside it are an HMAC-SHA256 of `<legalEntityId>:<number>` under a separate key, `CRM_NRIC_INDEX_KEY`, and the last four characters. Without that key the roughly 5×10⁷ possible numbers could be hashed in seconds, so it lives only in Secrets Manager and the task's environment.
- **Uniqueness:** one client per number in a legal entity, soft-deleted clients included, as for email and phone. A second one gets `409` "a client with this NRIC/FIN already exists in this legal entity". The unique index from V34 catches races.
- **What leaves the service:** requests send `nric`, which is required on create and optional on update (absent means unchanged). Responses carry only `nricMasked` (`*****567D`, or null when none is recorded). Errors never repeat the value, `Nric.toString()` is the mask, and audit records hold the mask under "NRIC/FIN". A change is audited even when the last four characters stay the same. The lake exporter's column grants leave the NRIC columns out.
- **What masking achieves:** it limits what a screen shows, and that's all. The mask and a date of birth narrow the number to a handful of candidates, and an Agent who opens the uploaded card sees it in full.
- **Clients created before V33** have no number and show "Not recorded". The owning Agent adds it on the next edit; until then the document check below is "can't tell".
- **Legal basis:** PDPC's *Advisory Guidelines on the PDPA for NRIC and other National Identification Numbers* allow collecting an NRIC number where the law requires it. MAS Notice 626 requires a bank to identify its customers, including their identification number, and to keep those records after the relationship ends. PDPC and CSA have also told organisations to stop using full or partial NRIC numbers to authenticate people by 31 December 2026. This service uses the number only to identify and match.

## Onboarding document checks

A new client's identity document and proof of address are read by the [document reader](../document-reader/api.md), and fixed rules in [`OnboardingChecks`](../../../services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/onboarding/OnboardingChecks.java) check them against the profile. The client is approved automatically only when every check passes.

- The identity document gets an **NRIC/FIN Match** check. The reader returns the number it read from an identity card. Client Management hashes it at once with the client's legal entity and keeps only that hash, the last four characters and the reader's status on the document. If the hash equals the client's, the check passes, with masked evidence such as "*****567D matches the client's record". A different number fails it. The check is "can't tell" when the client has no number recorded, when no number was read (a passport, the back of a card, or an unreadable image), or when the number read has the wrong check letter. "Can't tell" holds the client for manual review.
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

Transaction lists (client and account history) and client search read the
Aurora reader endpoint (`DB_READER_URL`) in a read-only transaction of their
own, through a second, read-only connection pool. Everything else uses the
writer (`DB_URL`): every write, opening one client, one transaction's detail,
the ownership check before a list, and the audit record of the read. The reader
lags the writer by up to a few seconds, so a client or transaction written that
recently may be missing from a list until the next load; see the
[consistency table](../../architecture/overview.md#consistency). Without
`DB_READER_URL` (local runs, tests) everything reads the writer.

Pages of transaction history are cached in Valkey (ElastiCache, `CRM_VALKEY_HOST`,
TLS on dev) for 60 seconds. The cache is filled only after the request's access
check, which runs on every request, cached page or not, and every read is still
audited. A page is keyed by what it shows (client or account, filters, sort,
page), so a page reaches only callers allowed to read that client. The importer
clears the cache after every run, the only time transactions change, by moving
the cache to a new generation. Cached pages hold transaction amounts; Valkey is
private to the application subnets and encrypted at rest and in transit. Any
Valkey failure is logged by type only, and pages come from Aurora; the cache is
skipped for 30 seconds before it is tried again. Without `CRM_VALKEY_HOST` there
is no cache.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
- [Manual identity review](manual-verification.md)
- [Quality requirements and project traceability](requirements.md)
- [Transaction scenarios](transaction-scenarios.md)
- [External core banking server (simulator)](transaction-simulator.md)
- [Load and recovery testing](load-testing.md)
