# Scrooge CRM

A CRM for a retail bank's relationship managers. Three roles sign in: **Agents** look after their own clients, **Admins** manage staff and see across clients read-only, and the **Root Admin** sets up the admins. It runs on AWS (ECS Fargate, Aurora PostgreSQL, Cognito, Bedrock), with a React frontend.

## Features

Everything below runs on the shared dev environment unless it is marked as a preview.

### Staff and sign-in ([User Management](services/user-management))

- **Sign-in with Cognito and an authenticator app.** Password reset and MFA recovery are included.
- **Team** (Admins and the Root Admin):
  - invite staff, resend invitations;
  - disable, enable and delete accounts;
  - reset a password, change an email, recover MFA;
  - promote an Agent to Admin, handing their clients to other agents first.
- **Profile and Security:** each person's own name, password and sign-in settings.
- **Every request checks access afresh.** Other services ask User Management, for each request, whether the person may act.
- **Audit log:** every change across the CRM, searchable by Admins.

### Clients, accounts and transactions ([Client Management](docs/services/client-management/README.md))

- **Clients:** Agents create and edit their own clients, record a manual identity review, and soft-delete. Admins see all clients in their legal entity, read-only.
- **Client notes:** Agents keep notes about each client and pin up to 8 short facts, such as "Best reached after 6pm", that stay in view on the client page. Admins read them. Every change is audited.
- **Bank accounts** for each client, with their lifecycle.
- **Transactions** imported every hour from the core banking system, read-only.
- Every change goes to the audit log, and each legal entity's data is kept apart.

### Client requests ([case service](services/client-request-case-management))

- **Requests come in two ways:**
  - **from Gmail:** each Agent connects their own Gmail, and an email from one of their clients becomes a case, with its attachments;
  - **by hand:** an Agent enters a request themselves.
- **Sorting:** AI (Amazon Nova Lite) puts each email into one of three categories: dispute, change of details or general enquiry. Keyword rules take over if the model is off. An unsure category is marked for the Agent to confirm.
- **Checklist per category:** what's needed before approval, such as an ID document and proof of address for a change of details, or a statement and the reason for a dispute.
- **Client context:** the client's accounts and recent transactions from Client Management, with findings worked out by fixed rules: a double charge, a failed-then-charged payment, an amount the client mentioned.
- **Meeting notes:** an Agent finds meetings with a case's client in their own Google Calendar and Fireflies, and adds one to the case. AI reads that one transcript, and code keeps only the facts it can find in it: the client's exact words with the time in the recording, amounts said, and what the Agent promised. The transcript is never stored. The notes show under checklist items, feed the client context and Draft reply, and the Agent still ticks and sends.
- **Document checks:** attachments are stored encrypted in S3, and a separate document reader (a Lambda using Nova Pro) reads each PDF or image into set fields in the background. Fixed rules then check it against the checklist item. Is it in the client's name, dated within 3 months, at the new address, unexpired, showing the disputed charge? Each check shows ✓, ✗ or "can't tell" with its evidence. The agent decides, and the page says the checks don't prove a document is genuine.
- **Draft reply:** AI writes a reply from the case's facts.
  - Checks in code stop it promising refunds, inventing amounts, revealing internal numbers, or saying a change was made.
  - When client records are unavailable, the Agent gets a standard reply instead.
  - The Agent edits the draft and sends it in the client's Gmail thread.
- **Priority rules:** each Agent orders their cases with their own rules, ranked 1, 2, 3…, such as "stolen cards first, then any client waiting over a day".
  - The Inbox shows each case's rule and why, and can be filtered and sorted by priority.
  - AI can draft rules from the Agent's own words. Nothing applies until the Agent checks and saves them, and AI never ranks a case itself.
- **Workflow:** seven statuses with fixed allowed moves, reasons required where they matter, private flags, and a full timeline of every change.
- **Who sees what:** Agents see only their own cases. Admins see all cases for clients in their legal entity, read-only.

### Data lake and Ask the lake ([lake exporter](services/lake-exporter))

- **The lake** is a de-identified copy of the CRM's data, refreshed every 15 minutes:
  - names, contact details and message text are never copied;
  - identifiers become keyed codes;
  - a client's gender, age band and postal area are blanked when too few clients share them.

  It includes how agents use Draft reply: how often, whether the AI or the standard reply wrote it, and how much agents changed it before sending. Most exports read only the rows that changed, with a full read once a day. The lake can also be queried with SQL in Amazon Athena.
- **Ask the lake** (Admins): ask a question in plain English, such as "disputes per week" or "which clients were charged twice". AI (Kimi K3) writes and runs read-only SQL.
  - The answer shows every query it ran.
  - Every number in an answer is checked against those query results before you see it.
  - Good answers can be kept as tests for the eval.

### Evals for the AI features

Each AI feature is tested against the real model over a fixed set of cases ([AI evaluation guide](docs/architecture/ai-evaluation.md)):

- **Draft reply:** safety checks, reworded emails, prompt-injection attacks, and a judge model checked against reference labels.
- **Classification:** 123 labelled emails, with the hard rule that a dispute is never filed as a general enquiry.
- **Document reading:** 32 synthetic documents, with the hard rule that no check passes where it should fail.
- **Ask the lake:** answer checks run several times per question, and a rubric judge.

The safety checks for Draft reply, classification and document reading run in CI on every pull request that changes them.

### Previews and not built yet

- **Specialist review** remains a workflow preview. Engagement & Outreach is implemented; see its [setup and acceptance guidance](docs/services/engagement-outreach/README.md) for configuration and the distinction between local and live-environment verification.

## Documentation

Start at the [documentation hub](docs/README.md) for architecture, component guides, setup, operations and [conventions](docs/conventions/README.md).

## Dev environment

Start, sign in to, test on and stop the shared AWS dev environment: **[Dev environment guide](docs/cloud/operations.md#environment-controls)**.

## Feature 6: Engagement & Outreach

Agents review client contact and transaction history, record contacts and their outcomes, and
book callbacks; contact rules (do-not-contact, cooling-off) are applied by the service.
Administrators manage outreach closures. Client and account facts synchronize from Client
Management; transactions are read directly from its API. The service still supports campaigns
and check-in workflows, but the app no longer offers them: Agents work from **Follow-ups**.
See the [Outreach guide](services/engagement-outreach/README.md) for setup and verification.

Agents also have a **Calendar** of their clients' birthdays, milestone ages (55 and 65), round years
with the bank, open callbacks and their own note reminders. It reads Client Management and the
outreach queue; it never contacts a client.

**Follow-ups** are the clients each Agent should get back to, and why:

- **Reasons:** birthdays, ages 55 and 65, years with the bank, notes and promises with a remind-me day, and callbacks booked in Outreach. Campaign calls are not follow-ups.
- **Board:** a page with Overdue, Today and This week columns. Each client shows once, as a short row with every reason, in the column of the most pressing one. On wider screens each column scrolls on its own; on a phone the columns stack and show five, then "Show more". Overview shows the most pressing five that are overdue or due today.
- **Following up:** a client's row opens a side panel with why now and their pinned facts. The Agent records how they reached them (call, email, SMS or in person) and how it went (reached, no answer, call back later, or don't contact again).
- **Saving:** the contact goes to Outreach's contact history and contact rules (with any callback booked), and the client memory reasons are marked done; with no answer they stay. An email is drafted from the reason and sent from the Agent's own Gmail. Reasons can also be snoozed to tomorrow or next week.

**Client memory** keeps what a client shares, so it comes back at the right time:

- **Add to memory:** on a client's page, or with **Debrief** in the top bar from any other page, the Agent speaks or types a few lines about a conversation, or pastes or uploads a meeting transcript (WebVTT, SRT or text, as Zoom, Teams, Google Meet and Fireflies export).
- **Speaking:** the words show as they are heard and can be corrected before reading. The browser streams the microphone to Amazon Transcribe in Singapore; no audio is recorded or kept.
- **Suggestions:** AI picks out moments in the client's life (a wedding in March, a deposit maturing on 12 December) and what the Agent promised. Each shows the words it came from, and code keeps only quotes found in the text.
- **Keeping:** the Agent ticks what to keep and can change each remind-me day. Each kept item becomes a client note, so it comes back in Follow-ups and on the Calendar. The text itself is never stored.
- **Not yet:** recording a whole meeting, and a prompt after calendar meetings.

## Components

- [User Management](services/user-management) — CRM users, sessions, authorization checks and the shared audit store.
- [Client Management](docs/services/client-management/README.md) — clients, their bank accounts, and transactions imported from core banking.
- [Client Request & Case Management](services/client-request-case-management) — client requests as cases: Gmail intake, classification, checklists, client context, Draft reply, priority rules.
- [Lake exporter](services/lake-exporter) — the de-identified data lake and the Ask the lake agent (Python).
- [Document reader](lambdas/document-reader) — a Lambda that reads documents clients send into set fields with Bedrock (Python).
- [Audit ingestion](lambdas/audit-ingestion) — a Lambda that appends queued audit metadata to DynamoDB (Python).
- [Engagement & Outreach](services/engagement-outreach) — contact history, callbacks and deterministic campaign targeting.
- [Frontend](frontend) — the React CRM for Agents and Admins.

Infrastructure is Terraform under [terraform/](terraform); delivery scripts are under [scripts/](scripts).

Backend services are under `services/`, Lambda workers under `lambdas/`, and the UI under `frontend/`.

Build and test Java services independently (Java 25 and Docker required). For example, from the repository root:

```sh
mvn -f services/user-management/pom.xml verify
```

Each service builds, tests, versions and deploys independently from its own directory. See the [validation guide](docs/conventions/development-workflow.md) for component-specific checks. Client, Account and Transaction behavior runs in the one Client Management application. See [CONTRIBUTING.md](CONTRIBUTING.md) for the trunk-based workflow and CI.
