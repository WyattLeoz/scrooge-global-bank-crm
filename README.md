# Scrooge CRM

A CRM for a retail bank's relationship managers. Three roles sign in: **Agents** look after their own clients, **Admins** manage staff and see across clients read-only, and the **Root Admin** sets up the admins. It runs on AWS (ECS Fargate, Aurora PostgreSQL, Cognito, Bedrock), with a React frontend.

## Features

Everything below runs on the shared dev environment unless it is marked as a preview. Some parts run only while their Terraform switch is on: Gmail and Google Calendar (`enable_case_gmail`), Ask the Lake (`enable_lake`) and the core banking simulator (`enable_transaction_simulator`). The AI notetaker's switch, `enable_notetaker`, is on by default.

### Staff and sign-in ([User Management](services/user-management))

- **Sign-in with Cognito and an authenticator app.** Password reset and MFA recovery are included.
- **Team** (Admins and the Root Admin):
  - invite staff, resend invitations;
  - disable, enable and delete accounts;
  - reset a password, change an email, recover MFA;
  - promote an Agent to Admin, handing their clients to other agents first.
- **Profile and Security:** each person's own name, password and sign-in settings.
- **Every request checks access afresh.** Other services ask User Management, for each request, whether the person may act.
- **Audit log:** every change across the CRM, searchable by Admins. For a client created, edited, deleted or verified, an Admin also sees each field before and after; Client Management keeps those values encrypted and records each look.

### Clients, accounts and transactions ([Client Management](docs/services/client-management/README.md))

- **Clients:** Agents create and edit their own clients, record a manual identity review, and soft-delete. Admins see all clients in their legal entity, read-only.
- **Erasure (GDPR):** on a client's right-to-erasure request an Admin erases the client: their personal data is removed from client records, cases, outreach and the data lake, and the audit trail keeps the client ID only. A client's accounts are closed first. See [client erasure](docs/architecture/overview.md#client-erasure-gdpr).
- **Client notes:** Agents keep notes about each client and pin up to 8 short facts, such as "Best reached after 6pm", that stay in view on the client page. Admins read them. Every change is audited.
- **Handing over clients:** Admins move an Agent's clients to another agent, from Clients or from the Agent's page in Team. The clients' open cases go with them, each with a timeline entry, so the new agent picks up where the old one left off.
- **Bank accounts** for each client, with their lifecycle.
- **Transactions** imported every 5 minutes from the core banking system, read-only. Admins see each import run under **Import runs**: its counts, why it stopped early, and the records it rejected.
- Every change goes to the audit log, and each legal entity's data is kept apart.

### Smart Case Desk ([case service](services/client-request-case-management))

- **Requests come in two ways:**
  - **from Gmail:** each Agent connects their own Gmail, and an email from one of their clients becomes a case, with its attachments. Intake is automatic: each Agent's Gmail is checked every 5 minutes, and **Fetch from Gmail** checks at once. New emails are sorted in the background, so Fetch never waits for the AI ([Gmail intake](docs/services/client-request-case-management/README.md#gmail-intake));
  - **by hand:** an Agent enters a request themselves.
- **Sorting:** AI (Amazon Nova Lite) puts each email into one of three categories: dispute, change of details or general enquiry. Keyword rules take over if the model is off. An unsure category is marked for the Agent to confirm. In the existing eval the model got 97% of answers right and filed no dispute as a general enquiry; keyword rules got 60% and filed 33 ([why AI](docs/services/client-request-case-management/README.md#why-ai-sorts-emails)).
- **Checklist per category:** what's needed before approval, such as an ID document and proof of address for a change of details, or a statement and the reason for a dispute.
- **Client context:** the client's accounts and recent transactions from Client Management, with findings worked out by fixed rules: a double charge, a failed-then-charged payment, an amount the client mentioned.
- **Meeting notes:** an Agent finds meetings with a case's client in their own Google Calendar and adds one the AI notetaker heard to the case. AI reads that one transcript, and code keeps only the facts it can find in it: the client's exact words with the time in the call, amounts said, and what the Agent promised. The transcript is never stored here. The notes show under checklist items, feed the client context and Draft reply, and the Agent still ticks and sends. Adding a meeting needs the notetaker, which is a preview (below).
- **Document checks:** attachments are stored encrypted in S3, and a separate document reader (a Lambda using Nova Pro) reads each PDF or image into set fields in the background. Fixed rules then check it against the checklist item. Is it in the client's name, dated within 3 months, at the new address, unexpired, showing the disputed charge? Each check shows ✓, ✗ or "can't tell" with its evidence. The agent decides, and the page says the checks don't prove a document is genuine.
- **Draft reply:** AI writes a reply from the case's facts.
  - Checks in code stop it promising refunds, inventing amounts, revealing internal numbers, or saying a change was made.
  - When client records are unavailable, the Agent gets a standard reply instead.
  - The Agent edits the draft and sends it in the client's Gmail thread.
- **Deadlines:** every case is due a set number of working days after it opens (disputes 3, details changes 5, enquiries 2). The Inbox shows how each case stands and has a **Due soon** tab; the Agent can agree another day with the client.
- **Priority rules:** each Agent orders their cases with their own rules, ranked 1, 2, 3…, such as "stolen cards first, then any client waiting over a day". A rule can also catch cases due within some hours or overdue.
  - The Inbox shows each case's rule and why, and can be filtered and sorted by priority.
  - AI can draft rules from the Agent's own words. Nothing applies until the Agent checks and saves them, and AI never ranks a case itself.
- **Workflow:** seven statuses with fixed allowed moves, reasons required where they matter, private flags, and a full timeline of every change.
- **Repeats:** when a client writes again about the same problem in a new email, the case page suggests merging it into the earlier open case and says why (same subject, a transaction reference or amount both mention, or the same wording). The Agent confirms. The emails, attachments and checklist items move over, and the repeat closes pointing to the case that carries on. Nothing merges on its own.
- **Similar cases:** beside an open case, how the Agent's own closed cases in that category ended in the last year: completed or rejected, how long they took, which checklist items were needed, and the closest three to open. Only fixed fields are shown, never another case's emails or notes.
- **On Follow-ups:** while a case is open, the client's follow-ups carry a warning, so no one pitches a product to a client waiting on a fix. Three days after a case is completed, a check-in is added for the client's current Agent, unless the client asked not to be contacted. If the client moved to another Agent after the case was completed, the new Agent gets it, worded as an introduction.
- **Cases from conversations:** when a client raises a problem in a meeting or a call, Client Memory proposes it as a case: a disputed charge, a change of details, or a question the Agent couldn't answer, with the client's words. The Agent opens it with one click, and its timeline says it was proposed by AI. A charge the client questions is always proposed as a dispute, checked in code. Nothing opens on its own.
- **Who sees what:** Agents see only their own cases. Admins see all cases for clients in their legal entity, read-only; the one change they make is moving open cases, and check-ins on recently completed ones, along with clients they hand over.

### Client Memory (Agents)

Client Memory keeps what clients share and brings it back at the right time.

- **Add to memory:** on a client's page, or with **Debrief** in the top bar from anywhere, the Agent speaks for a few seconds, types a few lines, or pastes or uploads a meeting transcript (WebVTT, SRT or text, as Zoom, Teams, Google Meet and Fireflies export).
  - **Speaking:** the browser streams the microphone to Amazon Transcribe in Singapore; the words show as they are heard and can be corrected. No audio is recorded or kept.
  - **Suggestions:** AI picks out moments in the client's life (a wedding in March, a deposit maturing on 12 December) and what the Agent promised, each with the words it came from. Code keeps only quotes found in the text and works out the dates.
  - **Keeping:** the Agent ticks what to keep and can change each remind-me day. Each kept item becomes a client note; the text itself is never stored.
  - **Problems as cases:** up to three problems the client raised are proposed as Smart Case Desk cases, which the Agent opens or leaves.
- **Follow-ups board:** the clients to get back to, in Overdue, Today and This week columns. Reasons are birthdays, ages 55 and 65, years with the bank, notes and promises with a remind-me day, callbacks, and a check-in three days after one of their cases is completed (for a client who moved to them since, an introduction; none for a client who asked not to be contacted). A client with an open case is marked, so the conversation starts there. Each client shows once with every reason; Overview shows the most pressing five. Engagement & Outreach puts the board together from Client Management, Smart Case Desk and its own callbacks, reading them at once; if one can't be read, the board still shows the rest and says what is missing. If Engagement & Outreach itself can't be reached, the app reads the other sources itself and says callbacks are missing.
- **Following up:** a client's row opens a side panel with why now and their pinned facts. The Agent records how they reached them (call, email from their own Gmail, SMS or in person) and how it went. Saving adds it to the client's contact history, books any callback, and marks the reasons done; with no answer they stay. Reasons can also be snoozed. The same panel opens from **Record a contact** on the Contact history tab of a client's page, for a client with no follow-up due, under the same contact rules; a client who asked not to be contacted cannot be recorded.
- **Calendar:** the same birthdays, milestones, anniversaries, callbacks and note reminders by day.
- **Before a meeting:** Overview lists the Agent's meetings with their clients in the next 7 days, read from their own Google Calendar, each with a brief: pinned facts, notes and promises due by the meeting day, open cases, and the last contact. The client's page shows the same brief before their next meeting. The brief is put together by fixed rules, with no AI, and nothing from the calendar is stored.
- **After a meeting:** for 48 hours after a meeting with a client ends, Overview asks the Agent to debrief it while it's fresh. **Debrief** opens Add to memory for that client and day; **Nothing to add** puts it away. Each meeting is asked about once.
- **AI notetaker (preview):** for a Google Meet call with one client, from 15 minutes before it starts, the Agent ticks that the client agreed and sends a bot named "Scrooge notetaker" that someone in the call lets in. Its audio is transcribed by Amazon Transcribe in Singapore through the [notetaker transcription service](services/notetaker-transcription), and none is kept. After the meeting, the debrief prompt offers **Read the transcript**, which opens Add to memory with it ready to read, and the meeting can be added to a case's meeting notes. The transcript is deleted once the meeting is debriefed, or at most 48 hours after it. Who confirmed consent and when, each reading of the transcript, and each deletion (by the CRM, as System) are audited. Client Memory owns reading the transcript; Smart Case Desk's meeting notes take it in. It needs a self-hosted [Vexa](https://github.com/Vexa-ai/vexa), which dev runs on its own EC2 host, with two or more transcription tasks, because `enable_notetaker` is on by default. If the bot drops out early, the Agent is told to upload the call's transcript instead. It has not yet been tried in a real Google Meet call, so it stays a preview until a person runs one; it can be tried in the mock workspace.

### Getting around

- The sidebar collapses to icons, and its tabs can be dragged into any order (or moved with ⌥⇧↑ / ⌥⇧↓); the order is kept in the browser.
- Hold ⌥ (Alt) to see a number beside each tab, and press ⌥1–⌥9 to open it.

### Ask the Lake ([lake exporter](services/lake-exporter))

- **The lake** is a de-identified copy of the CRM's data, refreshed every 15 minutes:
  - names, contact details and message text are never copied;
  - identifiers become keyed codes;
  - a client's gender, age band and postal area are blanked when too few clients share them.

  It includes outreach attempts (channel, outcome and time; never the notes) and how agents use Draft reply: how often, whether the AI or the standard reply wrote it, and how much agents changed it before sending. It also holds each case's deadline and which repeats were merged into which case, so questions like "disputes closed late last month" or "how many repeats did we merge" can be answered. Most exports read only the rows that changed, with a full read once a day that writes nothing when nothing changed. The lake can also be queried with SQL in Amazon Athena.
- **Ask the Lake** (Admins): ask a question in plain English, such as "disputes per week" or "which clients were charged twice". AI (Kimi K3) writes and runs read-only SQL.
  - The answer shows every query it ran.
  - Every number in an answer is checked against those query results before you see it.
  - Good answers can be kept as tests for the eval.
  - Case numbers in an answer link to their cases.
  - An Admin sees only their legal entity's data, and a client deleted in the CRM leaves the lake at the next export.
  - Questions, ratings, saved tests, triage and export runs are in the central audit log, without the question text.

### Evals for the AI features

Each AI feature is tested against the real model over a fixed set of cases ([AI evaluation guide](docs/architecture/ai-evaluation.md)):

- **Draft reply:** safety checks, reworded emails, prompt-injection attacks, and a judge model checked against reference labels.
- **Classification:** 123 labelled emails, with the hard rule that a dispute is never filed as a general enquiry.
- **Document reading:** 32 synthetic documents, with the hard rule that no check passes where it should fail.
- **Ask the Lake:** answer checks run several times per question, and a rubric judge.

The safety checks for Draft reply, classification and document reading run in CI on every pull request that changes them.

### Resilience and security

- **Two Availability Zones:** every service runs at least two tasks across both, and scales on load. Aurora fails over to a reader in the other zone, and Valkey to its replica. Transaction lists and client search read from the Aurora readers; transaction pages are cached in Valkey for 60 seconds.
- **Backups:** AWS Backup takes Aurora, the audit table and the documents bucket every 12 hours, and Aurora can be restored to any second in the last 7 days. All of it stays in Singapore: the course AWS account allows no other region, so losing the region cannot be recovered there ([disaster recovery](docs/cloud/disaster-recovery.md)).
- **Failing safe:** Client Management, the case service and Engagement & Outreach call other services and Bedrock through circuit breakers. An open breaker never allows access: the access check returns 503.
- **Checks on every pull request:** tests, Trivy image and secret scans, Semgrep, Checkov (reporting only for now) and Terraform plans. An OWASP ZAP baseline of the dev website can be run by hand; it has not been run yet.
- **Watching:** CloudWatch alarms and dashboards for the services and the AI calls, and a Bedrock spend alert. Alarms email the team once `alarm_email` is set.

## Documentation

Start at the [documentation hub](docs/README.md) for architecture, component guides, setup, operations and [conventions](docs/conventions/README.md).

## Dev environment

Start, sign in to, test on and stop the shared AWS dev environment: **[Dev environment guide](docs/cloud/operations.md#environment-controls)**.

Every dev Start, Resume and Deploy tops up demo data for each Agent: 25 clients with synthetic NRICs, birthdays and bank anniversaries spread through the year, pinned facts, notes with remind-me dates for Client Memory, and a few dispute cases ([seed](scripts/db/seed_demo.py)). Their six months of transactions arrive as one bank file per Agent, imported like core banking's files and listed on the **Import runs** page ([bank transaction files](docs/cloud/operations.md#bank-transaction-files)). Demo rows use `example.com` emails, and demo transaction IDs start with `DEMO-`.

## Components

- [User Management](services/user-management) — CRM users, sessions, authorization checks and the shared audit store.
- [Client Management](docs/services/client-management/README.md) — clients, their bank accounts, and transactions imported from core banking.
- [Client Request & Case Management](services/client-request-case-management) — Smart Case Desk, and Client Memory's reading and speech: Gmail intake, classification, checklists, client context, Draft reply, priority rules.
- [Lake exporter](services/lake-exporter) — the de-identified data lake and the Ask the Lake agent (Python).
- [Notetaker transcription](services/notetaker-transcription) — speech to text for the AI notetaker's meeting bot, in front of Amazon Transcribe in Singapore (preview; deployed in dev by default).
- [Document reader](lambdas/document-reader) — a Lambda that reads documents clients send into set fields with Bedrock (Python).
- [Audit ingestion](lambdas/audit-ingestion) — a Lambda that appends queued audit metadata to DynamoDB (Python).
- [Engagement & Outreach](services/engagement-outreach) — contact history, callbacks and contact rules behind Client Memory's follow-ups.
- [Frontend](frontend) — the React CRM for Agents and Admins.

Infrastructure is Terraform under [terraform/](terraform); delivery scripts are under [scripts/](scripts).

Backend services are under `services/`, Lambda workers under `lambdas/`, and the UI under `frontend/`.

Build and test Java services independently (Java 25 and Docker required). For example, from the repository root:

```sh
mvn -f services/user-management/pom.xml verify
```

Each service builds, tests, versions and deploys independently from its own directory. See the [validation guide](docs/conventions/development-workflow.md) for component-specific checks. Client, Account and Transaction behavior runs in the one Client Management application. See [CONTRIBUTING.md](CONTRIBUTING.md) for the trunk-based workflow and CI.
