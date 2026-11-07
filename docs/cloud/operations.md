# Cloud operations

Use GitHub Actions **Infrastructure Operations** for manual controls. Select the intended revision: dev supports `main` and `test/terraform-test`; foundation/security mutations require `main`.

## Environment controls

| Task | Target | Operation | Result |
| --- | --- | --- | --- |
| Preview changes | `dev` | `plan` | Terraform plan only. |
| Start, change settings or recover | `dev` | `apply` | Provision, migrate and deploy the selected revision. |
| Pause | `dev` | `pause` | Stop services and remove idle infrastructure such as NAT/cache; retain accounts and database data. |
| Resume | `dev` | `resume` | Deploy the latest successfully published release for the branch, keeping saved settings and data. |
| Preview teardown | `dev` | `destroy-plan` | Show what destruction would remove. |
| Destroy | `dev` | `destroy` | Remove disposable infrastructure/data; requires `destroy-dev`. |

Review Plan before an approved Apply, and Destroy Plan before an approved Destroy. Pause requires a running environment; Resume requires a paused one. Successful startup/resume logs **Ready:** and the application URL.

Change optional integrations through **dev > apply** with the intended inputs. CD and Resume keep those choices. Available switches do not establish feature acceptance.

## Deploy updates

Merging to `main` triggers **Build & Deploy**. `test/terraform-test` is also supported; first pass CI for that revision. A push that changes only `docs/` or Markdown files starts no deploy.

- **Running:** publish artifacts and deploy automatically.
- **Paused or absent:** publish artifacts without starting dev. Use Resume for paused dev or Apply for first startup.
- **Versioning:** applications, migrations, database-tools, simulator and frontend have independent revisions. Unchanged published artifacts are reused. Shared build-tool/workflow changes can rebuild all images.
- **Scanning:** Trivy, Semgrep and Checkov run in CI only; see [security scanning](../conventions/development-workflow.md#ci-and-delivery). CD builds separate release images without repeating the scan. The ZAP baseline against dev is a manual workflow.

CD records `releases/<branch>/latest.json` in the frontend artifact bucket after required artifacts are available. Failed builds leave the previous publication selected; older reruns cannot replace a newer one.

Resume checks the selected images/frontend, runs migrations before starting services, and publishes the frontend. If no manifest exists yet, it reports that it is using the saved release. Missing/expired artifacts or invalid manifests stop Resume; restore the artifacts through CD before retrying.

Ordinary deployments preserve autoscaled capacity. Apply and Resume restore configured minimum counts. Frontend publication refreshes runtime configuration and invalidates CloudFront paths.

## Database tasks

Migrations run as one-off ECS tasks with separate service-owned credentials, before application rollout. Each service has its own database, so every service's migration task starts at once and the runner waits for all of them; if any fails, the deploy stops after all have finished. The demo seed and the lake login setup then run together, still before the rollout. Start's provisioning task and the root bootstrap each run on their own, in their usual places. Keep SQL with its service and follow the [migration compatibility rules](../conventions/database-migrations.md).

Full Apply provisions databases/roles; ordinary CD does not. Deploy and Resume therefore refuse a saved release from before Engagement & Outreach until a full Apply has provisioned its database. A failed migration blocks rollout: inspect its CloudWatch task log before retrying. Importer passwords are retained across startup.

Every Deploy and Resume first runs the **runtime-keys** task (log group `/ecs/scrooge-crm-dev/database-tools`, stream prefix `runtime-keys/`). It makes any random runtime key that has no value yet, such as `runtime/client-nric-index`, the key Client Management uses to find a client by NRIC, and never changes a key that already has one. Start makes the same keys during provisioning. A failed runtime-keys task stops the deployment before migrations, because services that read a missing key cannot start.

Demo seeding skips existing data. Seed/lake-setup failures warn and retry on later deploy/resume; those features may remain unavailable meanwhile. The seed gives each demo client a synthetic NRIC, encrypted with `runtime/client-crypto` and indexed with `runtime/client-nric-index` as Client Management does. With the simulator on, it also writes the roster of demo accounts to `roster/core-banking-roster.json` in the bank-files bucket; the bank file producer reads it on each run, so nothing is restarted.

The seed task also gives the transaction import task its `crm_client_importer` login, stored in `runtime/transaction-import-db`. Until the first seed, import runs fail to start; read their log group `/ecs/scrooge-crm-dev/transaction-import`.

## Bank transaction files

Transactions reach Client Management as files in the bucket `scrooge-crm-dev-<account>-bank-files` ([bank-files.tf](../../terraform/environments/dev/bank-files.tf)), and it imports each file as its own import run. The bucket and the import are always part of dev. `enable_transaction_simulator` only adds the synthetic bank, which drops a new file for the demo accounts every 15 minutes. Both run as scheduled ECS tasks, disabled while dev is paused or still starting:

| Task | Schedule | Log group (stream prefix) |
| --- | --- | --- |
| Bank file producer (`files.py --once` on the simulator image), with the simulator only | a minute after each 15-minute window closes (UTC) | `/ecs/scrooge-crm-dev/core-banking-simulator` (`files/`) |
| Transaction import | every 5 minutes | `/ecs/scrooge-crm-dev/transaction-import` (`import/`) |

If a schedule cannot start its task (no Fargate capacity, a throttle, an image that will not pull), EventBridge Scheduler retries twice, within 4 minutes for the import and 10 for the producer, then puts a message naming the schedule and the error on `scrooge-crm-dev-schedule-dlq`, and the alarm `scrooge-crm-dev-schedule-dead-letter` fires. The lake export and judge schedules use the same queue. A run that started and then failed is not retried; it shows in the task's log group, and the next run picks up its work.

The demo seed delivers its six months of history the same way. For each Agent with demo clients that have no imported history yet, it puts one file, `inbound/demo-history_<agent>_<yyyy-MM-dd>.csv`, with the Agent's last 12 hex digits and the UTC date. The next import run, within 5 minutes, moves it through `processing/` to `processed/`, and it appears on the **Import runs** page. The seed does not upload again while a history file waits in `inbound/` or `processing/`. A seed run without `BANK_FILES_BUCKET` is a configuration error and fails.

| Prefix | Holds | Kept |
| --- | --- | --- |
| `inbound/` | Files waiting to be imported, such as `transactions_2026-11-02T0900.csv` or the seed's `demo-history_1a2b3c4d5e6f_2026-11-02.csv` | Until imported |
| `processing/<runId>/` | The file a run has claimed. A file left here after a crash goes back to `inbound/` on the next run. | Until the run ends |
| `processed/<yyyy>/<MM>/<dd>/` | Imported files, and skipped duplicates with their `<name>.result.json` | 30 days |
| `failed/<yyyy>/<MM>/<dd>/` | Files that failed, each with a `<name>.result.json` giving the run ID, status, reason and counts | 30 days |
| `produced/` | The producer's markers of windows it has sent, so it never sends one twice | 2 days |

The bucket is private, encrypted with the dev KMS key and HTTPS-only. The producer may only write to `inbound/` and `produced/` and read the roster object; the seed may only write `inbound/demo-history_*` and the roster object, and list that prefix and `processing/`; the importer lists and reads `inbound/` and `processing/` and moves files between the prefixes. Traffic to S3 goes through the VPC's S3 gateway endpoint; pulling images and logging go through the NAT gateway.

To import a file by hand, for example one of the scenario files in `services/client-management/demo/transaction-scenarios/`, copy it into `inbound/` and the next run picks it up, within 5 minutes. Name it `transactions_<yyyy-MM-dd'T'HHmm>.csv` with a time the bank has not used, such as a past date; any other name is recorded as an unsupported format, and a name already imported with different content fails as reused:

```bash
bucket="scrooge-crm-dev-$(aws sts get-caller-identity --query Account --output text)-bank-files"
aws s3 cp 02-partially-successful.csv "s3://$bucket/inbound/transactions_2026-01-01T0000.csv"
aws s3 ls "s3://$bucket/" --recursive | grep 2026-01-01T0000
```

Admins see the result on the **Import runs** page. Your role needs `s3:PutObject` on the bucket and use of the dev KMS key.

## Failed sign-ins

The Cognito user pool is on the Plus tier with threat protection in audit-only mode: it records each sign-in's outcome but never blocks one. Cognito delivers those events to the log group `/aws/vendedlogs/cognito/scrooge-crm-dev/user-activity` (30 days, dev KMS key). A subscription filter passes failed sign-ins (`eventType` `SignIn`, `eventResponse` `Fail`) to the Lambda `scrooge-crm-dev-sign-in-events` ([sign-in-events.tf](../../terraform/environments/dev/sign-in-events.tf)), which puts each on the queue `scrooge-crm-dev-sign-in-events`. User Management reads that queue and writes the audit record. Messages that fail five times go to `scrooge-crm-dev-sign-in-events-dlq`.

CloudWatch Logs invokes the Lambda asynchronously. Lambda retries a failed batch twice within an hour, then puts the invocation record, with the batch, on `scrooge-crm-dev-sign-in-events-failed` (main KMS key, 14 days). The record holds the raw Cognito events, IP address and device included, so read it only to find the cause. To replay a batch once the cause is fixed, invoke the function with the record's `requestPayload`; do not redrive the queue into the sign-in queue, whose consumer expects a different message.

If failed sign-ins are missing from the audit log, check in order: the user-activity log group has the event; the Lambda's log `/aws/lambda/scrooge-crm-dev-sign-in-events` has no errors; the failed-batch queue, the sign-in queue and its DLQ are empty. The alarms `scrooge-crm-dev-sign-in-events-errors`, `scrooge-crm-dev-sign-in-events-failed` and `scrooge-crm-dev-sign-in-events-dead-letter` fire on those.

## Web application firewall

CloudFront's web ACL `scrooge-crm-dev` (us-east-1, [api-edge](../../terraform/modules/api-edge/main.tf)) applies, in order: AWS's IP reputation list, the common rule set (with the 8 KB body-size rule only counting, as uploads are larger), known bad inputs, SQL injection (blocking in the query, path, headers and cookies; the two body rules `SQLi_BODY` and `SQLiExtendedPatterns_BODY` only count, because multipart uploads such as onboarding documents and transcripts can contain bytes that look like SQL), and a limit of 2,000 requests per IP in 5 minutes. A blocked request gets CloudFront's 403.

WAF request logging is off in dev (`enable_waf_logging = false`). Logs for a CloudFront web ACL are delivered through CloudWatch Logs in us-east-1, whichever destination is chosen (CloudWatch Logs, an `aws-waf-logs-*` S3 bucket or Firehose; the [S3 logging page](https://docs.aws.amazon.com/waf/latest/developerguide/logging-s3.html) requires `logs:CreateLogDelivery`), and this account's service control policy denies CloudWatch Logs in us-east-1. The policy also denies CloudWatch metrics in us-east-1, so the rules' `BlockedRequests` and `CountedRequests` metrics cannot be read either: the web ACL still blocks, but this account cannot see what it blocked. A user who is blocked gets CloudFront's 403. WAF's sampled requests (read through the WAF API, which the policy allows) are left off, because they keep request headers, including `Authorization`, unredacted. In an account that allows us-east-1, `enable_waf_logging = true` logs blocked and counted requests to `aws-waf-logs-scrooge-crm-dev` for 30 days, with the `Authorization` and `Cookie` headers redacted; query it for `terminatingRuleId` to see why a request was blocked. To tighten the body rules later: in an account with logging, review their counted matches (in `nonTerminatingMatchingRules`), and once they show only attacks, remove the rule from `count_only` in the module so it blocks. If a rule blocks real traffic, add it to `count_only` the same way.

## Gmail intake queue

With `enable_case_gmail` on, each new client email waits on `scrooge-crm-dev-case-intake` until the case service sorts it ([Gmail intake](../services/client-request-case-management/README.md#gmail-intake)). `scrooge-crm-dev-case-intake-age` fires when emails have waited over 15 minutes: no task is taking them, so check the case service is running and its log for `case-intake queue could not be read`. `scrooge-crm-dev-case-intake-dead-letter` fires when an email failed five times and no case was opened for it: read the case service log for `could not be sorted`, fix the cause, then redrive the dead-letter queue to the main queue in the SQS console. Redriving is safe; an email already made into a case is skipped. Messages hold only the agent and Gmail's message id.

## AI metrics

Every Amazon Bedrock call writes one metric line in CloudWatch [Embedded Metric Format](https://docs.aws.amazon.com/AmazonCloudWatch/latest/monitoring/CloudWatch_Embedded_Metric_Format_Specification.html) to its component's stdout, and CloudWatch Logs extracts the metrics from it. The line is the whole log event, not part of a formatted log message, which is what extraction needs: the ECS `awslogs` driver and Lambda's text log format send each stdout line as one event. No agent, SDK or header is needed. The writers are the case service's [`AiMetricLines`](../../services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/classification/AiMetricLines.java) and `ai_metrics.py` in the [document reader](../../lambdas/document-reader/reader/ai_metrics.py) and the [lake exporter](../../services/lake-exporter/lake_exporter/ai_metrics.py).

- **Namespace** `CRM/AI`. `Calls` (always 1) by `feature` and `outcome`, and by `outcome` alone. `Latency` (ms, only when a request was sent), `InputTokens` and `OutputTokens` (when Bedrock reports usage) by `feature` and `model`. These dimension sets are kept small so the number of custom metrics stays at a few dozen.
- **Features:** `classification`, `reply-draft`, `name-change`, `client-memory`, `meeting-facts`, `priority-rules` (case service), `document-reading` (document reader), `lake-agent` (one line per model turn) and `lake-judge` (the nightly online review). Eval runs write no lines.
- **Outcomes:** `ok` means the answer was used. `blocked` means the model answered but the code's checks on its output refused it, such as JSON that isn't the asked-for shape, a reply that claims an outcome, or SQL that isn't read-only. `timeout` and `throttled` are what they say. `fallback` is any other failure, an open circuit breaker included; the feature then takes its non-AI path, or answers 503 where it has none.
- **What a line holds:** only the feature, the model id and the outcome, besides the numbers. It never holds a prompt, an answer, SQL, a question or an id.
- **Dashboard** `scrooge-crm-dev-ai` ([ai-metrics.tf](../../terraform/environments/dev/ai-metrics.tf)): calls by outcome, the fallback rate, latency p50 and p90 by feature, tokens by feature, and calls by feature and outcome.
- **Alarm** `scrooge-crm-dev-ai-fallback-rate` goes to the alarms topic when more than 20% of calls failed (`timeout`, `throttled` or `fallback`) in each of three 5-minute periods in a row. Blocked answers don't count: the model was reached. With no calls there is no data, which is not breaching, so a paused dev stays quiet. When it fires, look at the dashboard to see which feature and outcome, then at that component's log. Throttling means a Bedrock quota; `fallback` with no latency means an open breaker.

The SDK's own retries inside one call (botocore's in Python) count as one call, and their time is in its latency.

## Load balancer to service HTTPS

The internal ALB reaches each service over HTTPS on port 8443, using a self-signed certificate the task makes when it starts. Only the ALB's security group may reach 8443. The CRM services' target groups check readiness every 10 seconds with a 5-second timeout; two passes make a new task healthy (about 20 seconds) and three failures make it unhealthy. CloudFront still reaches the ALB over HTTP inside AWS. Each service registers with one target group, the HTTPS one (`crmt-*`, or `laket-*` for the lake agent), and its listener rules forward there alone. Port 8080 serves only service-to-service calls through Cloud Map. To check, run `aws elbv2 describe-target-health --target-group-arn <arn>` on a `crmt-*` group and expect `healthy` targets.

Before it applies, every Start, Deploy, Pause and Resume checks that each ECS service, the lake agent included, has a load balancer on 8443 (a paused one too). If one does not, dev never finished the switch to HTTPS that #175's runner made, and the runner stops without applying: the rules would otherwise forward that service's traffic to a group with no targets. Apply a revision from #175 up to the commit before the HTTP path was removed first, then retry. A new environment has no services, so Start passes.

The HTTP target groups (`crm-*`, `lake-*`) and the security group rules that let the ALB reach 8080 are retired but still exist: the release that moved the rules and services to HTTPS could not delete them in the same apply, because Terraform deletes a removed resource before it updates the ones that referenced it, and the ALB refuses to delete a target group a rule still forwards to. Keeping the 8080 rules for that release also lets the tasks the rollout has not replaced yet keep passing their health checks in the old groups. The next release deletes them.

## Alarms, dashboard and Bedrock budget

Every alarm, and the Bedrock budget, sends to the SNS topic `scrooge-crm-dev-alarms` ([observability.tf](../../terraform/environments/dev/observability.tf)). Set the Terraform input `alarm_email` to subscribe an address; AWS emails it a link to confirm, and nothing arrives until it is clicked. Without the input, the alarms still change state in CloudWatch but nobody is told. The dev workflow does not pass `alarm_email` yet.

| Alarm | Fires when |
| --- | --- |
| `scrooge-crm-dev-alb-load-balancer-5xx`, `scrooge-crm-dev-alb-target-5xx` | More than 10 5xx responses in 5 minutes, from the internal ALB or from the services |
| `scrooge-crm-dev-alb-latency` | p95 response time above 2 s for 3 minutes |
| `scrooge-crm-dev-aurora-cpu` | Aurora CPU above 80% for 15 minutes |
| `scrooge-crm-dev-aurora-replica-lag` | A reader more than 2 s behind the writer for 3 minutes |
| `scrooge-crm-dev-document-*-dead-letter` | Any message in a document queue's DLQ |

The audit pipeline, sign-in events and unhealthy-target alarms above are in the same file. The CloudWatch dashboard `scrooge-crm-dev` ([dashboard.tf](../../terraform/environments/dev/dashboard.tf)) shows ALB requests, server errors and response time; running tasks, CPU and memory per service; Aurora capacity, CPU, connections and reader lag; the audit queue's oldest message, the dead-letter queues and Lambda errors; and the transaction import log, plus the lake export and agent logs with the lake on.

The AWS Budgets budget `scrooge-crm-dev-bedrock` counts this account's Amazon Bedrock cost each month against `bedrock_monthly_budget` (USD 100) and alerts at 50% and 80% of actual spend. Budgets updates cost data a few times a day, so an alert can trail the spend by hours. It warns only; it does not stop calls.

Each service scales on CPU (60%), memory (70%) and ALB requests per task (600 a minute); the lake agent scales the same way between 2 and 4 tasks once it is started.

## Failed deployments

1. Find the failed stage in Actions. Check CloudWatch logs for one-off tasks and ECS deployment events for rollout failures.
2. Fix the cause and confirm artifact jobs succeeded for the intended revision.
3. For incomplete startup/deployment, run **dev > apply** on that revision with the intended integration settings. Wait for **Ready:**; never manually mark dev as running.

SSM markers: `/scrooge-crm-dev/status`, `/scrooge-crm-dev/release` and `/scrooge-crm-dev/previous-release`. Inspect parameter history when recovering an incomplete operation, and confirm older artifacts still exist.

There is no automatic full-release rollback. Container rollback does not undo migrations: use a compatible release or reviewed roll-forward. Do not edit Flyway history or remove Terraform moved blocks to bypass failures.

For missing audit events, use [audit troubleshooting](../services/user-management/audit.md). For empty lake results, check setup/export tasks. For sign-in failures, check runtime configuration, onboarding and MFA.

If a page shows that Client Management could not be read, search `/ecs/scrooge-crm-dev/client-management` for "User Management did not confirm the caller". Client Management gives each User Management check 1 s and answers `503` when it runs out; once half of at least 50 recent checks have failed, its breaker refuses checks outright for 5 s. User Management keeps all its database connections open on dev, because opening one takes longer than that.

## Notetaker failures

If Agents can't send the notetaker, check the `vexa` and `notetaker-transcription` ECS services, the `scrooge-crm-dev-notetaker` dashboard and the `/ecs/scrooge-crm-dev/vexa` log group. Its `key/` streams show whether the case service's Vexa key was minted. A Vexa replacement ends any call a bot is in, and changes to `scripts/db` replace Vexa, since its key task uses the database-tools image.

| Failure | What happens | Recovery |
| --- | --- | --- |
| A transcription task stops | Cloud Map stops answering with it and ECS starts another; the other task, in the other AZ, keeps transcribing. Vexa's bot retries a window that failed. | Automatic, a minute or two |
| Vexa's host fails, or its AZ | The Auto Scaling group's EC2 health check terminates it and starts the spare it keeps stopped in its warm pool, in either AZ. The spare pulled Vexa's 2.3 GB image before it was stopped, so ECS starts Vexa without pulling it; with no spare ready, a new host launches and pulls the image first. A bot in a call is lost with the host. The Agent sees "The notetaker can't be reached" while Vexa is down, then "The notetaker left the call", each saying to upload the call's transcript when they debrief. What the bot heard before is kept in Vexa's Aurora database and still offered; Vexa marks the lost bot's meeting `completed` about 10 minutes after it is back. | Automatic. Estimated a few minutes until a bot can be sent again with the spare (status-check failure, starting it, ECS registration, Vexa's start), and 10 to 15 without it, adding the instance launch and image pull; neither measured on dev |
| The Vexa task alone fails | ECS restarts it on the same host, from the cached image. | Automatic, a few minutes |
| Every send fails with `ClientDisconnect` in the `vexa` log, after `Unsupported upgrade request` | A client asked Vexa, over plain HTTP, to upgrade to HTTP/2 (`Upgrade: h2c`); Vexa's uvicorn refuses and drops the request body. The case service's outbound client speaks HTTP/1.1 for this reason (`HttpClientConfig`). | Keep that client on HTTP/1.1; a new client for Vexa needs the same |

The `vexa-host-down` and `vexa-not-running` alarms fire only if that replacement has not worked after 10 and 15 minutes. The `notetaker-transcription-5xx` and `notetaker-transcribe-errors` alarms mean calls are losing words: check the transcription service's logs, which say how each Transcribe call ended but never what was said. The `notetaker-transcript-not-deleted` alarm means Vexa still returned a transcript after the case service deleted it, so the 48-hour deletion isn't holding. The sweep retries every 10 minutes. Check Vexa's log for its `DELETE /meetings/{id}` and its `vexa` database.

## Check the notetaker in a real call

The notetaker stays a preview until one real Google Meet call passes this check. A person has to let the bot into the call, so it can't be automated. It takes about 30 minutes and uses a little Amazon Transcribe and one Bedrock reading of the transcript.

**Before the call**

1. Dev is running with `enable_notetaker` and `enable_gmail` on (Gmail's Google OAuth client also connects Calendar; see [cloud setup](setup.md#optional-integrations)), and the Apply's summary did not warn that the notetaker isn't running. The `vexa` and `notetaker-transcription` ECS services show 1 and 2 running tasks.
2. An Agent connects their own Google Calendar under **My Account → Connected apps**.
3. A teammate poses as the client: a client of that Agent's in the CRM whose email is the teammate's Google account.
4. The Agent creates a Google Calendar event with a Google Meet link, starting within 15 minutes, with the teammate as the only other guest.

**In the call**

5. The Agent opens the client's page; the meeting shows under upcoming meetings with **AI notetaker**. They tick that the client agreed and press **Send notetaker**. Pass: it says the notetaker is joining, then waiting to be let in.
6. In Meet, someone admits "Scrooge notetaker". Pass: the app says the notetaker is in the call.
7. Both talk for at least 3 minutes. The teammate states one fact the debrief should pick up, such as an amount they want to move.
8. Everyone leaves. Pass: within 2 minutes the bot leaves on its own, and the meeting asks to be debriefed with **Read the transcript**.

**After the call**

9. **Read the transcript** opens client memory with the transcript, speakers named from the call. Pass: it reads like the call, and the agent and client are told apart. Read it, and check that the fact from step 7 is suggested.
10. Answer the debrief prompt. Pass: the prompt and **Read the transcript** are gone, and **Find meetings** on one of the client's cases lists the call without a transcript, as the transcript was deleted from Vexa. `/ecs/scrooge-crm-dev/client-request-case-management` has no "could not be deleted" or "still readable after delete" warning. The case service reads the transcript back after each delete, so no warning means Vexa really removed it. An Admin sees `CASE_CLIENT_MEMORY_NOTETAKER_SENT` for the client and Agent in the audit log.
11. On the `scrooge-crm-dev-notetaker` dashboard, the bot shows as sent and joined. No notetaker alarm fired.
12. In CloudWatch Logs Insights, run the saved query `scrooge-crm-dev/notetaker-audio-seconds-billed` over the call's time. Divide the total `billed_seconds` by the seconds each person spoke, which is roughly the call's length times the number of speakers. The result is the repeat factor: how many times over Transcribe billed each second of speech (see [the transcription service's cost](../services/notetaker-transcription/README.md#cost)). Write it down with the results. Dev already sends every 4 seconds and settles by 20 (`BOT_SPEAKER_SUBMIT_INTERVAL_SEC`, `BOT_SPEAKER_MAX_BUFFER_SEC` in `terraform/environments/dev/notetaker.tf`); if the factor is still above about 3×, raise the interval.

Write the date, who took part and each pass or fail in the PR or issue. Once all pass, the README, [system architecture](../architecture/overview.md), the case service guide, the transcription service README and the [walkthrough](../CRM-USER-WALKTHROUGH.md) can drop "preview".

## Site domain

With `site_domain` set ([site domain](setup.md#site-domain)):

- `dig +short <domain>` returns CloudFront addresses, and `curl -sI https://<domain>` answers 200 with a certificate for the domain.
- If the domain stops resolving, check that the registration's nameservers in Route 53 Domains still match foundation's zone (output `site_name_servers`).
- ACM renews the certificate on its own while its validation records stay in the zone.
- The registration expires on 2027-05-03 with auto-renew off. Before then, renew it in Route 53 Domains, or clear `site_domain` so dev goes back to the CloudFront address.

Destroying dev removes its alias records only. The zone, the nameservers and the certificate stay in foundation.

## Teardown and retention

Destroy removes dev data and identities; Aurora has no final snapshot, disposable buckets may be emptied, and both AWS Backup vaults are deleted with their recovery points (`backup_force_destroy`). Review the destroy plan and arrange required backups first. Backups and restores are in [disaster recovery](disaster-recovery.md).

Bootstrap, foundation and security survive dev destruction. Foundation/security teardown requires the matching **destroy-plan**, review and **destroy** with `destroy-foundation` or `destroy-security` on `main`.

Persistent Apply rejects deletion/replacement. Protected or nonempty resources can block teardown; the runner does not unlock or purge them. Review protection changes separately. Handle bootstrap last, with explicit approval and recovery copies.

## Validation helpers

From the repository root:

- `python scripts/check-shared-audit-contracts.py`: shared audit contracts.
- `scripts/require-executed-its.py`: Java integration-test reports; use CI's report-path arguments.

`scripts/grant-shared-audit-scopes.sh` changes AWS configuration and needs infrastructure review; it is not a deployment retry.
