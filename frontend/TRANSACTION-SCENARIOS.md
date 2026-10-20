# Transaction demo scenarios

This covers Feature 3 and Appendix 2’s transaction fields in [the project brief](../1-%20CS301-Project-v18.0%20%281%29.docx). It covers transactions only.

## Browser demo

In mock mode, [seed.ts](src/mock/seed.ts) supplies 144 fictional transactions: 12 for each of the 12 existing demo accounts. Each record uses the existing account ID and that account’s client ID, currency and opening date. Clients without accounts have no transaction history. Newly opened accounts start empty; opening an account does not create a banking transaction.

Each account has two records for every combination:

| Direction | Bank status |
| --- | --- |
| Deposit | Completed |
| Deposit | Pending |
| Deposit | Failed |
| Withdrawal | Completed |
| Withdrawal | Pending |
| Withdrawal | Failed |

Open **Amelia Tan → Transactions** for combined client history, or open one of her accounts for account-specific history. Filters support status, direction, inclusive timestamps and transaction ID; sorting and pagination follow the read API. Detail links resolve the same records. Other Agents cannot read these records. Admin and Root Admin can read client, account and transaction data across Agents in the same legal entity; client business writes remain forbidden.

Existing browser storage receives missing fixtures by stable transaction ID. Existing transactions and client edits are preserved; deleted accounts and deleted clients are not restored. Refreshing does not duplicate records. Seeded accounts have transaction references and cannot be deleted; use a newly opened empty account to demonstrate deletion.

## External import scenarios

Browser fixtures represent imported banking history. The separate [transaction scenario pack](../services/client-management/demo/transaction-scenarios/README.md) supplies valid inputs, rejected inputs, raw malformed data and fault instructions for the existing importer. Import failures are not inserted as banking transactions. A bank transaction with status `FAILED` is still a valid imported record; it is distinct from a failed import run.

| Brief requirement | Fixture or implementation | Automated evidence |
| --- | --- | --- |
| Dummy transaction fields and all direction/status combinations | Browser seed; `01-successful.json` | `mock-transactions.test.mjs`; `SimulatorChangesAdapterTest.projectBriefScenarioFilesAreParsedWithTheirExpectedCounts` |
| Separate external source | Existing `simulator/server.py` and its OAuth/changes endpoints | `simulator/test_server.py`; `SyntheticSimulatorImportIT` uses real HTTP/OAuth and disposable PostgreSQL |
| Successful, partially successful and failed processing | `01-successful.json`, `02-partially-successful.json`, response/fault fixtures | `CoreBankingImportServiceTest` checks terminal outcomes and failure categories |
| Start/end timestamps and processed/accepted/rejected counts | Import-run audit evidence | `terminalAuditEvidenceContainsTimesAndAllProcessingCounts`; `processingExceptionRecordsFailedOutcomeWithTimesAndZeroCommittedCounts` |
| Unparseable records and rejection reasons | `02-partially-successful.json`, `03-all-records-rejected.json` | Actual fixture bytes pass through `SimulatorChangesAdapterTest`; persistence tests verify integrity constraints |
| Invalid envelope, corrupted JSON and unsupported format | `04-malformed-envelope.json`, `05-corrupted-json.txt`, `06-unsupported-format.xml` | `projectBriefRawFailureFilesAreRejectedWithoutNormalization` tests original bytes/content types; orchestrator tests verify failed-run audit categories |
| External connection failures | `09-failure-injection.json` describes refusal, timeout and HTTP 503 | Adapter connection-refusal/timeout/HTTP-failure tests and `externalSourceFailuresProduceFailedRunAuditWithTheSafeReason` |
| System exceptions and processing errors | `09-failure-injection.json` describes persistence failure | Processing-exception audit test; `ImportPageAtomicityIT` and `ImportRunLifecycleAtomicityIT` verify rollback |
| Retry and source corrections (additional boundaries) | `07-empty.json`, `08-status-change-pages.json`, simulator changes/replay stream | Empty-source tests and `SyntheticSimulatorImportIT` verify updates and replay without duplicate rows |

The current importer labels an all-records-rejected page `PARTIALLY_SUCCESSFUL`, with zero accepted records. This existing policy is documented in the scenario pack; these fixture changes do not alter it.

The fixture pack’s bootstrap imports valid records into a selected **local service account** when explicitly run. It is separate from browser localStorage. These checks do not import data into the running local services, create AWS infrastructure, or demonstrate delivery to a live shared audit store. Outbox delivery/retry behavior has separate adapter and dispatcher tests.

## Verification

From `frontend/`, run `node --import tsx --test tests/*.test.mjs` and `npm run typecheck`. `e2e/transactions.spec.ts` checks client history, filtering and detail navigation. `e2e/accounts.spec.ts` checks deletion protection when transaction references exist and deletion of a newly opened empty account.

From the repository root, use Java 25 and run:

```sh
mvn -f services/client-management/pom.xml -Dtest=SimulatorChangesAdapterTest,CoreBankingImportServiceTest,ImportPageProcessorTest,ImportStateTest,ImportAuditOutboxDispatcherTest,UserManagementImportAuditAdapterTest test
mvn -f services/client-management/pom.xml -Dtest=SyntheticSimulatorImportIT,TransactionImportPersistenceIT,ImportRunLifecycleAtomicityIT,ImportPageAtomicityIT test
python3 -m unittest discover -s services/client-management/simulator -p 'test_*.py'
```

Integration checks use disposable Docker databases. See the existing scenario-pack README for source selection, expected counts and instructions for demonstrating the import failures.
