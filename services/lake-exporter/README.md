# Lake exporter

Phase 2 of the case management feature. **The lake** is a de-identified copy of every service's data, refreshed every 15 minutes. Questions across all clients ("disputes per week", "how long cases take", "which clients were double charged") can then be answered without touching the live databases.

**Status:**

- **Locally:** done and tested end to end: the lake built from the real migrations and demo data, and checked against them.
- **AWS:** the setup is written and validated offline (Terraform tests, deploy-script tests, CI and CD), but it has not been applied. It stays off on dev until `enable_lake` is ticked; see [Deploying to dev](#deploying-to-dev).

## How it works

```
 user_management ─┐                       ┌─ tokens, not identifiers
 client_management ┼─ read-only login ──► exporter ──► Iceberg tables (S3 Tables on AWS)
 client_request ───┘   (column grants)    └─ no names, contacts or text
```

**Privacy, in layers:**

1. **It can't read what it mustn't.** The exporter logs in as `crm_lake_reader`, which is granted only the columns it exports ([`tables.py`](lake_exporter/tables.py)). Names, emails, phones, addresses, message bodies, notes and document text cannot leave Postgres even by a coding mistake. `local/run.sh` checks the login is refused them.
2. **Identifiers become keyed tokens** (`client_7f3a…`, HMAC-SHA256 with `LAKE_TOKEN_KEY`).
   - The same token appears in every table and run, so a case's client and a transaction's client still join although they come from different databases. Agents get one token across the case service (Cognito subject) and Client Management (CRM user id).
   - Without the key, which stays in AWS, a token cannot be traced back to a person.
3. **Rare traits are withheld (k-anonymity).** A date of birth becomes an age band and a postal code its two-digit sector. A client's postal sector, then age band, then gender is blanked wherever fewer than 5 clients share the combination, and `verify` checks the smallest group. With 20 demo clients this blanks every age band and sector; with thousands of clients most survive.

**Format:**

- The lake is [Apache Iceberg](https://iceberg.apache.org/) tables: a SQLite catalog and folder locally, an **S3 Tables** bucket on AWS.
- A run writes a table only if its content changed, as a new snapshot, so earlier versions stay readable.
- Tables: `agents`, `clients`, `accounts`, `transactions`, `cases`, `case_events`, `case_messages` (when, not what), `case_requirements`, `document_readings` (document type, not content), and `export_runs`.

## Run it locally

Docker only. Build the lake (about two minutes) in a throwaway Postgres with the real migrations and demo data:

```bash
bash services/lake-exporter/local/run.sh
```

The script also runs these checks:

- the exporter login is refused names, message text and writes;
- `verify` asks eight questions of both the databases and the lake: all must match, and no client's name, email, phone, address or id may appear in the lake;
- the smallest group sharing traits is at least 5;
- after a change, only the changed tables are rewritten.

The lake stays in `services/lake-exporter/.lake-local/`. Query it, or run the five hard example questions in [`golden.py`](lake_exporter/golden.py):

```bash
docker run --rm -v "$PWD/services/lake-exporter/.lake-local":/lake -e LAKE_DIR=/lake crm-lake-exporter:local query "SELECT category, status, count(*) FROM cases GROUP BY 1, 2"
docker run --rm -v "$PWD/services/lake-exporter/.lake-local":/lake -e LAKE_DIR=/lake crm-lake-exporter:local golden
```

**Unit tests** (14, no AWS needed):

```bash
cd services/lake-exporter && docker build -q -t crm-lake-exporter:local . && docker run --rm -e PYTHONPATH=/w:/w/tests -v "$PWD":/w -w /w --entrypoint python crm-lake-exporter:local -m unittest discover -s tests
```

## Configuration

| Variable | Use |
|---|---|
| `LAKE_DB_HOST`, `LAKE_DB_PORT`, `LAKE_DB_USER`, `LAKE_DB_PASSWORD`, `LAKE_DB_SSLMODE` | The read-only exporter login (`require` TLS by default) |
| `LAKE_TOKEN_KEY` | At least 32 characters; on dev it lives in Secrets Manager. Changing it changes every token |
| `LAKE_MIN_GROUP` | Fewest clients that may share a gender, age band and postal sector (default 5) |
| `LAKE_DIR` | Local catalog and data folder (default `lake-data`) |
| `LAKE_TABLE_BUCKET_ARN` | Use this S3 Tables bucket, signing requests with the task's AWS role (dev) |
| `LAKE_CATALOG_URI`, `LAKE_CATALOG_WAREHOUSE`, `LAKE_CATALOG_TOKEN` | Or any other Iceberg REST catalog that takes a token |
| `LAKE_READER_SECRET_ARN`, `LAKE_TOKEN_KEY_SECRET_ARN`, `DB_HOST`, `ADMIN_USERNAME`, `ADMIN_PASSWORD` | `setup`: the secrets it fills and the Aurora administrator it uses |
| `VERIFY_DB_*` | `verify`: a login that can read everything, to look for personal details in the lake |


## Deploying to dev

Everything is in [`terraform/environments/dev/lake.tf`](../../terraform/environments/dev/lake.tf) and created only when `enable_lake` is on:

- **S3 Tables bucket** `scrooge-crm-dev-lake` (namespace `crm`), deleted with the environment.
- **Setup task**, run by the delivery runner after migrations on start, deploy and resume. It creates the read-only login, its grants and the token key (`scrooge-crm-dev/lake/*` secrets). If it fails, the deploy carries on with a warning.
- **Export task** every 15 minutes (EventBridge Scheduler). It is off while dev is paused (no NAT) and until a start or deploy has finished.
- **Athena**: workgroup `scrooge-crm-dev-lake` (stops any query over 1 GB) and the account's `s3tablescatalog`, so the lake is also queryable as `"s3tablescatalog/scrooge-crm-dev-lake"."crm"."cases"`.

Steps:

1. **Dev Environment**, target `foundation`, operation `apply`. This creates the `scrooge-crm/lake-exporter` image repository; Until then CD skips the lake image without stopping the CRM's deploy.
2. Merge to main, so CD builds, scans and publishes the image.
3. **Dev Environment**, target `dev`, operation `apply`, with **`enable_lake`** ticked.
4. The first export runs within 15 minutes of the apply finishing. Query it in Athena, as above.

Things only a real apply can prove:

- that the account may create the `s3tablescatalog` Glue catalog;
- that the Terraform role may use S3 Tables, Scheduler and Glue;
- that PyIceberg's writes to S3 Tables work as they do to the local catalog.

## Not done

- **Every table is re-read on each export.** That takes seconds at demo scale; at bank scale, transactions would be read by watermark or change data capture.
- **Drafts and judge scores** from Draft reply are not in the lake, because the case service does not store drafts.
