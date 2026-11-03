# Feature 3: Bank Account Transactions

Agents need to see what happened on a client's accounts, but the bank's core banking system owns those transactions, not the CRM. The core banking side drops CSV transaction files into an S3 bucket. A scheduled import task reads each file as one import run, checks it, upserts its transactions into Client Management's database and records every rejected row with a reason. Agents then read an account's transactions in the CRM, and Admins can see how each import run went.

## AWS view

![D3 Bank Account Transactions: AWS components and the numbered steps of the main flow](../diagrams/d3-transactions.png)

The numbered steps in the picture follow the main sequence diagram below, "A bank file becomes transactions".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### A bank file becomes transactions

The core banking side is outside the CRM. In dev it is either the synthetic bank (the simulator's `files.py`, behind `enable_transaction_simulator`) or the demo seed, which drops each Agent's history as `inbound/demo-history_<agent>_<date>.csv`. The bucket and the import schedule always exist.

```mermaid
%% id: f3-bank-file-to-transactions
sequenceDiagram
  autonumber
  participant Bank as Core banking (external)
  box CRM on AWS
  participant S3 as S3 bank-files bucket
  participant Sch as EventBridge Scheduler
  participant Imp as Import task (ECS Fargate)
  participant DB as Aurora client_management
  participant CM as Client Management service
  participant Aud as Audit (S0b)
  end
  Note over Bank: simulator files.py every 15 minutes (enable_transaction_simulator)<br>or the demo seed's history files
  Bank-)S3: put CSV into inbound/ (only if absent)
  Sch->>Imp: RunTask every 5 minutes
  Imp->>DB: take the import lock (advisory lock)
  Imp->>S3: list inbound/ in name order
  Imp->>DB: save RUNNING run + start audit intent
  Imp->>S3: claim: move to processing/runId/
  Imp->>S3: read the file, verify its SHA-256
  Note over Imp: check format, encoding, header, trailer count<br>then each row's fields
  Imp->>DB: per chunk: upsert transactions, save rejected rows
  Imp->>DB: complete the run + completion audit intent
  Imp->>S3: move to processed/ (failed/ with result.json)
  Imp->>DB: release the lock, task exits
  CM->>DB: dispatcher reads the import audit outbox
  CM-)Aud: CRM Audit Event to the EventBridge bus
```

| Step | What happens | Code |
|---|---|---|
| 1 | The bank writes a CSV file into `inbound/`, only if no object with that name exists (`If-None-Match`). The synthetic bank first writes a `produced/` marker so a window is sent once. The demo seed uploads a history file only when none is still waiting. The producer role may only put objects; it cannot list, read or delete. | `services/client-management/simulator/files.py#produce` · `scripts/db/seed_demo.py#upload_history` · `terraform/environments/dev/bank-files.tf#aws_scheduler_schedule` · `terraform/environments/dev/bank-files.tf#aws_iam_role_policy` |
| 2 | EventBridge Scheduler starts a new Fargate task from the Client Management image every 5 minutes, with the importer as entry point. The schedule is disabled while dev is paused. | `terraform/environments/dev/transaction-import.tf#aws_scheduler_schedule` · `terraform/environments/dev/transaction-import.tf#aws_ecs_task_definition` · `services/client-management/src/main/java/com/scrooge/crm/importer/CoreBankingImportApplication.java#main` |
| 3 | The run takes a PostgreSQL session advisory lock for its source system and legal entity, on a connection of its own. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importFiles` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/corebanking/PostgresImportRunLock.java#tryAcquire` |
| 4 | It first recovers anything a dead runner left in `processing/`, then lists `inbound/` in name order, up to 20 files per run. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#recover` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#list` |
| 5 | For each file it saves a `RUNNING` import run with the file name and size, and writes `TRANSACTION_IMPORT_STARTED` to the import audit outbox in the same database transaction. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunLifecycleService.java#startFile` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/ImportAuditRecorder.java#recordRunStarted` |
| 6 | It claims the file by copying it to `processing/<runId>/` and deleting the original. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importFile` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#claim` |
| 7 | It reads the whole file, asking S3 for the stored SHA-256, and records the file's digest and format on the run. It then checks size, format, UTF-8, header and `TRAILER,<count>` before anything is saved, and checks each row's fields. A file whose SHA-256 was already imported is skipped. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#read` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#process` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/bankfile/BankFileParser.java#parse` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/SourceRecordValidator.java#validate` |
| 8 | Rows are applied in chunks of 500. Each chunk commits, in one transaction, the new or updated transactions (keyed by source system and bank transaction ID), each rejected row with line number, field and reason (unknown client, client/account mismatch, stale change and so on), the run's counts and a `TransactionsImported` business event. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importLines` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportPageProcessor.java#commitChunk` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionImportService.java#apply` |
| 9 | The run is completed as `SUCCEEDED`, `PARTIALLY_SUCCESSFUL` (some rows rejected), `FAILED` (all rows rejected, or a file failure) or `SKIPPED`, with `TRANSACTION_IMPORT_COMPLETED` written to the outbox in the same transaction. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#complete` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunLifecycleService.java#complete` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunStatus.java#afterReading` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/ImportAuditRecorder.java#recordRunOutcome` |
| 10 | The file moves to `processed/<yyyy>/<MM>/<dd>/`, or to `failed/<yyyy>/<MM>/<dd>/` with `<name>.result.json` (run ID, status, category, counts, no row values). A skipped duplicate goes to `processed/` with a result file. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#fileAway` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#finish` |
| 11 | After the last file the lock is released and the task exits: status 1 if any run `FAILED`, otherwise 0. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/corebanking/ImportInvocation.java#exitStatus` · `services/client-management/src/main/java/com/scrooge/crm/importer/CoreBankingImportApplication.java#main` |
| 12 | The import task cannot publish audit itself. The always-on Client Management service polls the import audit outbox. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/config/AuditDeliveryConfig.java#importAuditOutboxDispatcher` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditDeliveryDispatcher.java#dispatchPending` |
| 13 | It publishes each event as `CRM Audit Event` to the EventBridge bus, from where the audit pipeline stores it. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/eventbridge/CanonicalAuditPublisher.java#eventBridgeImportAudit` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementImportAuditAdapter.java#canonicalOutcome` |

A partly successful run's completion audit reaches the audit store with outcome `PARTIALLY_SUCCESSFUL` and the run's category as reason (`UserManagementImportAuditAdapter#canonicalOutcome`). The audit log shows it as "Partially successful".

### Import failure paths

```mermaid
%% id: f3-import-failure-paths
sequenceDiagram
  autonumber
  participant Sch as EventBridge Scheduler
  participant Imp as Import task (ECS Fargate)
  participant DB as Aurora client_management
  participant S3 as S3 bank-files bucket
  Sch->>Imp: RunTask (rate 5 minutes, no retries)
  Imp->>DB: try the import lock
  alt another run holds the lock
    DB-->>Imp: not acquired
    Note over Imp: records nothing, exits 0
  else lock taken
    Imp->>S3: look in processing/ for a dead runner's file
    Imp->>DB: mark a left-over RUNNING run FAILED (INTERRUPTED)
    alt listing or recovery fails
      S3-->>Imp: S3 or KMS error
      Imp->>DB: one FAILED run with no file (SOURCE_UNAVAILABLE, TIMEOUT...)
    else claim fails
      Imp->>DB: run FAILED while reading, file stays in inbound/
    else corrupt file
      Imp->>S3: read the file
      Note over Imp: bad format, encoding, header, trailer, count or checksum<br>nothing is saved
      Imp->>DB: run FAILED with its category + completion audit
      Imp->>S3: move to failed/date/ with name.result.json
    else same content imported before
      Imp->>DB: run SKIPPED (DUPLICATE_FILE)
      Imp->>S3: move to processed/date/ with name.result.json
    else reading or saving stops part-way
      Imp->>DB: run FAILED or PARTIALLY_SUCCESSFUL at FETCH or SAVE
      alt stopped fewer than 3 times
        Imp->>S3: return the file to inbound/
      else third stop
        Imp->>S3: move to failed/date/ with name.result.json
      end
    end
    Note over Imp: exit 1 if any run FAILED, so ECS shows the task failed
  end
  Note over Sch,Imp: the Scheduler does not retry a failed RunTask<br>the next tick, 5 minutes later, tries again
```

| Step | What happens | Code |
|---|---|---|
| 1 | The schedule has `maximum_retry_attempts = 0`: if starting the task fails, nothing retries it until the next 5-minute tick. Retrying is left to the next run, which finds whatever is still in `inbound/`. | `terraform/environments/dev/transaction-import.tf#aws_scheduler_schedule` |
| 2–3 | A run that finds the lock held (for example, the previous run is still importing) records nothing and exits 0. Files are only moved while the lock is held. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importFiles` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/corebanking/PostgresImportRunLock.java#tryAcquire` |
| 4–5 | Recovery: a file in `processing/` whose run is still `RUNNING` belongs to a runner that died. Its run is completed `FAILED` with category `INTERRUPTED`, then the file is filed away by the same rules as a file that stopped (steps 14–16). A file with no run goes back to `inbound/`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#recover` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#inProcessing` |
| 6–7 | If S3 or KMS refuses the listing or recovery, one `FAILED` run with no file is recorded, so the outage shows on the Import runs page. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#recordUnreachable` |
| 8 | If the claim (copy and delete) fails, the run fails at the reading stage and the file stays in `inbound/` for the next run. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#importFile` |
| 9–11 | A corrupt file (empty, not CSV, not UTF-8, wrong header, missing trailer, wrong record count, checksum mismatch, too large) fails before any row is saved. Its content will not change, so it goes straight to `failed/` with a result file. A different file reusing an imported name fails the same way (`FILE_NAME_REUSED`). | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#process` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/bankfile/BankFileFailureCategory.java` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#finish` |
| 12–13 | A file whose SHA-256 matches an imported one is `SKIPPED` with reason `DUPLICATE_FILE` and goes to `processed/`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#process` |
| 14–16 | A read failure, a failed chunk commit, an internal error or an interruption is transient. Chunks already committed stay (the run is `PARTIALLY_SUCCESSFUL` if it accepted rows). The file goes back to `inbound/` until it has stopped 3 times (`CRM_BANK_FILES_MAX_ATTEMPTS`), then to `failed/`. Re-importing is safe because rows are upserted by their bank transaction ID. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#isTransient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#fileAway` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/S3BankFileStore.java#returnToInbox` · `services/client-management/src/main/resources/application.yml` |
| note | Every failure also writes an `IMPORT ALERT` log line to the task's CloudWatch log group, naming the category, stage and line number, never a value from the file. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/bankfiles/BankFileImportService.java#complete` · `terraform/environments/dev/transaction-import.tf#aws_cloudwatch_log_group` |

### Admin views import runs

```mermaid
%% id: f3-admin-views-import-runs
sequenceDiagram
  autonumber
  actor Admin
  participant UI as CRM web app
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant UM as User Management
  participant DB as Aurora client_management
  Admin->>UI: open Import runs (Admin menu)
  UI->>Edge: GET /api/v1/import-runs?page=0
  Edge->>CM: forward
  Note over CM: token + authorization check (S0a)
  CM->>UM: fresh authorization decision for the read
  alt User Management unavailable
    CM-->>UI: 503
  else not an active Admin or Root Admin
    CM-->>UI: 403
  else Admin
    CM->>DB: runs of the legal entity, newest first
    DB-->>CM: page of runs
    CM-->>UI: 200 runs with file, status and counts
  end
  Admin->>UI: open one run
  UI->>Edge: GET /api/v1/import-runs/runId and its /rejections
  Edge->>CM: forward
  Note over CM: same checks as above
  CM->>DB: the run, then its rejections in line order
  DB-->>CM: run and rejected lines
  CM-->>UI: 200 facts, failure reason, rejected lines
  Note over CM: not audited: runs and rejections hold no client details
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Admin menu shows "Import runs" only to Admins and Root Admins; the route is wrapped in a role guard. | `frontend/src/components/layout/AppShell.tsx` · `frontend/src/App.tsx#import-runs` · `frontend/src/pages/imports/ImportRunsPage.tsx#ImportRunsPage` |
| 2–3 | The page asks for a page of runs. | `frontend/src/api/clientManagement.ts#importRuns` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ImportRunController.java#list` |
| 4–6 | The service asks User Management again for a fresh decision and requires an active Admin or Root Admin. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunQueryService.java#requireAdmin` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/security/ClientOperationAuthorizationService.java#reauthorizeRead` |
| 7–9 | Runs of the caller's legal entity come back newest first, with file, status and counts. Runs are kept 30 days. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunQueryService.java#list` |
| 10–12 | The run page loads the run and its rejected lines. | `frontend/src/pages/imports/ImportRunPage.tsx#ImportRunPage` · `frontend/src/api/clientManagement.ts#importRejections` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ImportRunController.java#get` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ImportRunController.java#rejections` |
| 13–15 | The run, then its rejections in line order (line, field, reason, no row values). These reads are not audited. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunQueryService.java#get` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunQueryService.java#rejections` |

### Agent views an account's transactions

```mermaid
%% id: f3-agent-views-account-transactions
sequenceDiagram
  autonumber
  actor Agent
  participant UI as CRM web app
  participant Edge as Edge (CloudFront → ALB)
  participant CM as Client Management
  participant UM as User Management
  participant DB as Aurora writer (client_management)
  participant VK as Valkey page cache
  participant RD as Aurora reader
  participant Aud as Audit (S0b)
  Agent->>UI: open an account
  UI->>Edge: GET /api/v1/accounts/accountId/transactions
  Edge->>CM: forward
  Note over CM,UM: token + authorization check (S0a)
  alt User Management unavailable
    CM->>DB: failed read audit intent
    CM-->>UI: 503
  else caller confirmed
    CM->>DB: find the account, soft-deleted included
    CM->>DB: is its client assigned to this Agent
    alt account unknown or client not theirs
      CM->>DB: DENIED read audit intent
      CM-->>UI: 404 (same as not found)
    else allowed
      CM->>VK: cached page for this account, filter and page
      alt not cached, or Valkey down
        CM->>RD: page of transactions, filtered and sorted
        CM->>VK: keep the page for 60 s
      end
      CM->>DB: SUCCEEDED read audit intent
      CM-->>UI: 200 transaction page
    end
  end
  CM-)Aud: dispatcher sends TRANSACTIONS_LISTED
```

| Step | What happens | Code |
|---|---|---|
| 1–2 | The account page shows a transaction panel that lists the account's transactions with paging, status, type and date filters. | `frontend/src/pages/accounts/AccountDetailPage.tsx#AccountDetailPage` · `frontend/src/pages/transactions/TransactionPanel.tsx#TransactionPanel` · `frontend/src/pages/transactions/TransactionPanel.tsx#TransactionPanel` · `frontend/src/api/transaction-management.ts#listForAccount` |
| 3 | The request reaches the controller after the shared checks. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/TransactionController.java#listAccountTransactions` |
| 4–5 | If User Management cannot confirm the caller, the filter records a failed `TRANSACTIONS_LISTED` intent and the API returns 503. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/LiveUserAuthorizationFilter.java#recordTransactionReadDependencyFailure` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/TransactionReadAuditRecorder.java#recordAuthorizationFailure` |
| 6–7 | The account is found in this legal entity, soft-deleted ones included so history stays readable. The client must be assigned to this Agent (Admins and Root Admins may read any client in the entity). | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#listAccountTransactions` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/security/ClientAccountAccessEvaluator.java#evaluate` |
| 8–9 | An unknown account and a client that is not theirs both give the same 404, with a `DENIED` read intent. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/TransactionReadAuditRecorder.java#recordResourceUnavailable` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/TransactionReadAuditRecorder.java#record` |
| 10–12 | Only after the access check, the page is looked up in Valkey, keyed by account, filter, sort and page. On a miss it is read from the Aurora reader endpoint, in a read-only transaction of its own, and kept for 60 s. The reader can lag the writer by a few seconds, so a transaction imported moments ago may be missing; each import run clears the cache. If Valkey fails, the page is read from the reader. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#cachedPage` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionHistorySpecification.java` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/shared/ReplicaReads.java` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/cache/ValkeyTransactionPageCache.java#get` · `terraform/environments/dev/services.tf#DB_READER_URL` |
| 13–14 | The `SUCCEEDED` read intent is written on the writer, in the request's transaction, so a cached page is audited too. If the intent cannot be written, the read fails with 503. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#listAccountTransactions` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/TransactionReadAuditRecorder.java#record` |
| 15 | The service's dispatcher publishes the read audit to EventBridge. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/config/AuditDeliveryConfig.java#transactionReadAuditOutboxDispatcher` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/eventbridge/CanonicalAuditPublisher.java#eventBridgeTransactionAudit` |

## Audit actions

| Action | When | Where emitted |
|---|---|---|
| `TRANSACTION_IMPORT_STARTED` | An import run starts: one per bank file before it is claimed, or a no-file run when S3 cannot be listed. Outcome `SUCCEEDED`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunLifecycleService.java#startFile` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/ImportAuditRecorder.java#recordRunStarted` |
| `TRANSACTION_IMPORT_COMPLETED` | Every run ends, including an interrupted one. Delivered as `SUCCEEDED` (also for a skipped duplicate, reason `DUPLICATE_FILE`) or `FAILED` with the failure category as reason. A partly successful run is delivered as `PARTIALLY_SUCCESSFUL`. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRunLifecycleService.java#complete` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/ImportAuditRecorder.java#recordRunOutcome` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementImportAuditAdapter.java#canonicalOutcome` |
| `TRANSACTION_IMPORT_CURSOR_RESET` | No longer written: the cursor reset went with the JSON change-stream importer. The name stays in the enum so that old audit rows still read. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/audit/ImportAuditAction.java#TRANSACTION_IMPORT_CURSOR_RESET` |
| `TRANSACTIONS_LISTED` | A client's or an account's transactions are listed, allowed, denied or with User Management unavailable. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#listAccountTransactions` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#listClientTransactions` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/security/LiveUserAuthorizationFilter.java#recordTransactionReadDependencyFailure` |
| `TRANSACTION_READ` | One transaction is opened by its CRM ID. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryService.java#getTransaction` |

`TRANSACTION_IMPORT_RUN` is still in the action vocabulary but no current code emits it.

## NFR notes

- **Availability.** The import runs apart from the web tasks, so a failed or slow import never affects reads; Agents see the last imported data. A failed task start is not retried (`maximum_retry_attempts = 0` in `terraform/environments/dev/transaction-import.tf`); the next run 5 minutes later picks up what is left. Files in `inbound/` and `processing/` never expire, and a dead runner's file is recovered by the next run (`BankFileImportService#recover`).
- **Consistency.** One run at a time per source and legal entity, through a PostgreSQL session advisory lock that a dead task cannot leave held (`PostgresImportRunLock#tryAcquire`). Each chunk commits its transactions, rejections, counts and business event together (`ImportPageProcessor#commitChunk`). Each run state change commits with its audit intent (`ImportRunLifecycleService`). Rows are upserted on the unique `(source_system, bank_transaction_id)` (`V6__create_transaction_import_model.sql`), stale or contradictory changes are rejected (`TransactionImportService#apply`), and a repeated file is skipped by SHA-256, so retries are safe.
- **Security.** The importer logs in as `crm_client_importer`, which may only touch the import tables and read clients and accounts (`V12__grant_importer_least_privilege.sql`). Its IAM role may only list `inbound/` and `processing/` and write by prefix (`aws_iam_role_policy.transaction_import`); the bank's producer may only put objects (`aws_iam_role_policy.bank_file_producer`). The bucket is SSE-KMS, HTTPS-only and blocks public access (`terraform/environments/dev/bank-files.tf`). Logs, run failures and result files name categories, line numbers and fields, never file values. Transaction reads need a fresh User Management decision and the client's assignment, return the same 404 for "not yours" and "not there", and fail closed (503) if the read audit cannot be written. Import runs are Admin-only.
- **Scalability.** A run takes at most 20 files, in chunks of 500 rows (`services/client-management/src/main/resources/application.yml`), on a 0.5 vCPU / 1 GB Fargate task with a 3-connection pool. Because of the lock, throughput is one run at a time; a backlog drains over several runs. Account and client reads use the `ix_bank_transaction_account_occurred` and `ix_bank_transaction_client_occurred` indexes and are paged.
- **Retention.** `processed/` and `failed/` objects expire after 30 days (`aws_s3_bucket_lifecycle_configuration.bank_files`), and the Client Management service purges import runs and rejections after 30 days (`ImportRetentionService#purgeExpired`). Transactions are kept.
