# Lake Exporter: setup

Run each step from the repository root. Start the frontend in a separate terminal so the later CLI examples still run from the repository root. Bare module paths refer to `services/lake-exporter/`.

## Run everything locally

Docker only. The lake needs nothing else. The agent needs short-lived AWS credentials for Bedrock:

```bash
aws configure export-credentials --profile scrooge-dev --format env-no-export > /tmp/aws.env
```

**1. Build the lake** (about two minutes). This uses a throwaway Postgres with the real migrations and demo data:

```bash
bash services/lake-exporter/local/run.sh
```

The script also runs these checks:

- the exporter login is refused names, message text and writes;
- `verify` asks eight questions of both the databases and the lake: all must match, and no client's name, email, phone, address or id may appear in the lake;
- the smallest group sharing traits is at least 5;
- after a change, only the changed rows are read and merged in, and the lake still matches the databases;
- a forced full read (`LAKE_FULL_REFRESH_HOURS=0`) matches as well.

The lake stays in `services/lake-exporter/.lake-local/`.

**2. Start the agent:**

```bash
docker run --rm -p 8090:8090 --env-file /tmp/aws.env -e AWS_REGION=ap-southeast-1 -e LAKE_AGENT_AUTH=local -e LAKE_STATE_DIR=/tmp/state -v "$PWD/services/lake-exporter/.lake-local":/lake:ro -e LAKE_DIR=/lake crm-lake-exporter:local serve
```

**3. Open the CRM** in mock mode, with the lake page using that real agent. Sign in as the Admin (Alex Lee), then open **Ask the lake**:

```bash
cd frontend && VITE_LAKE_AGENT=live npm run dev
```

Without `VITE_LAKE_AGENT=live`, the page uses canned mock answers. Delete `/tmp/aws.env` when done.

**From the command line:**

```bash
docker run --rm -v "$PWD/services/lake-exporter/.lake-local":/lake -e LAKE_DIR=/lake crm-lake-exporter:local query "SELECT category, status, count(*) FROM cases GROUP BY 1, 2"
docker run --rm --env-file /tmp/aws.env -v "$PWD/services/lake-exporter/.lake-local":/lake -e LAKE_DIR=/lake crm-lake-exporter:local ask "Which agents have the most open cases?"
```

## Configuration

| Variable | Use |
|---|---|
| `LAKE_DB_HOST`, `LAKE_DB_PORT`, `LAKE_DB_USER`, `LAKE_DB_PASSWORD`, `LAKE_DB_SSLMODE` | The read-only exporter login (`require` TLS by default; dev sets `verify-full` against the RDS root certificates in the image). On dev the host is Aurora's reader endpoint |
| `LAKE_TOKEN_KEY` | At least 32 characters; on dev it lives in Secrets Manager. Changing it changes every token |
| `LAKE_FULL_REFRESH_HOURS` | How often the big tables are read whole (24); between those runs only changed rows are read |
| `LAKE_MIN_GROUP` | Fewest clients that may share a gender, age band and postal sector (default 5) |
| `LAKE_DIR` | Local catalog and data folder (default `lake-data`) |
| `LAKE_TABLE_BUCKET_ARN` | Use this S3 Tables bucket, signing requests with the task's AWS role (dev) |
| `LAKE_CATALOG_URI`, `LAKE_CATALOG_WAREHOUSE`, `LAKE_CATALOG_TOKEN` | Or any other Iceberg REST catalog that takes a token |
| `LAKE_READER_SECRET_ARN`, `LAKE_TOKEN_KEY_SECRET_ARN`, `DB_HOST`, `ADMIN_USERNAME`, `ADMIN_PASSWORD` | `setup`: the secrets it fills and the Aurora administrator it uses; `DB_HOST` is the writer endpoint, since setup creates the login |
| `VERIFY_DB_*` | `verify`: a login that can read everything, to look for personal details in the lake |
| `PORT`, `LAKE_AGENT_MODEL`, `LAKE_ASK_WAIT`, `LAKE_AGENT_WORKERS`, `LAKE_STATE_TABLE`, `LAKE_STATE_DIR`, `LAKE_GLOSSARY_FILE`, `LAKE_AGENT_KEEP_REASONING`, `LAKE_ANSWER_SECONDS` | `serve`: port (8090), model, seconds before a job id is returned (20), parallel questions (4), the DynamoDB table for what the agent keeps (or, without one, the local folder), an alternative glossary, and `1` to send the model its earlier reasoning again on later calls; by default it is left out, which halved input tokens (`agent-eval` reads it too), and the seconds within which every answer comes back (150; the page gives up at 180) |
| `EVAL_RUNS`, `EVAL_ONLY`, `EVAL_WORKERS`, `EVAL_EXAMPLES`, `EVAL_REPORT_DIR`, `LAKE_JUDGE_MODEL` | `agent-eval`: runs per case (2), only cases whose key starts with this (e.g. `possible-`), questions asked at once (4), whether cases are shown similar earlier questions (1; `0` for without), and where to save answers; `agent-rubric`: the judge model (Nova Pro) |
| `LAKE_REVIEW_SHARE`, `LAKE_REVIEW_LIMIT`, `LAKE_REVIEW_ALERT`, `LAKE_JUDGE_MODEL` | `judge-online`: share of untroubled answers sampled (0.2), most answers a run (50), pass rate below which it warns (0.7), the judge model (Nova Pro) |
| `TLS_PORT` | `serve`: also listen for HTTPS here (8443 on dev, for the load balancer), with a self-signed EC certificate made at start. Unset locally |
| `LAKE_AGENT_AUTH=local` | Trust the `X-Staff-Role` and `X-Staff-Id` headers instead of Cognito. Local only; never set on dev |
| `USER_MANAGEMENT_URL`, `COGNITO_ISSUER_URI`, `COGNITO_CLIENT_IDS` | `serve` on dev: where to check the caller's role, and which app clients' tokens to accept. Required unless `LAKE_AGENT_AUTH=local` |
| `COGNITO_TOKEN_URI`, `LAKE_MACHINE_CLIENT_ID`, `LAKE_MACHINE_CLIENT_SECRET`, `LAKE_MACHINE_SCOPE` | `serve` on dev: the `lake-agent` machine client the agent asks User Management with (scope defaults to `user-management/authorization.check`). Required unless `LAKE_AGENT_AUTH=local`; dev's secret is the `lake-machine` runtime secret, which Terraform writes |
