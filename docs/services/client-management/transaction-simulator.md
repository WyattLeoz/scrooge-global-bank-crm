# External core banking server (simulator)

The simulator plays the **external core banking server**: the bank's own system, outside the CRM, that hands transactions to the CRM. The CRM never calls it and shares no database with it. The two meet only at the `bank-files` bucket, where the simulator drops files into `inbound/` and the CRM's importer collects them. Its code lives in `services/client-management/simulator/` for convenience, but it builds its own image and runs as its own scheduled task with its own permissions. In dev it runs only with `enable_transaction_simulator` on; without it, the seed's history files are the only bank files. It is for local demonstration, tests and the dev environment, not production banking data or identity assurance. It has two modes: the file producer, which is how dev runs now, and the HTTP change stream, which stays for one release while the JSON importer is still compiled.

Run `python3 -m unittest discover -s simulator -p 'test_*.py'` from `services/client-management/` to check both. The tests use no network and no AWS.

## File producer

`files.py --once` writes the most recent closed 15-minute window as `inbound/transactions_<yyyy-MM-dd'T'HHmm>.csv`, named by the window's start in UTC, then exits. It also writes up to 8 earlier windows it has not produced yet, so a pause of up to two hours leaves no gap. Each file is CSV v1: the fixed header, one line per transaction, and a `TRAILER,<count>` last line, in UTF-8 with LF line endings and no quoting. An empty roster gives the header and `TRAILER,0`.

- **Rows:** the live feed's transactions for the window's thirty 30-second slots (see below), with the same `SIM-<slot>-<n>` IDs. A window already imported over HTTP is replayed by the importer, not duplicated.
- **Never overwritten:** every write is "create if absent". On S3 that is `put_object` with `IfNoneMatch='*'` and `ChecksumAlgorithm='SHA256'`; a key that already exists (HTTP 412) is left as it is.
- **Ledger:** the importer moves files out of `inbound/`, so the producer also writes `produced/<name>`, holding the file's SHA-256, before each file. A window with a ledger entry is not sent again. If the run fails between the two writes, that window is skipped from then on; the data is synthetic.
- **Output:** the log names keys and counts only, never record values. The exit code is 0 on success, 1 on a failure (roster unavailable, S3 error) and 2 when no destination is set.

Locally, write into a directory instead of S3. `DIR/inbound/` is the layout the importer's directory store reads:

```bash
cd services/client-management
DEMO_ROSTER_FILE=/path/to/roster.json python3 simulator/files.py --once --out-dir /tmp/bank-files
```

In dev, an ECS task on the simulator image runs it every 15 minutes with `entryPoint` set to `["python", "-u", "files.py", "--once"]`. It reads `BANK_FILES_BUCKET`, `AWS_REGION` and `DEMO_ROSTER_SECRET_ID`, and needs `s3:PutObject` on `inbound/*` and `produced/*`. See [shared dev operations](../../cloud/operations.md#environment-controls).

## Roster and live feed

Both modes emit transactions only for the accounts in the roster: `{"legalEntityId", "accounts": [{"clientId", "accountId"}]}`, read from the Secrets Manager secret `DEMO_ROSTER_SECRET_ID` (written by `scripts/db/seed_demo.py`) or from the file `DEMO_ROSTER_FILE`.

`live.py` is deterministic and stateless. One 30-second slot yields 0 to 2 transactions with `bankTransactionId` `SIM-<slot>-<n>`, so a restart, a repeated request or a second file run produces the same records.

## HTTP change stream (transitional)

`server.py` is removed with the JSON importer in the release after the file import. By default it serves `pages.json` on loopback only. Set `DEMO_CORE_BANKING_CLIENT_ID` and `DEMO_CORE_BANKING_CLIENT_SECRET` to arbitrary test values, then run `python3 simulator/server.py` from `services/client-management/`. The OAuth token endpoint is `http://127.0.0.1:8089/oauth/token` and the change stream is `http://127.0.0.1:8089/transactions/changes`. Point the Client Management core-banking base URL and token URI at them, use the same test client credentials, and set page size to `1`. The stream holds two new transactions, one rejected record, an update to the first transaction, then an empty completion page. The client and account UUIDs in `pages.json` must exist in the local database for the valid records to be accepted. No credentials are stored in the folder.

With `DEMO_CORE_BANKING_MODE=live`, the server serves the live feed instead of `pages.json`, refreshes the roster every minute, and may bind a private interface (`DEMO_CORE_BANKING_HOST`, `DEMO_CORE_BANKING_PORT`). The slot length is `DEMO_TICK_SECONDS` (default 30); the file producer always uses 30. The first request with no cursor starts from now and returns an empty page. `GET /health` needs no token.
