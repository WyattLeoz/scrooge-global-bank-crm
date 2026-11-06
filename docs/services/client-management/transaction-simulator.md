# External core banking server (simulator)

The synthetic bank lives in `services/client-management/simulator/`. It is for local demonstration, tests and the dev environment, not production banking data or identity assurance. It writes the bank's transaction files, which Client Management imports.

Run `python3 -m unittest discover -s simulator -p 'test_*.py'` from `services/client-management/` to check it. The tests use no network and no AWS.

## File producer

`files.py --once` writes the most recent closed 15-minute window as `inbound/transactions_<yyyy-MM-dd'T'HHmm>.csv`, named by the window's start in UTC, then exits. It also writes up to 8 earlier windows it has not produced yet, so a pause of up to two hours leaves no gap. Each file is CSV v1: the fixed header, one line per transaction, and a `TRAILER,<count>` last line, in UTF-8 with LF line endings and no quoting. An empty roster gives the header and `TRAILER,0`.

- **Rows:** the feed's transactions for the window's thirty 30-second slots (see below), with `SIM-<slot>-<n>` IDs. A window written again is replayed by the importer, not duplicated.
- **Never overwritten:** every write is "create if absent". On S3 that is `put_object` with `IfNoneMatch='*'` and `ChecksumAlgorithm='SHA256'`; a key that already exists (HTTP 412) is left as it is.
- **Ledger:** the importer moves files out of `inbound/`, so the producer also writes `produced/<name>`, holding the file's SHA-256, before each file. A window with a ledger entry is not sent again. If the run fails between the two writes, that window is skipped from then on; the data is synthetic.
- **Output:** the log names keys and counts only, never record values. The exit code is 0 on success, 1 on a failure (roster unavailable, S3 error) and 2 when no destination is set.

Locally, write into a directory instead of S3. `DIR/inbound/` is the layout the importer's directory store reads:

```bash
cd services/client-management
DEMO_ROSTER_FILE=/path/to/roster.json python3 simulator/files.py --once --out-dir /tmp/bank-files
```

In dev, an ECS task on the simulator image runs it every 15 minutes; the image's entry point is `python -u files.py --once`, and the task definition sets the same. It reads `BANK_FILES_BUCKET`, `AWS_REGION` and `DEMO_ROSTER_KEY`, and needs `s3:PutObject` on `inbound/*` and `produced/*` and `s3:GetObject` on the roster object. See [shared dev operations](../../cloud/operations.md#environment-controls).

## Network and permissions in dev

The simulator plays an outside system, so in dev it runs in a network of its own ([bank-network.tf](../../../terraform/environments/dev/bank-network.tf)), not the CRM's:

- **Bank VPC** `10.200.0.0/16`, one public subnet per zone, with its own internet gateway. No peering, route or VPC endpoint joins it to the CRM's VPC, so it cannot reach the CRM's services, Aurora or Valkey. The task gets a public IP while it runs instead of a NAT gateway.
- **Security group** `bank-simulator`: no inbound rules, outbound TCP 443 only (S3, ECR, CloudWatch Logs). The VPC's default group has no rules.
- **Its one link to the CRM** is the bank-files bucket, reached over HTTPS from the internet like any outside sender. The bucket refuses non-HTTPS requests; access is by IAM, not by network.
- **Roles:** the task role may only put `inbound/*` and `produced/*` and read the roster (plus the bucket key). The execution role `bank-file-producer-execution` only pulls the image and writes the log; it is not the CRM's, which can read the CRM's secrets. The schedule may run the task and pass only these two roles.

It still runs on the CRM's ECS cluster and in the same AWS account: the cluster only schedules tasks and gives no network path.

## Upload page

With the simulator on, the bank also has an upload page ([lambdas/bank-upload](../../../lambdas/bank-upload/README.md)), so a person can send a file without AWS access. Its address is the dev output `bank_upload_url`; it has no sign-in.

- **Ready-made scenarios:** the repository's [import scenarios](transaction-scenarios.md), from a successful file to a truncated one, a spreadsheet and a duplicate. The fixtures are written for a local test client, so the bank writes them for the roster's first demo account and gives every transaction a fresh `BANK-<batch>-` ID. Each scenario then shows its intended outcome on dev, and sending one twice is not a duplicate. Files that fail on their format (XML, spreadsheets, zero bytes) are sent byte for byte. A status change and the duplicate are two files, sent in the order they import. Each file has **View**, which shows it in the page as the bank would send it (a CSV as a table), and **Download**. The page links to the client in the CRM.
- **Your own file:** a `.csv` of up to 1 MB in the CSV v1 format above. The page gets a 5-minute upload link from the bank, and the browser puts the file into `inbound/`.

Every file lands as `inbound/upload_<UTC time>_<batch>[_<fixture>]`, only if absent. Within 5 minutes the import takes each as its own run; an Admin sees it under **Import runs**, with every rejected row and its reason.

The function runs in the bank VPC's private subnets (`10.200.10.0/24`, `10.200.11.0/24`), which have no internet route: only an S3 gateway endpoint whose policy reaches the bank-files bucket alone, and a security group allowing HTTPS to it. Its role may only put `inbound/upload_*` objects and read the roster, so neither the page nor an upload link can list, read, overwrite or delete anything else. The bucket's CORS rule lets only the page's address upload from a browser. At most 5 requests run at once.

## Roster and feed

The producer emits transactions only for the accounts in the roster: `{"legalEntityId", "accounts": [{"clientId", "accountId"}]}`, read from the object `DEMO_ROSTER_KEY` (`roster/core-banking-roster.json`) in the `BANK_FILES_BUCKET` bucket, written by `scripts/db/seed_demo.py`, or from the file `DEMO_ROSTER_FILE`. It is an object, not a secret: with about 100 Agents the roster is several hundred KB, past a secret's 64 KB. Until the seed has written it, a run fails and sends nothing; the next run after the seed backfills the windows it missed, up to about 2¼ hours.

`live.py` is deterministic and stateless. One 30-second slot yields 0 to 2 transactions with `bankTransactionId` `SIM-<slot>-<n>`, so a restart or a second run produces the same records.

The HTTP change stream (`server.py`, `pages.json`) was removed with Client Management's JSON importer in the release after the file import.
