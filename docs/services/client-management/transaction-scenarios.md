# Transaction dummy data and acceptance scenarios

This pack supplies synthetic bank transaction files and acceptance scenarios for transaction import. Fixtures stay under [services/client-management/demo/transaction-scenarios](../../../services/client-management/demo/transaction-scenarios); the optional bootstrap script imports valid records into the local app. The scenario list does not represent completed acceptance testing.

The brief requires an external server supplying client-account transactions to the CRM's own transaction table. It requires import audit records covering start/end times, processing outcome, processed/accepted/rejected counts, parsing failures and reasons, corrupted/invalid/unsupported formats, external connection failures, and system exceptions. It does not specify a file layout or error-category names; those below follow the current implementation, described in [transaction import](api.md#transaction-import).

Commands below explicitly identify their working directory; bare fixture filenames refer to the source fixture directory linked above.

## Bootstrap transactions into the local app

After the normal service/database bootstrap, create and verify a client and open an active SGD account. From the repository root, run:

```bash
bash services/client-management/bootstrap-transactions.sh --check
bash services/client-management/bootstrap-transactions.sh
```

The script requires Python 3, `psql`, Maven, and JDK 25. It reads the existing service `.env` without executing it as shell code; `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` environment values override those file settings. It refuses non-local database hosts. The database and existing service migrations must already be ready; the script never creates or migrates a database.

When exactly one eligible account exists, it is selected automatically. If several exist, select explicitly:

```bash
bash services/client-management/bootstrap-transactions.sh --account-id YOUR-ACCOUNT-UUID
```

This builds the service, writes one bank file into a temporary local inbox, and runs the existing headless importer once against it with `CRM_BANK_FILES_STORE=directory`. No server is started, no credentials are needed, no service configuration is changed and no application restart is required. The temporary inbox is deleted when the command finishes; the main app can remain running.

Only the 12 valid transactions from `01-successful.csv` are loaded. The script substitutes the selected client/account/entity IDs and uses the account creation timestamp for stable, non-future transaction timestamps. Other fixtures are not loaded. Each account gets a separate `DUMMY-BOOTSTRAP-<account UUID>` source namespace. Repeating the command writes the same file again, which the importer records as `SKIPPED` (`DUPLICATE_FILE`) without touching any row or CRM transaction ID. Each invocation still creates real import-run/audit evidence. `--check` performs read-only preflight checks without building or importing anything.

Open the selected client in the app and select **Transactions** to see the dummy data. The importer records counts, import audit intents, and chunk business-event intents. This does not initiate bank transfers or change account balances. Shared audit visibility still depends on the normal dispatcher configuration.

## File format and field mapping

Each fixture is a CSV v1 file: the header below, one record per line, then `TRAILER,<number of data lines>`.

```text
bank_transaction_id,client_id,account_id,legal_entity_id,type,amount,currency,occurred_at,status,source_updated_at
```

| Appendix 2 field | Column | Example |
| --- | --- | --- |
| ID | `bank_transaction_id` | `DUMMY-DEPOSIT-COMPLETED-01` |
| Client ID | `client_id` | `11111111-1111-4111-8111-111111111111` |
| Transaction | `type` | `DEPOSIT` or `WITHDRAWAL` |
| Amount | `amount` | `125.50` |
| Date | `occurred_at` | `2026-10-01T02:00:00Z` |
| Status | `status` | `COMPLETED`, `PENDING`, or `FAILED` |

The source ID is distinct from the stable CRM-generated `transactionId`. The importer also needs `account_id`, `legal_entity_id`, `currency`, and `source_updated_at`. Amounts are plain positive decimals; direction comes from `type`. Dates are ISO 8601 UTC instants, and `source_updated_at` may not be before `occurred_at`.

`01-successful.csv` contains two records for every required type/status combination, on October 1 and 2, 2026:

| Scenario | Type | Status | Amount (SGD) | Records |
| --- | --- | --- | --- | --- |
| TX-01 | Deposit | Completed | 125.50 | 2 |
| TX-02 | Deposit | Pending | 125.50 | 2 |
| TX-03 | Deposit | Failed | 125.50 | 2 |
| TX-04 | Withdrawal | Completed | 40.25 | 2 |
| TX-05 | Withdrawal | Pending | 40.25 | 2 |
| TX-06 | Withdrawal | Failed | 40.25 | 2 |

A valid transaction whose bank status is `FAILED` is still an accepted import record. Transaction status and import processing outcome are independent.

## Scenarios and expected results

Counts below assume a first import into a fresh schema, existing matching client/account fixtures, and the matching legal entity. `manifest.json` holds the same expectations in machine-readable form, and `BankFileImportIT` imports every fixture in one invocation and checks each against it. Every fixture is its own run.

| Scenario | Fixture or action | Expected result | Requirement covered |
| --- | --- | --- | --- |
| IMP-01 | `01-successful.csv` | `SUCCEEDED`; 12 processed, 12 accepted, 0 rejected; 12 stored rows; file under `processed/` | Successful processing and counts; all six type/status combinations |
| IMP-02 | `02-partially-successful.csv` | `PARTIALLY_SUCCESSFUL`; 9 processed, 2 accepted, 7 rejected, each with its line and column; valid rows remain available | Partial success, rejection counts and reasons |
| IMP-03 | `03-all-records-rejected.csv` | `FAILED`; 6 processed, 0 accepted, 6 rejected; no transaction writes; file under `failed/` with its result | Rejected records and the outcome label |
| IMP-04 | `04-truncated.csv`, `04b-no-trailer.csv` | `FAILED` at `VALIDATE`: `RECORD_COUNT_MISMATCH` at line 9 ("trailer says 12, file has 7 data lines"), or `MISSING_TRAILER` at line 4; nothing saved | Invalid format, truncated file |
| IMP-05 | `05-corrupted-encoding.csv` | `FAILED` at `VALIDATE`, `INVALID_ENCODING`, line 5; nothing saved | Corrupted data and parsing failure |
| IMP-06 | `06-unsupported-format.xml`, `06b-unsupported-format.xlsx`, `06c-xlsx-named.csv` | `FAILED` at `VALIDATE`, `UNSUPPORTED_FORMAT`; `file_format` `XML`, `XLSX`, `XLSX` (a spreadsheet renamed `.csv` is still a spreadsheet) | Unsupported format |
| IMP-07 | Make the store unreachable or slow; see `09-failure-injection.json` | `FAILED` at `FETCH`: `SOURCE_NOT_FOUND`, `SOURCE_ACCESS_DENIED`, `SOURCE_UNAVAILABLE` or `TIMEOUT`; the file is tried again up to 3 times | External service connection failures |
| IMP-08 | A chunk fails to save; see `09-failure-injection.json` | `SAVE`, `INTERNAL_FAILURE`; that chunk rolls back whole; `FAILED` if it was the first chunk, otherwise `PARTIALLY_SUCCESSFUL`; the file goes back to `inbound/` | System exceptions and processing errors |
| IMP-09 | `07-empty.csv` (header and `TRAILER,0`), `07b-zero-bytes.csv` | `SUCCEEDED` 0/0/0; and `FAILED`, `EMPTY_FILE` | Empty-source boundary |
| IMP-10 | `08a-status-change-pending.csv`, then `08b-status-change.csv` | Both `SUCCEEDED`; 4 processed, 4 accepted in all; only 2 stored transactions; pending deposit becomes completed, pending withdrawal becomes failed; CRM IDs stay stable | Source corrections |
| IMP-11 | `11-duplicate.csv` after `01-successful.csv` | `SKIPPED`, `DUPLICATE_FILE`, "same SHA-256 as run <id>"; nothing written; file under `processed/` with its result | Retry and idempotency |
| IMP-12 | `10-wrong-header.csv` | `FAILED` at `VALIDATE`, `INVALID_HEADER`, line 1 | Invalid format |

For IMP-02, lines 2 and 3 are valid. The next seven each isolate one invalid condition:

| Line | Invalid condition | Rejection | Column |
| --- | --- | --- | --- |
| 4 | Type `TRANSFER` | `INVALID_ENUM_VALUE` | `type` |
| 5 | Status `REVERSED` | `INVALID_ENUM_VALUE` | `status` |
| 6 | Negative amount | `INVALID_MONEY` | `amount` |
| 7 | Missing bank transaction ID | `MISSING_REQUIRED_FIELD` | `bank_transaction_id` |
| 8 | Malformed client UUID | `INVALID_FIELD_FORMAT` | `client_id` |
| 9 | Unparseable transaction date | `INVALID_FIELD_FORMAT` | `occurred_at` |
| 10 | Three fields instead of ten | `MALFORMED_LINE` | none |

The all-rejected outcome label is an implementation choice, not a requirement from the brief.

## Running a scenario by hand

The client/account UUIDs in these files match `LocalFixtures.ASSIGNED_CLIENT` and `LocalFixtures.ACTIVE_ACCOUNT` under `SG-TEST-ENTITY`; those fixtures must already exist (use the local-validation console). To use another test account, replace `client_id`, `account_id`, and `legal_entity_id` consistently with an existing ownership pair; currency must match its account.

From `services/client-management/`, with the local-console profile running against its default folder:

```bash
mkdir -p target/local-bank-files/inbound
cp demo/transaction-scenarios/02-partially-successful.csv target/local-bank-files/inbound/
```

Then start one import through the authenticated `POST /local-validation/v1/import-runs` flow. Use a distinct `CRM_CORE_BANKING_SOURCE_SYSTEM`, such as `DUMMY-REQ-IMP02`, for each independent scenario, so earlier runs cannot make a file a duplicate or a record a replay. For IMP-10 and IMP-11, drop both files in order. In dev, upload a fixture to the bucket's `inbound/` prefix instead; see the [transaction simulator](transaction-simulator.md).

`09-failure-injection.json` describes fault setup, not a bank file or a runnable fault injector. Fixtures that fail on purpose are never inserted as transaction rows.

## Evidence to collect

For each run, record its run ID, file name and SHA-256, start/end timestamps, terminal status, processed/accepted/rejected counts, and safe rejection/failure reasons. Check `client_management.import_run`, `client_management.import_rejection` (`line_number`, `field_name`), `client_management.bank_transaction`, and `client_management.import_audit_outbox`, and where the file was filed, with its `.result.json` when it failed or was skipped. Committed chunks have matching import business-event intent. A file refused at `VALIDATE` saves nothing.

The import audit outbox keeps the local outcome, including `SKIPPED`. The shared audit store accepts only `SUCCEEDED`, `DENIED` and `FAILED`, so a skipped duplicate reaches it as `SUCCEEDED` with reason `DUPLICATE_FILE`, and a partial run as `FAILED` with reason `PARTIALLY_SUCCESSFUL`; the completion payload keeps the local detail.

Confirm that owning agents can read imported transactions and other agents cannot. Imported data describes bank history; do not infer that importing these records changes account balances or initiates banking operations.

Local outbox persistence is separate from shared audit visibility. If shared audit evidence is required, verify delivery through the existing import-audit dispatcher and the shared store. Do not claim that audit delivery passed merely because an outbox row exists.

The automated references are `BankFileParserTest`, `BankFileImportServiceTest`, `BankFileImportIT` and `BankFileChunkAtomicityIT`; the transitional HTTP change stream keeps `SimulatorChangesAdapterTest` and `CoreBankingImportServiceTest`, with its JSON fixtures under `src/test/resources/contracts/simulator/scenarios/`. Bootstrapping the happy-path records does not establish that corrupted-file, connection-failure, or system-error acceptance scenarios passed.
