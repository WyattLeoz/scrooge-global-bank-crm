# Synthetic core-banking source

This loopback-only server is a separate HTTP process inside the Client Management repository folder. It is for local demonstration and tests, not production banking data or identity assurance.

Set `DEMO_CORE_BANKING_CLIENT_ID` and `DEMO_CORE_BANKING_CLIENT_SECRET` to arbitrary test values, then run `python3 simulator/server.py` from `services/client-management/`. The OAuth token endpoint is `http://127.0.0.1:8089/oauth/token`; the change stream is `http://127.0.0.1:8089/transactions/changes`. Point the Client Management core-banking base URL and token URI at those loopback endpoints, use the same test client credentials, and set page size to `1`. The stream contains two new transactions, one rejected record, an update to the first transaction, then an empty completion page. The client and account UUIDs in `pages.json` must exist in the local database for the valid records to be accepted.

Run `python3 -m unittest discover -s simulator -p 'test_*.py'` from `services/client-management/` to check the source independently. No credentials are stored in this folder, and the listener cannot bind to a non-loopback interface.
