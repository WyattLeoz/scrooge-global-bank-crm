# Lake exporter

Python exporter for the de-identified CRM lake and the administrator Ask the lake service. It exports every 15 minutes and serves read-only SQL-backed answers with numeric grounding checks.

## How it works

```
 user_management ───┐                       ┌─ tokens, not identifiers          ┌─ Ask the lake page (Admins)
 client_management ─┼─ read-only login ──► exporter ──► Iceberg tables ──► lake agent ─► Bedrock model
 client_request ────┤   (column grants)    └─ no names, contacts or text       └─ read-only SQL (DuckDB)
 engagement_outreach┘
```

**Privacy, in layers:**

1. **It can't read what it mustn't.** The exporter logs in as `crm_lake_reader`, which is granted only the columns it exports ([`tables.py`](../../../services/lake-exporter/lake_exporter/tables.py)). Names, emails, phones, addresses, message bodies, notes and document text cannot leave Postgres even by a coding mistake. `local/run.sh` checks the login is refused them.
2. **Identifiers become keyed tokens** (`client_7f3a…`, HMAC-SHA256 with `LAKE_TOKEN_KEY`).
   - The same token appears in every table and run, so a case's client and a transaction's client still join although they come from different databases. Agents get one token across the case service and Client Management: cases carry the CRM user id, and a case event or reply draft names the agent by Cognito subject, which is mapped to the same id.
   - The key is private; tokens permit joins without publishing source identifiers. They are pseudonymous identifiers, so access to the lake still requires controls.
3. **Deleted clients leave the lake at the next export.** A client deleted in Client Management (soft delete, `deleted_at` set) is left out of `clients`, and their accounts and transactions with them. Their cases stay, since the case service still has them, but with no client (`client` empty, `client_linked` false). Clients are read whole every run, so a changed-rows run also removes the rows it did not re-read; `verify` leaves deleted clients out of the source side too.
4. **Rare traits are withheld (k-anonymity).** A date of birth becomes an age band and a postal code its two-digit sector. A client's postal sector, then age band, then gender is blanked wherever fewer than 5 clients share the combination, and `verify` checks the smallest group. With the few dozen demo clients each Agent has, this blanks most age bands and sectors; with thousands of clients most survive.

**Format:**

- The lake is [Apache Iceberg](https://iceberg.apache.org/) tables: a SQLite catalog and folder locally, an **S3 Tables** bucket on AWS.
- A run writes a table only if its content changed, as a new snapshot, so earlier versions stay readable.
- **Most runs read only what changed.** The big tables (transactions, cases, case events, emails, checklist items, document readings, outreach attempts) are read whole once a day. In between, each run reads only rows changed since the last run began, and merges them in by key:
  - transactions by `imported_at`, which Client Management sets when it imports or updates one;
  - cases by `updated_at`, and each changed case's emails and checklist with it;
  - case events by when they were written;
  - readings by `read_at`;
  - Draft reply uses by `drafted_at` or `sent_at`.
  - outreach attempts by `recorded_at`, when the Agent logged them (attempts are never changed).

  Each of those columns has an index in its source database, so a changed-rows read doesn't scan the table (case service `V19`, Client Management `V27`, both built `CONCURRENTLY`).

  Each read goes back 10 more minutes than needed, so a write still in flight at the last run isn't missed; re-reading a row that hasn't changed writes nothing. The daily full read also drops rows deleted at the source, which a changed-rows read can't see. When the merges have already kept a table up to date, the daily read compares what it read with what the table holds, in key order, and writes nothing. A table whose definition gains a column is read whole at once.
- **On dev the export reads from Aurora's reader endpoint**, so a run's reads don't compete with the services on the writer. The setup task, which makes the login, connects to the writer. A replica shares the cluster's storage, so the read-only login and its column grants are there as soon as setup commits; with no replica, the reader endpoint connects to the writer. A replica can be a little behind the writer (replica lag, usually well under a second), so a run sees the source as it was that long ago. The 10-minute look-back covers that: a row a run missed because of lag is read by the next. Lag over 10 minutes would let a changed-rows run skip a row until the daily full read. `terraform/environments/dev/tests/architecture.tftest.hcl` asserts the export uses the reader and setup the writer.
- **Read whole every run:** agents and accounts, which are small and have no "changed" time, and clients, because whether a client's traits are withheld depends on every other client.
- `export_runs` records each run per table: rows read, whether anything was written, `full_read`, and `read_until` (the source database's time when the read began, where the next run starts).
- Tables: `agents`, `clients`, `accounts`, `transactions`, `cases` (with each case's deadline, `due_at`, and for a merged repeat the case it went into, `merged_into`), `case_events`, `case_messages` (when, not what), `case_requirements`, `document_readings` (the kind of document and how its checks came out, never anything read off it), `reply_drafts` (each use of Draft reply and how much the agent changed it, never its text), `outreach_attempts` (each contact an Agent logged: direction, channel, purpose, outcome and time, with client and agent tokens, never notes or call length), and `export_runs`.

## Not done

- **Outreach attempts have no index on `recorded_at`**, so each changed-rows run scans `contact_attempt`. That is fine at demo scale; a `CONCURRENTLY` index in an Engagement & Outreach migration would fix it at bank scale.
- **Clients are still read whole every run**, because withholding a client's traits needs every client. At bank scale the group sizes would be counted in the database instead.
- **Judge scores** for real drafts are not in the lake: judging a draft needs its text, which the lake never holds. They stay in the evals.
- **The eval labels are Claude's**, clearly marked; a person relabelling them turns the judge's agreement figure into a human one.
- **Online reviews become eval cases only when a Root Admin triages them** on the Answer reviews page. See [Online evals](testing.md#online-evals).
- **Answers are not streamed.** A long answer appears once it is finished. Measured on 28 October, writing the final answer is about 3 s of a 27 s median, so streaming was left out.

## Component details

The exporter and administrator query service provide:

- **The lake** is a de-identified copy of every service's data, refreshed every 15 minutes. Questions across all clients ("disputes per week", "how long cases take", "which clients were double charged") can then be answered without touching the live databases.
- **The lake agent** is the "Ask the lake" chat page for Admins. You ask in plain English; it writes SQL over the lake, runs it, and answers with the numbers and every query it ran.

**Status:**

- **Locally:** done and tested end to end:
  - the lake built from the real migrations and demo data;
  - the agent answering in the CRM page on real Bedrock;
  - the eval suite;
  - the rubric judge.
- **AWS:** applied and working on dev since October 2026. It is on only while `enable_lake` is ticked; see [Deploying to dev](../../cloud/setup.md#optional-integrations). Checked there:
  - the export on its schedule;
  - the agent answering through CloudFront, with no answer without sign-in;
  - the agent's task role calling Kimi K3;
  - its state in DynamoDB surviving a restart of the agent.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
- [Saved evaluation data and labels](eval-data.md)
