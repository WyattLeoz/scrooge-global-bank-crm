# Transaction dummy data and acceptance scenarios

This pack supplies synthetic external-bank transactions and acceptance scenarios for transaction import. Fixtures stay under [services/client-management/demo/transaction-scenarios](../../../services/client-management/demo/transaction-scenarios); the optional bootstrap script imports valid records into the local app. The scenario list does not represent completed acceptance testing.

The brief requires an external server supplying client-account transactions to the CRM's own transaction table. It requires import audit records covering start/end times, processing outcome, processed/accepted/rejected counts, parsing failures and reasons, corrupted/invalid/unsupported formats, external connection failures, and system exceptions. It does not specify HTTP routes, pagination, currency fields, or error-category names; those below follow the current implementation.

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

This builds the service, starts a temporary loopback-only banking source with random in-memory credentials, and runs the existing headless importer once. No service configuration is changed and no application restart is required. The temporary server stops when the command finishes; the main app can remain running.

Only the 12 valid transactions from `01-successful.json` are loaded. The script substitutes the selected client/account/entity IDs and uses the account creation timestamp for stable, non-future transaction timestamps. Other fixtures are not loaded. Each account gets a separate `DUMMY-BOOTSTRAP-<account UUID>` source namespace. Repeating the command replays the same source records without duplicating rows or changing their CRM transaction IDs. Each invocation still creates real import-run/audit evidence. `--check` performs read-only preflight checks without building, starting a listener, or importing anything.

Open the selected client in the app and select **Transactions** to see the dummy data. The existing importer records counts, checkpoint state, import audit intents, and page business-event intents. This does not initiate bank transfers or change account balances. Shared audit visibility still depends on the normal dispatcher configuration.

## Required fields and implementation mapping

| Appendix 2 field | Source JSON field | Example |
| --- | --- | --- |
| ID | `bankTransactionId` | `DUMMY-DEPOSIT-COMPLETED-01` |
| Client ID | `clientId` | `11111111-1111-4111-8111-111111111111` |
| Transaction | `type` | `DEPOSIT` or `WITHDRAWAL` |
| Amount | `amount` | `125.5` |
| Date | `occurredAt` | `2026-10-01T02:00:00Z` |
| Status | `status` | `COMPLETED`, `PENDING`, or `FAILED` |

The source ID is distinct from the stable CRM-generated `transactionId`. Additional fields required by the existing importer are `accountId`, `legalEntityId`, `currency`, and `sourceUpdatedAt`. Amounts are positive SGD amounts; direction comes from `type`. Dates are ISO 8601 UTC instants. JSON numbers are parsed as decimal amounts by the backend.

`01-successful.json` contains two records for every required type/status combination, on October 1 and 2, 2026:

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

Counts below assume a first import, existing matching client/account fixtures, the matching legal entity, and no previously imported `DUMMY-` source IDs. `manifest.json` provides the same counts and rejection categories in machine-readable form.

| Scenario | Input or action | Expected current behavior | Requirement covered |
| --- | --- | --- | --- |
| IMP-01 | `01-successful.json` | `SUCCEEDED`; 12 processed, 12 accepted, 0 rejected; 12 stored rows | Successful processing and counts; all six type/status combinations |
| IMP-02 | `02-partially-successful.json` | `PARTIALLY_SUCCESSFUL`; 8 processed, 2 accepted, 6 rejected; valid rows remain available | Partial success, rejection counts and reasons |
| IMP-03 | `03-all-records-rejected.json` | 6 processed, 0 accepted, 6 rejected; no transaction writes. Current code calls this `PARTIALLY_SUCCESSFUL` | Rejected records; exposes the current outcome-label policy |
| IMP-04 | `04-malformed-envelope.json`, HTTP 200, `application/json` | `FAILED`, `MALFORMED_ENVELOPE`; no rows or cursor advancement when this is the first response | Invalid format and failed processing |
| IMP-05 | Raw `05-corrupted-json.txt`, HTTP 200, **`application/json`** | `FAILED`, `MALFORMED_ENVELOPE`; no rows or cursor advancement on the first response | Corrupted data and parsing failure |
| IMP-06 | Raw `06-unsupported-format.xml`, HTTP 200, **`application/xml`** | `FAILED`, `UNSUPPORTED_MEDIA_TYPE`; no rows or cursor advancement on the first response | Unsupported format |
| IMP-07 | Refuse the transaction connection, time out, or return HTTP 503; see `09-failure-injection.json` | `FAILED` before any page commits; safe `UNAVAILABLE` or `TIMEOUT` category | External service connection failures |
| IMP-08 | Isolated test: throw during first-page persistence; see `09-failure-injection.json` | `FAILED`, `INTERNAL_FAILURE`; current page rolls back | System exceptions and processing errors |
| IMP-09 | `07-empty.json` | `SUCCEEDED`; 0 processed, 0 accepted, 0 rejected | Supplemental empty-source boundary |
| IMP-10 | `08-status-change-pages.json`, in order | 4 processed, 4 accepted, 0 rejected; only 2 stored transactions; pending deposit becomes completed, pending withdrawal becomes failed; CRM IDs stay stable | Supplemental source corrections |
| IMP-11 | Explicitly replay an already imported page with the same source identity in an isolated test | No duplicate transaction rows; replayed records count as processed, not newly accepted | Supplemental retry/idempotency |
| IMP-12 | Commit a valid page, then fail the next page; see `09-failure-injection.json` | `PARTIALLY_SUCCESSFUL`; committed page survives; checkpoint stays at the last committed page | Partial processing after a connection/processing failure |

For IMP-02, the first two items are valid. The next six each isolate one invalid condition:

| Invalid condition | Current rejection category |
| --- | --- |
| Type `TRANSFER` | `INVALID_ENUM_VALUE` |
| Status `REVERSED` | `INVALID_ENUM_VALUE` |
| Negative amount | `INVALID_MONEY` |
| Missing bank transaction ID | `MISSING_REQUIRED_FIELD` |
| Malformed client UUID | `MISSING_REQUIRED_FIELD` |
| Unparseable transaction date | `MISSING_REQUIRED_FIELD` |

The last two category names describe current adapter behavior; the scenario guide does not invent new error codes. The all-rejected outcome label is likewise an implementation observation, not a requirement from the brief.

## Serving the data with the existing external simulator

Use the dedicated local-validation environment. The client/account UUIDs in these files match `LocalFixtures.ASSIGNED_CLIENT` and `LocalFixtures.ACTIVE_ACCOUNT`; those fixtures must already exist under `SG-TEST-ENTITY`. They are not the real local client IDs discussed elsewhere in the project. To use another test account, replace `clientId`, `accountId`, and `legalEntityId` consistently with an existing ownership pair; currency must match its account.

Run the following from `services/client-management/`. This selects a fixture in memory and reuses the existing loopback-only simulator without replacing `simulator/pages.json`:

```bash
export DEMO_CORE_BANKING_CLIENT_ID=demo-client
export DEMO_CORE_BANKING_CLIENT_SECRET=synthetic-demo-only-secret
export TRANSACTION_FIXTURE=demo/transaction-scenarios/01-successful.json
python3 - <<'PY'
import json
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path('simulator').resolve()))
import server

payload = json.loads(Path(os.environ['TRANSACTION_FIXTURE']).read_text())
server.PAGES = payload if isinstance(payload, list) else [{'items': payload['items']}]
server.main()
PY
```

Configure the validation service with `CRM_CORE_BANKING_BASE_URL=http://127.0.0.1:8089`, `CRM_CORE_BANKING_TOKEN_URI=http://127.0.0.1:8089/oauth/token`, the same synthetic client ID/secret, and `CRM_CORE_BANKING_PAGE_SIZE=20`. Restart it after configuration changes. Use a distinct `CRM_CORE_BANKING_SOURCE_SYSTEM`, such as `DUMMY-REQ-IMP01`, for each independent scenario so that previous checkpoints and source identities cannot contaminate the expected counts. For IMP-10, allow at least three pages per run. Keep the same source identity throughout its three pages.

Invoke import through the existing authenticated local-validation `POST /local-validation/v1/import-runs` flow when using that profile. Normal deployments use the existing importer entry point; the validation endpoint is not available there. This pack does not start a scheduler, create clients/accounts, or reset existing checkpoints.

The simulator selection command supports `01`, `02`, `03`, `07`, and `08` only. It normalizes the response envelope, so it cannot reproduce corrupted JSON, missing envelopes, or XML. For `04`, `05`, and `06`, an isolated HTTP stub must return the fixture's **raw bytes** and the specified content type. `09-failure-injection.json` describes fault setup, not a bank response or a runnable fault injector. Malformed files and fault descriptors must never be inserted as valid transaction rows.

## Evidence to collect

For each import, record the actual run ID, source system, start/end timestamps, terminal status, processed/accepted/rejected counts, and safe rejection/failure reasons. Check `client_management.import_run`, `client_management.import_rejection`, `client_management.import_checkpoint`, `client_management.bank_transaction`, and `client_management.import_audit_outbox`. Successful page commits should have matching import business-event intent. Failure before a page commits must not advance its checkpoint.

Confirm that owning agents can read imported transactions and other agents cannot. Imported data describes bank history; do not infer that importing these records changes account balances or initiates banking operations.

Local outbox persistence is separate from shared audit visibility. If shared audit evidence is required, verify delivery through the existing import-audit dispatcher and the shared store. Do not claim that audit delivery passed merely because an outbox row exists.

Existing tests for response failures and processing outcomes are `SimulatorChangesAdapterTest` and `CoreBankingImportServiceTest`; persistence/rollback checks also live in `TransactionImportPersistenceIT`. These tests are references. Bootstrapping the happy-path records does not establish that corrupted-file, connection-failure, or system-error acceptance scenarios passed.
