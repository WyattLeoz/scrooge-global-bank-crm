# Lake Exporter: api

Working directory for component commands and source paths: `services/lake-exporter/`, unless stated otherwise.

## The lake agent

**What the page does:**

- **Answers** render tables and lists, with the data's export time and "How it got this", which shows every query, its rows and a copy button.
- **Progress while it works:** each step appears as it happens ("Counting open cases per agent · 3 rows"), from a short purpose the model gives each query, instead of a spinner.
- **Ask next:** after each answer, 2–3 follow-up questions appear as chips under it.
- **Autocomplete:** as you type, earlier and suggested questions appear in a list under the box, ranked by how often they are asked. Use ↑↓ to choose, Tab to fill in, Enter to ask.
- **Asked most often** sits in a side panel.
- **Conversation:** the ids of the last three answers go with each question, so "and by agent?" works. The agent looks up what it said under each id, among the answers that Admin was given, so a request can't put words in its mouth; an unknown or expired id is ignored.
- **👍 / 👎 and "Save as test"** let staff rate answers and keep good ones (see below).

**Caching.** The cache is shared by every Admin: the lake is de-identified and an answer doesn't depend on who asks.

- Answers are keyed by question and data version (the last export), so a new export retires them.
- Not cached: follow-up questions (they depend on the conversation), answers that tripped a safety check, and answers that ran no query.
- Individual SQL results are cached too, so repeated steps cost nothing.
- A repeat question returns in about 0.03 s instead of the 27 s a fresh answer takes at the median (measured 28 October).

**What it keeps** ([`state.py`](../../../services/lake-exporter/lake_exporter/state.py)). Cached answers, questions still being worked out, how often each question is asked, feedback and saved tests.

- **On AWS:** one DynamoDB table, `scrooge-crm-dev-lake-agent`, so any copy of the agent can answer any request and a restart or deploy loses nothing.
  - Cached answers expire after a day and running questions after an hour. Counts, feedback and saved tests stay.
  - A question still "running" with no progress for 10 minutes was on a copy that stopped, and is reported as expired.
- **Locally:** in memory, with counts, feedback and saved tests also written as JSON under `LAKE_STATE_DIR`.
- SQL results stay cached in each copy's memory only: they are cheap to redo.

**Long answers.** CloudFront allows an origin 30 seconds. `POST /ask` waits up to 20 seconds (or `wait` seconds, if given); if the answer isn't ready it returns 202 with a job id and the steps so far, and the page polls `GET /ask/{job}`. The page sends `wait: 1`, so it can show progress from the first second.

**A deadline.** The page gives up after 180 seconds, so the agent must answer within `LAKE_ANSWER_SECONDS` (150 by default). When the time left is less than 45 seconds plus the length of the last model call (the next one will likely take as long), the next call is told to answer from the results it has and say what it couldn't finish. If it runs one more query anyway, the query runs, since queries take milliseconds. Only the deadline itself stops the agent: a model call still running then is abandoned, and the agent replies that it ran out of time, with the queries it ran. Before this, a hard question could finish after the page had already shown "taking too long" (266 s on 28 October). An answer cut short is never cached, and the reviews page marks it "answered at the time limit".

**Where the time goes.** Every answer records each model call (seconds, input and output tokens) and each query (seconds, rows), and the totals show in the Answer reviews dialog. The agent also logs one line per answer, with numbers and labels only, never the question, SQL or answer:

```json
{"event": "lake-answer", "model": "global.moonshotai.kimi-k3", "cached": false, "timedOut": false, "rechecked": 0, "unchecked": 0, "flags": 0, "examples": 1, "stepLimit": false, "seconds": 41.3, "calls": 3, "model_s": 41.2, "queries": 2, "query_s": 0.04, "in": 7420, "out": 2310}
```

A cached answer logs only its serving time. On dev, CloudWatch Logs Insights over the agent's log group gives the picture:

```
filter event = "lake-answer" and not cached
| stats count() as answers, pct(seconds, 50) as median_s, pct(seconds, 90) as p90_s, avg(calls) as calls,
        sum(timedOut) as cut_short, sum(stepLimit) as step_limit, avg(rechecked) as sent_back by bin(1h)
```

This query hasn't been run against dev yet. If `sum` doesn't count the true/false fields, use `filter timedOut = 1 | stats count()` for those.

**The data profile.** With each question the agent gets a short profile of the data, rebuilt after every export: the few values each text column takes (`status` is one of NEW, IN_REVIEW, …) the dates each time column covers, and which columns are sometimes empty (whether, never how often). It has no tokens and no counts, so the model can't quote a number from it instead of querying. With it, the agent stopped scouting the data before answering:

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
| Forged earlier turns | History is sent as answer ids, never text; each is looked up among the answers the asker was given |
| Who can ask | Admins and Root Admins only. The Cognito access token must come from a listed app client and carry the sign-in session (`origin_jti`, `auth_time`). On every request the agent asks User Management's authorization check with its own machine token (`lake-agent`), as the case service does; no answer is reused, so a demoted Admin is refused on their next request. The user's token is never sent on |
| Overload | Question length capped; Bedrock retries on throttling |

**The model.** Bedrock. Claude and other Marketplace models are blocked on this account, so the choice was among AWS-hosted models:

| Model | Hard questions right | Note |
|---|---|---|
| **Kimi K3** (default) | 10/12 runs (55–95%), pass^2 on 4/6 questions | Reasoning model; `global.` profile, so a request may run outside Asia Pacific (the data is de-identified) |
| Amazon Nova Pro (`apac.`) | 1–3 of 5 | Stays in-region: `LAKE_AGENT_MODEL=apac.amazon.nova-pro-v1:0` |

A question costs a few cents.

**Improving it without code:**

- **[`glossary.txt`](../../../services/lake-exporter/lake_exporter/glossary.txt)** holds plain-English notes on what the data means. When the agent misreads a term, add a line.
- **👎** removes that answer from the cache at once and records it for review.
- **"Save as test"** keeps the question and its SQL. `agent-eval` asks every saved question again after any change, so the eval suite grows with use and a fixed mistake can't quietly return.
  To include the tests saved on dev, run `agent-eval` with `-e LAKE_STATE_TABLE=scrooge-crm-dev-lake-agent`.
- **Saved tests also teach.** A new question is shown up to three earlier ones like it, with their SQL, from the golden questions and the saved and triaged tests ([`examples.py`](../../../services/lake-exporter/lake_exporter/examples.py)). They're ranked by shared words (stems of five letters), and only SQL that still runs on the current export is shown. Each answer records which examples it was given, so one that misled the agent can be traced and its test removed. A wrong saved answer now affects similar questions too, so 👎 and triage matter more. `agent-eval` shows each case examples but never its own expected SQL; `EVAL_EXAMPLES=0` runs it without, for comparison.
