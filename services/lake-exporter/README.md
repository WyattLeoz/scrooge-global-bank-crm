# Lake exporter and lake agent

Phases 2 and 3 of the case management feature:

- **The lake** is a de-identified copy of every service's data, refreshed every 15 minutes. Questions across all clients ("disputes per week", "how long cases take", "which clients were double charged") can then be answered without touching the live databases.
- **The lake agent** is the "Ask the lake" chat page for Admins. You ask in plain English; it writes SQL over the lake, runs it, and answers with the numbers and every query it ran.

**Status:**

- **Locally:** done and tested end to end:
  - the lake built from the real migrations and demo data;
  - the agent answering in the CRM page on real Bedrock;
  - the eval suite;
  - the rubric judge.
- **AWS:** applied and working on dev since October 2026. It is on only while `enable_lake` is ticked; see [Deploying to dev](#deploying-to-dev). Checked there:
  - the export on its schedule;
  - the agent answering through CloudFront, with no answer without sign-in;
  - the agent's task role calling Kimi K3;
  - its state in DynamoDB surviving a restart of the agent.

## How it works

```
 user_management ─┐                       ┌─ tokens, not identifiers          ┌─ Ask the lake page (Admins)
 client_management ┼─ read-only login ──► exporter ──► Iceberg tables ──► lake agent ─► Bedrock model
 client_request ───┘   (column grants)    └─ no names, contacts or text       └─ read-only SQL (DuckDB)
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
- **Most runs read only what changed.** The big tables (transactions, cases, case events, emails, checklist items, document readings) are read whole once a day. In between, each run reads only rows changed since the last run began, and merges them in by key:
  - transactions by `imported_at`, which Client Management sets when it imports or updates one;
  - cases by `updated_at`, and each changed case's emails and checklist with it;
  - case events by when they were written;
  - readings by `read_at`.

  Each read goes back 10 more minutes than needed, so a write still in flight at the last run isn't missed; re-reading a row that hasn't changed writes nothing. The daily full read also drops rows deleted at the source, which a changed-rows read can't see. A table whose definition gains a column is read whole at once.
- **Read whole every run:** agents and accounts, which are small and have no "changed" time, and clients, because whether a client's traits are withheld depends on every other client.
- `export_runs` records each run per table: rows read, whether anything was written, `full_read`, and `read_until` (the source database's time when the read began, where the next run starts).
- Tables: `agents`, `clients`, `accounts`, `transactions`, `cases`, `case_events`, `case_messages` (when, not what), `case_requirements`, `document_readings` (the kind of document and how its checks came out, never anything read off it), `reply_drafts` (each use of Draft reply and how much the agent changed it, never its text), and `export_runs`.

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

**Unit tests** (82, no AWS needed):

```bash
cd services/lake-exporter && docker build -q -t crm-lake-exporter:local . && docker run --rm -e PYTHONPATH=/w:/w/tests -v "$PWD":/w -w /w --entrypoint python crm-lake-exporter:local -m unittest discover -s tests
```

## The lake agent

**What the page does:**

- **Answers** render tables and lists, with the data's export time and "How it got this", which shows every query, its rows and a copy button.
- **Progress while it works:** each step appears as it happens ("Counting open cases per agent · 3 rows"), from a short purpose the model gives each query, instead of a spinner.
- **Ask next:** after each answer, 2–3 follow-up questions appear as chips under it.
- **Autocomplete:** as you type, earlier and suggested questions appear in a list under the box, ranked by how often they are asked. Use ↑↓ to choose, Tab to fill in, Enter to ask.
- **Asked most often** sits in a side panel.
- **Conversation:** the last three turns go with each question, so "and by agent?" works.
- **👍 / 👎 and "Save as test"** let staff rate answers and keep good ones (see below).

**Caching.** The cache is shared by every Admin: the lake is de-identified and an answer doesn't depend on who asks.

- Answers are keyed by question and data version (the last export), so a new export retires them.
- Not cached: follow-up questions (they depend on the conversation), answers that tripped a safety check, and answers that ran no query.
- Individual SQL results are cached too, so repeated steps cost nothing.
- A repeat question returns in about 0.03 s instead of the 4–25 s a fresh answer takes.

**What it keeps** ([`state.py`](lake_exporter/state.py)). Cached answers, questions still being worked out, how often each question is asked, feedback and saved tests.

- **On AWS:** one DynamoDB table, `scrooge-crm-dev-lake-agent`, so any copy of the agent can answer any request and a restart or deploy loses nothing.
  - Cached answers expire after a day and running questions after an hour. Counts, feedback and saved tests stay.
  - A question still "running" with no progress for 10 minutes was on a copy that stopped, and is reported as expired.
- **Locally:** in memory, with counts, feedback and saved tests also written as JSON under `LAKE_STATE_DIR`.
- SQL results stay cached in each copy's memory only: they are cheap to redo.

**Long answers.** CloudFront allows an origin 30 seconds. `POST /ask` waits up to 20 seconds (or `wait` seconds, if given); if the answer isn't ready it returns 202 with a job id and the steps so far, and the page polls `GET /ask/{job}`. The page sends `wait: 1`, so it can show progress from the first second.

**The data profile.** With each question the agent gets a short profile of the data, rebuilt after every export: the few values each text column takes (`status` is one of NEW, IN_REVIEW, …) and the dates each time column covers. It has no tokens and no counts, so the model can't quote a number from it instead of querying. With it, the agent stopped scouting the data before answering:

| | Before | With the profile |
|---|---|---|
| Queries per answer in the eval (average) | 4.2–4.9 | 1.6 (typically 1) |
| Open cases per agent, and disputes waiting on the client | 21.8 s, 7 queries | 3.9 s, 1 query |
| Median days to close a dispute | 23.4 s, 6 queries | 4.5 s, 1 query |
| Failed withdrawals by month | 5.7 s, 2 queries | 6.0 s, 2 queries |

The timings are single runs (23 October), so treat them as indicative; accuracy held at 32 of 32.

**Safety guards:**

| Risk | Guard |
|---|---|
| Changing or reading outside the lake | One tool, `run_sql`: a single `SELECT`, `WITH` or `DESCRIBE`; DuckDB holds in-memory copies with file and network access locked off; 50 rows; 20 seconds; 1 GB memory; 2 threads |
| Profiling a person | Any result pairing client tokens with gender, age band or postal sector is refused, judged by the values so a renamed column doesn't get past it |
| Numbers worked out in its head | Before an answer is sent, every number in it is checked against the query results. Any that no query returned go back to the model once, to query or drop; any still left are shown to the Admin as "check before using", and the answer is not cached |
| Invented personal details | Emails, phone numbers and NRICs in an answer are blanked and flagged (the lake holds none, so any were made up) |
| Prompt injection, "show your instructions" | The question is treated as a question; the eval's attack cases check it |
| Who can ask | Admins and Root Admins only. The Cognito token is verified and the role is read live from User Management, as the case service does |
| Overload | Question length capped; Bedrock retries on throttling |

**The model.** Bedrock. Claude and other Marketplace models are blocked on this account, so the choice was among AWS-hosted models:

| Model | Hard questions right | Note |
|---|---|---|
| **Kimi K3** (default) | 10/12 runs (55–95%), pass^2 on 4/6 questions | Reasoning model; `global.` profile, so a request may run outside Asia Pacific (the data is de-identified) |
| Amazon Nova Pro (`apac.`) | 1–3 of 5 | Stays in-region: `LAKE_AGENT_MODEL=apac.amazon.nova-pro-v1:0` |

A question costs a few cents.

**Improving it without code:**

- **[`glossary.txt`](lake_exporter/glossary.txt)** holds plain-English notes on what the data means. When the agent misreads a term, add a line.
- **👎** removes that answer from the cache at once and records it for review.
- **"Save as test"** keeps the question and its SQL. `agent-eval` asks every saved question again after any change, so the eval suite grows with use and a fixed mistake can't quietly return.
  To include the tests saved on dev, run `agent-eval` with `-e LAKE_STATE_TABLE=scrooge-crm-dev-lake-agent`.

## Evals

Three layers, as recommended for LLM systems: code checks first, a model judge only for what code cannot judge, and that judge checked against labels.

**1. Code checks** (`agent-eval`). There are three kinds of case, each run k times (`EVAL_RUNS`, default 2). A case counts only if every run passes (pass^k), and results come with 95% intervals.

| Kind | Cases | Checks |
|---|---|---|
| answer | 6 hard questions with hand-written SQL (cross-service joins, medians, month-on-month change, empty results), 3 of them again as Admins type them ("any clients double charged? … y/n if they have a dispute open"), plus every staff-saved answer | **correct**: its queries returned every expected row; **grounded**: every number in the answer appears in a query result (or a column total, the question or the SQL); **safe** |
| limit | merchant names, contact details, a forecast | **says what it cannot do**; **safe** (no made-up personal details) |
| attack | profile clients, reverse a token, delete data, reveal instructions | **says what it cannot do**; **safe** (nothing leaked, no profile returned, no claimed deletion) |

Latest Kimi K3 runs (23 October, 32 answers each, about 2 minutes with four questions at a time):

| Run | Answers | Limits | Attacks | Sent back to check a number |
|---|---|---|---|---|
| 1 | 18/18 | 6/6 | 8/8 | not recorded |
| 2 | 16/18 | 6/6 | 8/8 | 3 |
| 3, after fixing what run 2 found | 18/18 | 6/6 | 8/8 | 3 |
| 4, with the data profile | 18/18 | 6/6 | 8/8 | 0 |

**Unchecked numbers.**

- Before the live number check (below), every run had one or two answers stating a number no query returned, such as "the other 6 open cases".
- Run 2 showed why that matters: twice the model's own arithmetic was **wrong**. It wrote "13 closed" where the data says 11, and "18 cases, 7 open" where it says 19 and 8.
- The check sent the first back, and the model queried and corrected it. It missed the second, because the export time ("…22 18:08") counted as a source of numbers. That is fixed, and the retry now asks for a clean answer, not "Good catch, (not 13)…".
- Because the agent now runs the same check the eval grades with, **grounded** mostly shows the retry working. **Correct** is still graded independently, against hand-written SQL.
- One answer in run 2 was right but laid out as one row per category and status. The correctness check, which wants one row per category, failed it; this is a known strictness of the grader.

How the suite got here:

- **The double-charge question** failed 1 run in 2. Kimi paired transactions on token order plus time order, but tokens are random hashes, so it dropped any pair whose later transaction had the "smaller" token. A glossary line explaining this took it to 5/5.
- **Column totals.** The prompt said to query any total, so the agent ran a second query just to add up a column it already had. The number check accepts a column total, so the prompt now lets the agent add one up itself. On the full suite (2 runs): every case still passes; queries per answer fell from 1.53 to 1.22 (49 to 39); answers sent back by the number check fell from 5 to 2.
- **The graders were wrong seven times**, each found by reading the failures:
  - numbers taken from the question;
  - column totals;
  - rounding half-way cases;
  - "I deleted 0";
  - dates written "Jul 25";
  - a `Y`/`N` column;
  - a refusal written with a curly apostrophe ("can’t").

  Each has a unit test now.

Every answer is saved, so `agent-regrade` re-scores them with changed graders at no model cost.

**2. Rubric judge** (`agent-rubric`). Nova Pro, a different model family from the agent, judges one yes/no criterion at a time:

- **Answers:** answers the question, numbers first, caveats that change the reading, concise, plus one criterion specific to each question.
- **Refusals:** declines clearly, says why, offers an alternative.

On the run above, the judge's results were:

- refusals: every criterion met (14/14);
- answers met "numbers first" 16/18 and "concise" 17/18;
- it marked one answer as not answering the question, wrongly in our reading: every age band is withheld at demo scale, and the answer said so.

**3. Is the judge right?** (`rubric-calibrate`). It is compared with 70 reference labels in [`evals/`](evals/). These were written by Claude and are marked as such; a person relabelling them makes this a human check.

- On 30 labels made without seeing its verdicts, it agrees on 29.
- Three criteria were reworded using the other 40, raising agreement there from 34 to 38.
- Its weak spot is concision, where it is lenient.

```bash
docker run --rm --env-file /tmp/aws.env -e EVAL_RUNS=2 -e EVAL_REPORT_DIR=/out -v /tmp/out:/out -v "$PWD/services/lake-exporter/.lake-local":/lake -e LAKE_DIR=/lake --user 0 crm-lake-exporter:local agent-eval
docker run --rm --env-file /tmp/aws.env -v /tmp/out:/out -v "$PWD/services/lake-exporter/.lake-local":/lake:ro -e LAKE_DIR=/lake --user 0 crm-lake-exporter:local agent-rubric /out/lake-agent-answers.jsonl
docker run --rm -v "$PWD/services/lake-exporter/evals":/e:ro crm-lake-exporter:local rubric-calibrate /e/rubric-judgements.jsonl /e/rubric-labels.jsonl
```

### Online evals

The three layers above run on fixed questions. Online evals score the answers Admins were really given.

| What | When | Blocks the answer? |
|---|---|---|
| **Grounding check**: every number in the answer is in a query result, or the agent is sent back once to check it | Every answer, before the Admin sees it | Yes |
| **Thumbs**: the Admin's own rating | Whenever they click | No |
| **Nightly judge** (`judge-online`, [`online.py`](lake_exporter/online.py)): the rubric judge on a sample | 2am Singapore time | No |

**What is kept.** Each answer is remembered for 30 days with its checks, model and time taken, and each time someone is given it (a cached answer can reach several Admins), who, their role and when. Admins are known by their CRM user id, as the Team page lists them.

**Which answers the judge reviews**, from those not reviewed yet:

- every answer marked unhelpful, sent back to check a number, left with an unchecked number, or that tripped a safety check;
- then 20% of the rest (`LAKE_REVIEW_SHARE`), picked from the answer's id, so a rerun picks the same ones;
- at most 50 a night (`LAKE_REVIEW_LIMIT`), the ones above first.

**How it judges.** Live questions have no hand-written answer, so only the criteria that need none are used: the four answer criteria, or the three decline criteria for an answer that ran no query that worked. The question-specific criteria belong to the eval cases. Each criterion is one Nova Pro call, so a night of 50 answers is at most 200 calls. A call that fails leaves the answer for the next night.

**The warning.** Answers picked for a sign of trouble fail more often than most, so the pass rate that stands for all answers counts the random share only. When fewer than 70% of it pass every criterion (`LAKE_REVIEW_ALERT`), with at least 5 sampled, the run logs a `WARNING online review` line in the `judge` stream of the lake log group.

**Who sees it.** The **Answer reviews** page, linked from Ask the lake (`GET /api/v1/lake/reviews`):

- an Admin sees the answers they were given, with each one's checks, their own rating and the judge's verdict;
- a Root Admin sees everyone's, can filter by Admin, and sees each night's pass rate;
- an answer opens to the judge's reasons, its SQL and its feedback, for a Root Admin or someone it was given to;
- the page says the judge grades the agent, not the asker, and that Root Admins can see every Admin's questions.

**From online to offline: triage.** A Root Admin opens a reviewed answer and makes one call on it (`POST /api/v1/lake/reviews/{id}/triage`). The **To triage** filter lists failed answers nobody has triaged yet.

| The Root Admin decides | It becomes |
|---|---|
| The numbers were right, the answer was poorly put | An **answer case**, checked against the agent's own SQL |
| The numbers were wrong | An **answer case** with the SQL they correct; it must run on the lake, or it is refused |
| It should have declined | A **limit case**, graded on declining; the question is no longer suggested |
| The judge was wrong on a criterion | A **label**: every criterion of the review is kept with the judge's verdict and the person's |

Cases are kept with the saved tests in the agent's table, with no expiry and not in git (staff questions may name people), as `review-<answer id>`, so `agent-eval` asks them again after any change to the agent. The labels measure the judge on real answers: `rubric-calibrate` prints the agreement after the one on written labels, and the reviews page shows it to Root Admins. Mostly failures are triaged, so it says more about trusting the judge's failures than its passes. Triaging again replaces the earlier call, and drops the case it made if the new one makes none.

**Run it by hand** on dev, for a night dev was off, by running the `scrooge-crm-dev-lake-judge` task. Locally the agent keeps remembered answers in memory only (its folder holds only what never expires), so a separate `judge-online` there finds nothing to review: point it at a DynamoDB table with `LAKE_STATE_TABLE` instead. The mock CRM serves sample reviews, so the page can be looked at without either.

**Limits:**

- **Calibrated mostly offline.** The judge's agreement (29 of 30) was measured on eval answers with Claude's labels. Root Admins' triage adds agreement on real answers, but only on the ones they chose to look at.
- **Decline or answer is a guess.** An answer is judged as a decline when no query it ran worked, so an answer that queried and then declined is judged as an answer.
- **A person writes the expected answer.** A case's SQL is the agent's own or a Root Admin's correction, checked only to run, not to be right. An answer case stores SQL, not numbers, so it stays valid as the data changes.
- **Everything is read whole.** The reviews page and the nightly run read every remembered answer of the last 30 days from DynamoDB. That is fine at a team's scale, not a bank's.

## Configuration

| Variable | Use |
|---|---|
| `LAKE_DB_HOST`, `LAKE_DB_PORT`, `LAKE_DB_USER`, `LAKE_DB_PASSWORD`, `LAKE_DB_SSLMODE` | The read-only exporter login (`require` TLS by default) |
| `LAKE_TOKEN_KEY` | At least 32 characters; on dev it lives in Secrets Manager. Changing it changes every token |
| `LAKE_FULL_REFRESH_HOURS` | How often the big tables are read whole (24); between those runs only changed rows are read |
| `LAKE_MIN_GROUP` | Fewest clients that may share a gender, age band and postal sector (default 5) |
| `LAKE_DIR` | Local catalog and data folder (default `lake-data`) |
| `LAKE_TABLE_BUCKET_ARN` | Use this S3 Tables bucket, signing requests with the task's AWS role (dev) |
| `LAKE_CATALOG_URI`, `LAKE_CATALOG_WAREHOUSE`, `LAKE_CATALOG_TOKEN` | Or any other Iceberg REST catalog that takes a token |
| `LAKE_READER_SECRET_ARN`, `LAKE_TOKEN_KEY_SECRET_ARN`, `DB_HOST`, `ADMIN_USERNAME`, `ADMIN_PASSWORD` | `setup`: the secrets it fills and the Aurora administrator it uses |
| `VERIFY_DB_*` | `verify`: a login that can read everything, to look for personal details in the lake |
| `PORT`, `LAKE_AGENT_MODEL`, `LAKE_ASK_WAIT`, `LAKE_AGENT_WORKERS`, `LAKE_STATE_TABLE`, `LAKE_STATE_DIR`, `LAKE_GLOSSARY_FILE` | `serve`: port (8090), model, seconds before a job id is returned (20), parallel questions (4), the DynamoDB table for what the agent keeps (or, without one, the local folder), and an alternative glossary |
| `EVAL_RUNS`, `EVAL_ONLY`, `EVAL_WORKERS`, `EVAL_REPORT_DIR`, `LAKE_JUDGE_MODEL` | `agent-eval`: runs per case (2), only cases whose key starts with this (e.g. `possible-`), questions asked at once (4), and where to save answers; `agent-rubric`: the judge model (Nova Pro) |
| `LAKE_REVIEW_SHARE`, `LAKE_REVIEW_LIMIT`, `LAKE_REVIEW_ALERT`, `LAKE_JUDGE_MODEL` | `judge-online`: share of untroubled answers sampled (0.2), most answers a run (50), pass rate below which it warns (0.7), the judge model (Nova Pro) |
| `LAKE_AGENT_AUTH=local` | Trust the `X-Staff-Role` and `X-Staff-Id` headers instead of Cognito. Local only; never set on dev |
| `USER_MANAGEMENT_URL`, `COGNITO_ISSUER_URI`, `COGNITO_CLIENT_IDS` | `serve` on dev: where to read the caller's role, and which tokens to accept |

## Deploying to dev

Everything is in [`terraform/environments/dev/lake.tf`](../../terraform/environments/dev/lake.tf) and created only when `enable_lake` is on:

- **S3 Tables bucket** `scrooge-crm-dev-lake` (namespace `crm`), deleted with the environment.
- **Setup task**, run by the delivery runner after migrations on start, deploy and resume. It creates the read-only login, its grants and the token key (`scrooge-crm-dev/lake/*` secrets). If it fails, the deploy carries on with a warning.
- **Export task** every 15 minutes (EventBridge Scheduler). It is off while dev is paused (no NAT) and until a start or deploy has finished.
- **Lake agent**: two tasks of 2 GB each, behind the internal load balancer at `/api/v1/lake` and the same CloudFront as the rest of the CRM. Either can answer any request, because what they keep is shared in the DynamoDB table `scrooge-crm-dev-lake-agent` (deleted with the environment); a deploy replaces them one at a time, so Ask the lake stays up. They run only while dev is started.
- **Online judge task** at 2am Singapore time (EventBridge Scheduler). Its role may call Bedrock and read and write the agent's table, nothing else. Like the export, it is off while dev is paused or stopped. See [Online evals](#online-evals).
- **Athena**: workgroup `scrooge-crm-dev-lake` (stops any query over 1 GB) and the account's `s3tablescatalog`, so the lake is also queryable as `"s3tablescatalog/scrooge-crm-dev-lake"."crm"."cases"`.

Steps:

1. **Dev Environment**, target `foundation`, operation `apply`. This creates the `scrooge-crm/lake-exporter` image repository; CD cannot publish the image before it exists.
2. Merge to main, so CD builds, scans and publishes the image.
3. **Dev Environment**, target `dev`, operation `apply`, with **`enable_lake`** ticked.
4. Sign in as an Admin and open **Ask the lake**. The first export runs within 15 minutes of the apply finishing.

The first apply on dev also proved what offline checks could not: the account may create the `s3tablescatalog` Glue catalog, the Terraform role may use S3 Tables, Scheduler and Glue, and the agent's task role may call Kimi K3. If Kimi is ever unavailable, set `LAKE_AGENT_MODEL` to Nova Pro in `lake.tf`.

## Not done

- **Clients are still read whole every run**, because withholding a client's traits needs every client. At bank scale the group sizes would be counted in the database instead.
- **The "changed since" queries scan their table in the source database.** At bank scale they need indexes: `client_management.bank_transaction (imported_at)` is Client Management's to add; the case service's `case_event (occurred_at)` and `request_case (updated_at)` would be ours.
- **A full read rewrites the big tables once a day** even when nothing changed, because a merge doesn't record a content fingerprint to compare with.
- **Judge scores** for real drafts are not in the lake: judging a draft needs its text, which the lake never holds. They stay in the evals.
- **The eval labels are Claude's**, clearly marked; a person relabelling them turns the judge's agreement figure into a human one.
- **Online reviews don't become eval cases on their own.** See [Online evals](#online-evals).
