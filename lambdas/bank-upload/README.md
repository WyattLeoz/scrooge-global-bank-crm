# Bank upload page

The synthetic bank's upload page: a demo stand-in for how core banking hands the CRM a transaction file, so a person can send one without AWS access. It belongs to the bank, not the CRM, and exists only with `enable_transaction_simulator` ([bank-upload.tf](../../terraform/environments/dev/bank-upload.tf)). It looks like the CRM's sign-in page, under the bank's own name.

A Python 3.13 Lambda behind a public function URL, in the bank VPC's private subnets:

- `GET /` serves the page, `GET /page.js` its script, and `GET /scenarios` the ready-made files. `GET /scenario-file?scenario=&file=` returns one as the bank would send it, for **View** (a table in a dialog) and **Download** (`&download=1`). The page's content security policy allows scripts only from itself, and connections only to itself and the bank-files bucket.
- `POST /send-scenario` with `{"scenario"}` puts one of the repository's [import scenarios](../../services/client-management/demo/transaction-scenarios) into `inbound/`, written for the roster's first demo account with fresh transaction IDs. Fixtures that fail on their format go byte for byte; two-file scenarios go in import order.
- `POST /upload-link` with `{"size", "sha256"}` (1 byte to 1 MB, base64 SHA-256) answers with a presigned `PUT` for a new object `inbound/upload_<UTC time>_<random>.csv`, valid for 5 minutes, with the size, checksum, `text/csv` and `If-None-Match: *` signed in. The browser puts the file straight into the bucket.

Terraform packages the fixtures as base64 under `scenarios/`, since it packages text only. The function reaches S3 only through the bank network's S3 gateway endpoint. Its role may only put `inbound/upload_*` objects and read the roster. The log holds outcomes and object names only, never file contents.

Handler: `bank_upload.handler.handler`. Tests: `python3 -m unittest discover -s tests -v` from this directory; they read the repository's fixtures. The signature test needs `boto3`, which CI installs; without it, that test is skipped.

How to use it is in [the simulator guide](../../docs/services/client-management/transaction-simulator.md#upload-page).
