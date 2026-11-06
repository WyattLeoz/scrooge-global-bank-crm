# Feature 6: Ask the Lake

Admins need answers across all clients and cases ("disputes per week", "how long cases take", "who was charged twice") without querying the live service databases or seeing personal data. Every 15 minutes an export task copies the service databases into a de-identified Iceberg lake: identifiers become keyed tokens, rare traits are blanked, and names, contact details and message text never leave Postgres. On the Ask the Lake page an Admin or Root Admin asks in plain English and gets an answer with every SQL query behind it. The whole feature is behind the `enable_lake` switch.

**Why AI.** A Bedrock model (Kimi K3 by default) turns the question into DuckDB SQL through one tool, `run_sql`, reads the results and writes a short answer. Code checks the model at each step: a query must be one read-only `SELECT`, `WITH` or `DESCRIBE`, DuckDB runs over an in-memory copy with no file or network access, results are capped at 50 rows, and a result that lists clients beside their gender, age band or postal sector is refused. Before the Admin sees the answer, every number in it must match a query result; if one does not, the model is sent back once, and a number still unmatched is marked unchecked. Anything shaped like an email, phone number or NRIC is blanked. The non-AI path is plain SQL: people with IAM access can query the same tables in the Athena workgroup, and `python -m lake_exporter query` runs SQL over the lake. The page itself has no answer without the model; when Bedrock fails it shows an error.

## AWS view

![D6 Ask the Lake: AWS components and the numbered steps of the main flow](../diagrams/d6-ask-the-lake.png)

The numbered steps in the picture follow the main flow below, in two parts: steps 1 to 5 are "The lake is exported" and steps 6 to 16 are "An Admin asks and gets a checked answer".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### Main flow, part 1: The lake is exported

```mermaid
%% id: f6-export
sequenceDiagram
  autonumber
  participant Sched as EventBridge Scheduler
  participant Exp as Lake export task (ECS)
  participant DB as Aurora (reader endpoint)
  participant Lake as Lake (S3 Tables, Iceberg)
  participant Agent as Lake agent (ECS)

  Sched-)Exp: start export task (every 15 min)
  Exp->>DB: read exported columns as crm_lake_reader
  DB-->>Exp: changed rows, or whole tables
  Note over Exp: identifiers become HMAC tokens<br>birth date to age band, postal code to sector<br>k-anonymity: traits blanked in groups under 5
  Exp->>Lake: write Iceberg snapshots and export_runs
  Agent->>Lake: load tables after a new export
```

| Step | What happens | Code |
|---|---|---|
| 1 | EventBridge Scheduler runs the export task on Fargate every 15 minutes. The schedule is disabled while dev is paused or stopped, and has no retries: the next run catches up. | `terraform/environments/dev/lake.tf#aws_scheduler_schedule` · `services/lake-exporter/lake_exporter/__main__.py#main` |
| 2 | The task connects to the Aurora reader endpoint (`module.aurora.reader_endpoint`) with TLS `verify-full`, as `crm_lake_reader`, in a read-only transaction. That login is granted only the exported columns in the User Management, Client Management and case service databases. The big tables are read in full once a day and otherwise only for rows changed since the last run, less 10 minutes, which also covers the reader's replica lag. Lake setup, which creates the login, stays on the writer. | `services/lake-exporter/lake_exporter/export.py#read_sources` · `services/lake-exporter/lake_exporter/export.py#connect` · `services/lake-exporter/lake_exporter/export.py#plan` · `services/lake-exporter/lake_exporter/tables.py#grants_sql` |
| 3 | Each database returns its rows. The task then replaces identifiers with HMAC-SHA256 tokens (`LAKE_TOKEN_KEY`, from Secrets Manager), turns a birth date into an age band and a postal code into its two-digit sector, and blanks postal sector, then age band, then gender wherever fewer than 5 clients share the combination. | `services/lake-exporter/lake_exporter/export.py#transform` · `services/lake-exporter/lake_exporter/pseudonym.py#Pseudonymizer` · `services/lake-exporter/lake_exporter/pseudonym.py#withhold_small_groups` |
| 4 | The task writes each table to the S3 Tables bucket through its Iceberg REST endpoint, signed by the task role. A table whose content did not change gets no new snapshot; changed rows are merged by key. One `export_runs` row per table records the run. A Glue federated catalog and an Athena workgroup expose the same tables for ad-hoc SQL. | `services/lake-exporter/lake_exporter/lake.py#write` · `services/lake-exporter/lake_exporter/lake.py#merge` · `services/lake-exporter/lake_exporter/lake.py#record_run` · `terraform/environments/dev/lake.tf#aws_s3tables_table_bucket` · `terraform/environments/dev/lake.tf#aws_glue_catalog` · `terraform/environments/dev/lake.tf#aws_athena_workgroup` |
| 5 | Each lake-agent task checks the `export_runs` snapshot id at most once a minute (the load balancer's health check triggers it every 30 seconds). When it changes, the agent reloads every table into memory as Arrow and rebuilds the data profile it gives the model. | `services/lake-exporter/lake_exporter/server.py#refresh` · `services/lake-exporter/lake_exporter/lake.py#export_marker` · `services/lake-exporter/lake_exporter/lake.py#load_tables` |

### Main flow, part 2: An Admin asks and gets a checked answer

```mermaid
%% id: f6-ask
sequenceDiagram
  autonumber 6
  actor Admin as Admin (browser)
  participant Edge as Edge (CloudFront → ALB)
  participant Agent as Lake agent (ECS)
  participant Bedrock as Bedrock (Kimi K3)
  participant DDB as Lake-agent table (DynamoDB)

  Admin->>Edge: POST /api/v1/lake/ask
  Edge->>Agent: forward /api/v1/lake/*
  Note over Agent: token + authorization check (S0a)<br>Admin or Root Admin only
  Agent->>DDB: put job (running)
  Agent-->>Admin: 202 with jobId
  loop at most 10 model calls
    Agent->>Bedrock: Converse with the run_sql tool
    Bedrock-->>Agent: SQL to run, or the answer
    Note over Agent: run_sql: one read-only SELECT<br>in DuckDB over the in-memory lake copy
  end
  Note over Agent: grounding check: every number<br>must be in a query result
  Agent->>DDB: put job done, remember answer
  Admin->>Edge: GET /api/v1/lake/ask/{job} every 1.5 s
  Edge->>Agent: forward the poll
  Agent->>DDB: get job
  Agent-->>Admin: 200 answer with its SQL
```

| Step | What happens | Code |
|---|---|---|
| 6 | The Ask the Lake page, shown only to Admins and Root Admins, posts the question with `wait: 1` and the ids of up to three earlier answers. | `frontend/src/pages/lake/AskLakePage.tsx#AskLakePage` · `frontend/src/api/lake.ts#ask` · `frontend/src/App.tsx#RequireRole` |
| 7 | CloudFront forwards `/api/v1/lake/*` to the internal load balancer, whose rule sends it to the lake-agent target group (HTTP 8080 or HTTPS 8443). The agent verifies the Cognito token and asks User Management whether this sign-in is an active Admin or Root Admin. | `terraform/environments/dev/lake.tf#aws_lb_listener_rule` · `services/lake-exporter/lake_exporter/server.py#route` · `services/lake-exporter/lake_exporter/server.py#staff` |
| 8 | The agent records a job as running in DynamoDB and starts the answer on a worker thread. | `services/lake-exporter/lake_exporter/server.py#start` · `services/lake-exporter/lake_exporter/state.py#Dynamo` |
| 9 | If the answer is not ready within the wait, the agent replies 202 with the job id. CloudFront gives an origin 30 seconds, so long answers always go this way. | `services/lake-exporter/lake_exporter/server.py#start` · `services/lake-exporter/lake_exporter/server.py#job` |
| 10 | The agent calls Bedrock Converse with the schema, glossary, data profile, similar saved examples and the `run_sql` tool. | `services/lake-exporter/lake_exporter/agent.py#_ask` · `services/lake-exporter/lake_exporter/agent.py#bedrock` |
| 11 | The model replies with SQL to run or with its answer. Each query runs in DuckDB over the in-memory copy, read-only, capped at 50 rows and 20 seconds, and the rows go back to the model. A query may carry a chart hint, kept only if its rows can draw it. | `services/lake-exporter/lake_exporter/agent.py#run_sql` · `services/lake-exporter/lake_exporter/agent.py#engine_from` · `services/lake-exporter/lake_exporter/agent.py#valid_chart` |
| 12 | After the grounding check, the agent stores the result on the job, remembers the answer for 30 days, and caches it if it is clean. | `services/lake-exporter/lake_exporter/grounding.py#ungrounded_numbers` · `services/lake-exporter/lake_exporter/server.py#run_job` · `services/lake-exporter/lake_exporter/server.py#ask` |
| 13 | The page polls the job every 1.5 seconds and gives up after 180 seconds. | `frontend/src/api/lake.ts#POLL_MS` · `frontend/src/api/lake.ts#GIVE_UP_MS` |
| 14 | The poll reaches whichever agent task the load balancer picks, after the same token and authorization check. | `services/lake-exporter/lake_exporter/server.py#route` |
| 15 | That task uses its own finished result if it ran the job, otherwise it reads the job record from DynamoDB. | `services/lake-exporter/lake_exporter/server.py#job` |
| 16 | The page shows the answer, a bar or line chart when the agent chose one, each query's SQL and rows, follow-up questions, the data's export time and the check results. | `frontend/src/pages/lake/AskLakePage.tsx#AskLakePage` · `frontend/src/pages/lake/AnswerChart.tsx#AnswerChart` |

### Related flow: Ask the Lake in detail

```mermaid
%% id: f6-ask-in-detail
sequenceDiagram
  autonumber
  actor Admin as Admin (browser)
  participant Edge as Edge (CloudFront → ALB)
  participant Agent as Lake agent (ECS)
  participant Cognito as Cognito
  participant UM as User Management
  participant DDB as Lake-agent table (DynamoDB)
  participant Duck as DuckDB (in the agent)
  participant Bedrock as Bedrock (Kimi K3)

  Admin->>Edge: POST /api/v1/lake/ask {question, history, wait: 1}
  Edge->>Agent: forward /api/v1/lake/*
  Agent->>Cognito: JWKS and machine token (both cached)
  Agent->>UM: POST /internal/v1/authorization-checks
  UM-->>Agent: granted, role, userId
  alt no token, bad token or session ended
    Agent-->>Admin: 401 Sign in again
  else not an active Admin or Root Admin
    Agent-->>Admin: 403
  else Cognito or User Management unreachable
    Agent-->>Admin: 503, never a sign-out
  end
  Agent->>DDB: put job (running), get history answers given to this asker
  Agent-->>Admin: 202 with jobId after 1 s, job runs on
  Agent->>DDB: get cached answer (question, data version, model)
  Note over Agent: cache hit: answer done, no model call<br>miss: show up to 3 saved tests whose SQL still runs
  loop at most 10 model calls, 150 s deadline
    Agent->>Bedrock: Converse: schema, data profile, examples, run_sql tool
    Bedrock-->>Agent: toolUse run_sql {sql, purpose}
    Agent->>Duck: run_sql
    alt not one SELECT, WITH or DESCRIBE, a DuckDB error,<br>or clients listed with gender, age band or sector
      Duck-->>Agent: refused, error sent back to the model
    else
      Duck-->>Agent: columns and at most 50 rows (20 s limit)
    end
    Agent->>DDB: put job step (progress for the page)
  end
  Bedrock-->>Agent: answer text, no tool use
  Note over Agent: grounding: every number must match a result,<br>a column total, a row sum or the question
  alt a number no query returned, first time
    Agent->>Bedrock: query it or leave it out, write again
    Bedrock-->>Agent: rewritten answer, numbers still unmatched kept as unchecked
  else deadline reached
    Note over Agent: last call told to wrap up, a call still running<br>at the deadline is dropped: ran out of time
  end
  Note over Agent: emails, phone numbers, NRICs blanked as [withheld]
  Agent->>DDB: put job done, remembered, asked, given, count, cache if clean
  Admin->>Agent: GET /api/v1/lake/ask/{job} via Edge, every 1.5 s
  alt done
    Agent-->>Admin: 200 answer, SQL, follow-ups, checks
  else still running
    Agent-->>Admin: 202 with the steps so far
  else expired or stalled 10 min
    Agent-->>Admin: 404 ask again
  end
  Note over Admin: the page gives up after 180 s
```

| Step | What happens | Code |
|---|---|---|
| 1 | The page sends the question, up to three earlier answer ids and `wait: 1`, so it can show progress. The request is marked user-initiated. | `frontend/src/api/lake.ts#ask` · `frontend/src/pages/lake/AskLakePage.tsx#AskLakePage` |
| 2 | CloudFront and the internal load balancer forward `/api/v1/lake/*` to a lake-agent task. | `terraform/environments/dev/lake.tf#aws_lb_listener_rule` · `services/lake-exporter/lake_exporter/server.py#route` |
| 3 | The agent verifies the access token's signature with Cognito's cached JWKS, then its issuer, expiry, `token_use`, `client_id`, `sub`, `origin_jti` and `auth_time`. It gets its own client-credentials token from Cognito, kept until a minute before it expires. | `services/lake-exporter/lake_exporter/server.py#verify` · `services/lake-exporter/lake_exporter/server.py#machine_token` |
| 4 | With its machine token, the agent sends User Management only the session's identifiers, never the user's token. | `services/lake-exporter/lake_exporter/server.py#check` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/AuthorizationCheckController.java#check` |
| 5 | User Management answers with the current decision: granted or not, the role, account status and CRM user id. Nothing is reused between requests, so a disabled or demoted Admin is refused on the next one. | `services/lake-exporter/lake_exporter/server.py#check` |
| 6 | A missing or invalid token, or a `SESSION_` denial, gets 401. | `services/lake-exporter/lake_exporter/server.py#staff` · `services/lake-exporter/lake_exporter/server.py#handle_method` |
| 7 | Any other denial, an inactive account or a role other than `ADMIN` or `ROOT_ADMIN` gets 403. | `services/lake-exporter/lake_exporter/server.py#check` |
| 8 | If Cognito or User Management cannot be reached, the agent answers 503, never a sign-out. A 401 from User Management drops the cached machine token. | `services/lake-exporter/lake_exporter/server.py#check` · `services/lake-exporter/lake_exporter/server.py#machine_token` |
| 9 | The job is stored as running (kept one hour). History ids are looked up among answers given to this asker only, so nobody can feed the agent words it did not say. | `services/lake-exporter/lake_exporter/server.py#start` · `services/lake-exporter/lake_exporter/server.py#earlier` |
| 10 | After one second the page gets 202 and the job keeps running on the task's worker pool (4 threads by default). | `services/lake-exporter/lake_exporter/server.py#start` |
| 11 | Without history, the agent looks for a cached answer keyed by the normalised question, the data version and the model. On a miss, it picks up to three saved tests or golden questions like this one whose SQL still runs on this export. | `services/lake-exporter/lake_exporter/server.py#ask` · `services/lake-exporter/lake_exporter/server.py#examples_for` · `services/lake-exporter/lake_exporter/examples.py#similar` |
| 12 | Each model call carries the rules, schema, glossary, data profile and examples. The model's earlier reasoning is not sent back. Near the 150-second deadline the last call is told to answer from what it has. | `services/lake-exporter/lake_exporter/agent.py#_ask` · `services/lake-exporter/lake_exporter/agent.py#WRAP_UP` |
| 13 | The model asks for one or more `run_sql` calls, each with SQL, a short purpose shown to the Admin and, for a trend or a comparison of a few groups, an optional chart (`bar` or `line`, x, one to three y columns, title). | `services/lake-exporter/lake_exporter/agent.py#TOOLS` |
| 14 | The agent runs the query in its own DuckDB connection: external access off, configuration locked, 1 GB memory and 2 threads. A query already run on this data version comes from the task's SQL cache. | `services/lake-exporter/lake_exporter/agent.py#run_sql` · `services/lake-exporter/lake_exporter/agent.py#engine_from` · `services/lake-exporter/lake_exporter/server.py#sql_cache` |
| 15 | A second statement, anything other than `SELECT`, `WITH` or `DESCRIBE`, a DuckDB error, or a result pairing client tokens with gender, age band or postal sector is refused. The message goes back to the model so it can fix its SQL. | `services/lake-exporter/lake_exporter/agent.py#run_sql` · `services/lake-exporter/lake_exporter/agent.py#profiles_clients` |
| 16 | Otherwise the columns and at most 50 rows go back to the model. A query is interrupted after 20 seconds. A chart hint is kept if its columns exist, its y values are numbers, there are two or more rows and the x column holds no client tokens; the last kept one is the answer's chart. | `services/lake-exporter/lake_exporter/agent.py#run_sql` · `services/lake-exporter/lake_exporter/agent.py#QUERY_SECONDS` · `services/lake-exporter/lake_exporter/agent.py#valid_chart` |
| 17 | Each step is written to the job, so the page shows what the agent is doing. | `services/lake-exporter/lake_exporter/server.py#run_job` |
| 18 | The model answers with text and no tool call. Its "Follow-ups:" line is split off. | `services/lake-exporter/lake_exporter/agent.py#_ask` · `services/lake-exporter/lake_exporter/agent.py#split_follow_ups` |
| 19 | Grounding: each number must be a value a query returned (or that value as a percentage), a column total, a row sum or sum of two, a row count, zero, or a number in the question, SQL or rules. This holds for an answer that ran no query too, so a total the model recalled or made up is caught; a decline that quotes no data passes. The first time a number fails, the model is told to query it or leave it out. | `services/lake-exporter/lake_exporter/grounding.py#ungrounded_numbers` · `services/lake-exporter/lake_exporter/agent.py#RECHECK` |
| 20 | The rewritten answer is checked again. Numbers still unmatched are kept as `unchecked` and shown with the answer, which is then not cached. A call still running at the deadline is dropped and the answer says it ran out of time. After 10 calls the answer says it hit the step limit. Text shaped like an email, Singapore phone number or NRIC is replaced with `[withheld]`. | `services/lake-exporter/lake_exporter/agent.py#_within` · `services/lake-exporter/lake_exporter/agent.py#out_of_time` · `services/lake-exporter/lake_exporter/agent.py#redact` |
| 21 | The agent stores the job as done and remembers the answer, who was given it and when (30 days), and counts the question. It caches the answer for 24 hours only if it had no flags, no unchecked numbers, a working query, no history and no timeout. A metrics-only log line records time and token totals, never the question, SQL or answer. | `services/lake-exporter/lake_exporter/server.py#ask` · `services/lake-exporter/lake_exporter/server.py#run_job` |
| 22 | The page polls the job through the edge. | `frontend/src/api/lake.ts#ask` |
| 23 | A finished job returns the answer with its SQL, rows, any chart, follow-ups, checks and data version. | `services/lake-exporter/lake_exporter/server.py#job` |
| 24 | A running job returns 202 with the steps so far. | `services/lake-exporter/lake_exporter/server.py#job` |
| 25 | A job that expired, or ran on a task that stopped (no progress for 10 minutes), returns 404. A failed job returns its error. | `services/lake-exporter/lake_exporter/server.py#job` |

## Audit actions

The lake's actions reach the central audit trail as source `crm.lake-exporter`, through the same EventBridge rule, queue and Lambda as every service's (S0b), and show on the Admin audit pages. They carry IDs, codes and counts only, never a question, an answer or SQL. The lake agent keeps each event in its state table until EventBridge has taken it and resends any left over every minute, so an answer given is audited even if publishing failed at the time. Auditing never fails the request it records. The lake-agent DynamoDB table still keeps the question text for the Answer reviews page, for 30 days.

| Action | When | Where emitted |
|---|---|---|
| `LAKE_QUESTION_ASKED` | An Admin is given an answer (reason `ANSWERED` or `FROM_CACHE`), or the question failed; `COPY_STOPPED` when the task answering it stopped | `services/lake-exporter/lake_exporter/server.py#ask` · `services/lake-exporter/lake_exporter/audit.py#record` |
| `LAKE_ANSWER_FEEDBACK` | An Admin rates an answer helpful or not | `services/lake-exporter/lake_exporter/server.py#feedback` |
| `LAKE_TEST_SAVED` | "Save as test" keeps an answer as an eval case | `services/lake-exporter/lake_exporter/server.py#save_test` |
| `LAKE_TRIAGED` | A Root Admin triages a reviewed answer | `services/lake-exporter/lake_exporter/server.py#triage` |
| `LAKE_EXPORT_RUN` | Every export run, by the `SYSTEM` actor: tables and rows read and written, seconds taken, or the failure's type | `services/lake-exporter/lake_exporter/export.py#audited_run` |

Answers cover only this deployment's legal entity (`LAKE_LEGAL_ENTITY_ID`, `sg`): the agent filters the tables it loads, and the answer cache is keyed by entity (`services/lake-exporter/lake_exporter/lake.py#for_entity`).

## NFR notes

- **Availability.** Two lake-agent tasks run while dev is started, behind the internal load balancer, with a deployment circuit breaker that rolls back (`terraform/environments/dev/lake.tf#aws_ecs_service`). Jobs, cached answers and history live in DynamoDB, so any task can serve a poll and a restart loses nothing (`services/lake-exporter/lake_exporter/state.py#Dynamo`). If the catalog cannot be reached, a task keeps answering from the data it already loaded (`services/lake-exporter/lake_exporter/server.py#refresh`). A failed or skipped export is caught up by the next run, which reads changes since the last recorded `read_until` (`services/lake-exporter/lake_exporter/export.py#plan`). Bedrock calls retry with backoff, up to 5 attempts (`services/lake-exporter/lake_exporter/agent.py#bedrock`).
- **Security: data minimisation.** The export login is granted only the exported columns, so names, emails, phones, addresses, message bodies, notes and document text cannot leave Postgres. It holds no superuser, replication or RLS-bypass attribute (`services/lake-exporter/lake_exporter/setup.py#ensure_reader`). Tokens are keyed HMACs; the key stays in Secrets Manager (`services/lake-exporter/lake_exporter/pseudonym.py#Pseudonymizer`). They are pseudonyms, not anonymous: anyone with the key and the source databases can re-identify them.
- **Security: access.** Only active Admins and Root Admins, checked live with User Management on every request (`services/lake-exporter/lake_exporter/server.py#check`). The UI guard alone does not authorize. An Admin's answers cover only this deployment's legal entity: the agent filters what it loads by `LAKE_LEGAL_ENTITY_ID` (`services/lake-exporter/lake_exporter/lake.py#for_entity`).
- **Security: model boundaries.** The model can only run read-only SQL over in-memory copies with external access off (`services/lake-exporter/lake_exporter/agent.py#engine_from`). The agent's task role can read the table bucket, call Bedrock and use its own DynamoDB table, nothing else (`terraform/environments/dev/lake.tf#aws_iam_role_policy`). Logs record timings and counts, never questions, SQL or answers (`services/lake-exporter/lake_exporter/server.py#handler`).
- **Security: data residency.** Kimi K3 is called through a global inference profile (`services/lake-exporter/lake_exporter/agent.py#MODEL`), so a request may run outside Asia Pacific. Questions and de-identified results travel with it. `LAKE_AGENT_MODEL=apac.amazon.nova-pro-v1:0` keeps it in the region, less accurately. The judge uses the APAC Nova Pro profile.
- **Consistency.** The lake is up to about 15 minutes behind the services, and every answer carries `dataAsOf`. The cache key includes the data version, so a new export retires cached answers (`services/lake-exporter/lake_exporter/server.py#ask`). Each changed-rows read overlaps the last by 10 minutes so an in-flight write is not missed, and the daily full read removes rows deleted at the source (`services/lake-exporter/lake_exporter/export.py#OVERLAP`). Each write is an Iceberg snapshot, and unchanged tables get none (`services/lake-exporter/lake_exporter/lake.py#write`).
- **Scalability.** The export reads the Aurora reader endpoint (`terraform/modules/aurora/outputs.tf`), so it does not load the writer, in read-only transactions, mostly changed rows through indexed columns. The `clients` table is read in full every run because k-anonymity needs every client. Each agent task holds the whole lake in memory (2 GB task, 1 GB DuckDB limit, 4 worker threads), which suits demo-sized data, not a bank's (`terraform/environments/dev/lake.tf#aws_ecs_task_definition`). Athena queries stop after 1 GB scanned (`terraform/environments/dev/lake.tf#aws_athena_workgroup`). The judge reviews at most 50 answers a night, so its cost has a ceiling (`services/lake-exporter/lake_exporter/online.py#due`).
- **Encryption.** The lake-agent table and log group use the environment's KMS key, with point-in-time recovery on the table (`terraform/environments/dev/lake.tf#aws_dynamodb_table`). The export connects to Aurora with `verify-full` TLS, and the load balancer reaches the agent over HTTPS on 8443 when HTTPS targets are on (`services/lake-exporter/lake_exporter/server.py#tls_context`).
