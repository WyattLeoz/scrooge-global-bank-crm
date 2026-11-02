# Synthetic core-banking source

This loopback-only server is a separate HTTP process inside the Client Management repository folder. It is for local demonstration and tests, not production banking data or identity assurance.

Set `DEMO_CORE_BANKING_CLIENT_ID` and `DEMO_CORE_BANKING_CLIENT_SECRET` to arbitrary test values, then run `python3 simulator/server.py` from `services/client-management/`. The OAuth token endpoint is `http://127.0.0.1:8089/oauth/token`; the change stream is `http://127.0.0.1:8089/transactions/changes`. Point the Client Management core-banking base URL and token URI at those loopback endpoints, use the same test client credentials, and set page size to `1`. The stream contains two new transactions, one rejected record, an update to the first transaction, then an empty completion page. The client and account UUIDs in `pages.json` must exist in the local database for the valid records to be accepted.

Run `python3 -m unittest discover -s simulator -p 'test_*.py'` from `services/client-management/` to check the source independently. No credentials are stored in this folder, and by default the listener cannot bind to a non-loopback interface.

## Live mode (dev environment)

With `DEMO_CORE_BANKING_MODE=live` the server keeps emitting new transactions instead of replaying `pages.json`, and may bind a private interface (`DEMO_CORE_BANKING_HOST`, `DEMO_CORE_BANKING_PORT`). Dev runs it as the `core-banking-simulator` ECS service when **enable_transaction_simulator** is on, and the `transaction-import` scheduled task imports from it every 5 minutes; see [shared dev operations](../../cloud/operations.md#environment-controls). The website tasks hold no bank credentials.

- Only the accounts in the roster are used. The roster is `{"legalEntityId", "accounts": [{"clientId", "accountId"}]}`, read from the Secrets Manager secret `DEMO_ROSTER_SECRET_ID` (written by `scripts/db/seed_demo.py`) or from the file `DEMO_ROSTER_FILE`, and refreshed every minute.
- The feed is deterministic and stateless: one slot every `DEMO_TICK_SECONDS` (default 30) yields 0 to 2 transactions, `bankTransactionId` is `SIM-<slot>-<n>`, so a restart or a repeated request returns the same records. The first request with no cursor starts from now and returns an empty page.
- `GET /health` needs no token. Everything else is as above.
