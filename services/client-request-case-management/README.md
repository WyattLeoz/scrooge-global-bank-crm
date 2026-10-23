# Client Request & Case Management Service

Spring Boot service that owns agent case requests and their lifecycle. Cases come from an agent's own Gmail (each email from one of the agent's registered clients becomes a classified case) or are created manually.

## Case lifecycle

| From | Allowed next status |
|---|---|
| NEW | IN_REVIEW, ESCALATED, REJECTED |
| IN_REVIEW | NEEDS_INFORMATION, ESCALATED, APPROVED, REJECTED |
| NEEDS_INFORMATION | IN_REVIEW, REJECTED |
| ESCALATED | IN_REVIEW, APPROVED, REJECTED |
| APPROVED | COMPLETED |
| REJECTED, COMPLETED | none (closed, no further edits) |

ESCALATED, REJECTED and NEEDS_INFORMATION require a written reason. APPROVED also requires every checklist item to be received or marked not applicable. A flag is private to the agent who set it. Every change is recorded in the case timeline. A case is visible only to its assigned agent; anyone else gets 404.

## API (`/api/v1/cases`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/` | Create a case |
| GET | `/` | List my cases (`status`, `category`, `flagged`, `priority` (a rule number, or 0 for none), `sort` (`newest` or `priority`), `page`, `size` up to 100) |
| GET / PUT / DELETE | `/priority-rules` | My priority rules; PUT `{rules}` replaces them in order, DELETE goes back to the defaults |
| POST | `/priority-rules/draft` | `{instruction, current}`: rules the AI wrote from my words, for me to check; nothing is saved |
| GET | `/{caseNumber}` | Case plus timeline |
| PATCH | `/{caseNumber}` | Edit details (not when closed) |
| POST | `/{caseNumber}/status` | `{targetStatus, reason}` |
| PUT / DELETE | `/{caseNumber}/flag` | Flag / unflag for me |

| POST | `/{caseNumber}/category/confirm` | Confirm an automatic category |
| PUT | `/{caseNumber}/requirements/{code}` | `{status, attachmentId, note}` for one checklist item |
| POST | `/{caseNumber}/replies` | `{body}`: reply to the client in their Gmail thread |
| GET | `/{caseNumber}/attachments/{id}` | Download an attachment (streamed from Gmail) |
| POST | `/{caseNumber}/attachments/{id}/reading` | Read (or re-read) the text in an attachment |
| GET | `/{caseNumber}/client-context` | The client's profile, accounts, last 90 days of transactions with rule-based findings, and their other cases |
| POST | `/{caseNumber}/reply-draft` | A suggested reply for the agent to edit; nothing is sent or stored |

Gmail (`/api/v1/mailbox`): `GET /` status, `POST /connect`, `GET /callback` (Google's redirect), `POST /disconnect`, `GET`/`PUT /preferences`, `POST /fetch`.

Errors use RFC 9457 problem details.

## Categories and checklists

| Category | Checklist |
|---|---|
| PERSONAL_DETAILS_CHANGE | New details stated; identity document (NRIC or passport); proof of the new details (address: bill or statement within 3 months; name: marriage certificate or deed poll) |
| TRANSACTION_DISPUTE | Transaction details; statement showing the transaction; reason for the dispute; card status |
| GENERAL_ENQUIRY | None |

The old details are not asked for: they are already on the client's record.

## Gmail intake

Each agent connects their own Gmail (scopes `gmail.readonly` and `gmail.send`). A fetch reads mail matching the agent's fetch settings, turned into a Gmail search query (nothing is changed in Gmail). An email becomes a case only when its sender matches a client Client Management lists for that agent. A later email in the same thread from that client is added to the open case, and a case in NEEDS_INFORMATION returns to IN_REVIEW. Gmail message ids are unique, so fetching twice never duplicates a case. Attachments are not copied: only their description is stored and the file is streamed from Gmail on download.

Setup: create a Google OAuth client (web application) with the Gmail API enabled, and register `{CRM_GMAIL_REDIRECT_BASE_URL}/api/v1/mailbox/callback` as a redirect URI (locally `http://localhost:5173/api/v1/mailbox/callback`, through the Vite proxy). Set `CRM_GMAIL_GOOGLE_CLIENT_ID`, `CRM_GMAIL_GOOGLE_CLIENT_SECRET`, `CRM_GMAIL_REDIRECT_BASE_URL`, `CRM_GMAIL_FRONTEND_BASE_URL` and `CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY` (`openssl rand -base64 32`). Without them Gmail is reported as not configured and everything else works.

## Reading attachments

With `CRM_DOCUMENTS_PROVIDER=textract` (on in dev; `none`, the default, reads nothing), every new attachment is read at fetch time with Amazon Textract `DetectDocumentText` in `CRM_DOCUMENTS_REGION`. Only JPEG, PNG, TIFF and single-page PDF files up to `CRM_DOCUMENTS_MAX_BYTES` (5 MB) are sent; the file is fetched from Gmail and sent as bytes, never stored. From the text the service guesses the document type (identity document, proof of address, statement, other), picks out NRIC/FIN (stored masked, e.g. `S****567D`), name, address, dates and amounts, and suggests the checklist item on that case it seems to satisfy. The agent decides: nothing is ticked automatically. A failed read (for example Textract throttling) can be retried from the case page. Tampering checks are not part of this.

## Client context and reply drafts

The case page's **Client** card reads Client Management live, with the agent's own token, so Client Management decides which clients the agent may see. Nothing is copied into this service.
- **What it reads:** the profile, accounts and up to 300 transactions from the last 90 days, plus this client's other cases from our own database (an agent's own cases; all of them for an administrator).
- **Findings, from fixed rules rather than a model:**
  - transactions matching amounts the client wrote (S$89.90, SGD 1,234.50, $320, 2450.00);
  - the same amount charged twice within 10 minutes;
  - a failed payment followed by a completed one for the same amount within 30 minutes;
  - a payment pending more than 5 days.
- **When records can't be shown,** the status says why: `NOT_LINKED` (a typed-in client reference, not a client ID), `NOT_VISIBLE` (Client Management answers 403 or 404), or `UNAVAILABLE` (no answer).

**Draft reply** builds a reply from the latest client email, the category, the checklist items still pending (in client-facing wording), the findings, up to 10 relevant transactions and earlier cases.
- **Who writes it:** with `CRM_CLASSIFICATION_PROVIDER=bedrock` the same Bedrock model writes it (700 tokens, temperature 0.3), instructed to use only those facts and never promise a refund or outcome. Otherwise, or if the model fails, a template per category is used.
- **Checks on every draft:** long numbers and NRICs are masked, and warnings are listed for anything to double-check. Only failure types are logged, never the prompt.
- **Each use is recorded** (`reply_draft_use`): who wrote it (the model, or the standard reply and why: `records-unavailable`, `model-off`, `model-failed`, `claimed-outcome`) and how many warnings it had. When the agent then sends a reply on the case, their latest unsent draft records the reply and how much of the draft it changed, by words (0 = sent as written, 100 = nothing kept). The draft's text is kept only to measure that; the lake exports everything else, never the text.

**Local testing:** set `CRM_CLIENT_MANAGEMENT_LOCAL_IDENTITY=agent.active-assigned` (local profile only) and run Client Management with its `local-console` profile. Calls then use that preset's `X-CRM-Local-Identity` header instead of a token.

## Priority rules

Each agent orders their own open cases with their own rules (`priority_rule_set`, one row per agent; agents start from built-in defaults).

- **A rule is a name and conditions that must all hold:**
  - category or status;
  - words in the email: the subject, the request, or the client's latest email;
  - hours the client has waited for a reply;
  - days open, or days with no change;
  - an amount the email mentions (S$, SGD or $);
  - whether the category is confirmed, and whether the agent flagged the case.
- **Priority is the number of the first rule a case matches**, checked from the top, and worked out each time cases are read. The same case at the same moment always gets the same priority, and the response says which rule matched and why ("the email mentions \"stolen\""). Closed cases, and cases no rule matches, have none.
- **The AI only writes rules.** `POST /priority-rules/draft` sends the agent's words and their current rules to the classification model, which answers in the fixed rule format. Its answer is validated like a hand-written rule set and sent back once if invalid. Nothing is saved until the agent saves.
- **Administrators** have no rules; their read-only lists are newest first.

## Classification

`CRM_CLASSIFICATION_PROVIDER=bedrock` uses Amazon Bedrock's Converse API, so any Bedrock model works by changing `CRM_CLASSIFICATION_MODEL_ID` (for example `amazon.nova-lite-v1:0`) and `CRM_CLASSIFICATION_REGION`. AWS credentials come from the default chain (the task role when deployed). The model's answer is validated (JSON, known category, confidence 0 to 1); an unusable answer is retried once, then keyword rules decide. Keyword answers and answers below `CRM_CLASSIFICATION_MIN_CONFIDENCE` (0.6) are marked for the agent to confirm. With `keywords` (the default) no model is called.

## Authentication

* Deployed profiles: a Cognito access token is required; its `sub` is the agent id (`CRM_COGNITO_ISSUER_URI`).
* `local` profile only: the agent id is read from the `X-Agent-Id` header. Never enable this profile in a deployed environment.

Agent-to-client assignment is not checked yet (`StubAgentClientAccessAdapter` allows everything) until Client Management provides it.

## Run locally

With Docker (Postgres and the API, one command):

```
cd services\client-request-case-management
docker compose up --build
```

Stop with `docker compose down` (add `-v` to also wipe the data). The API is on port 8085, Postgres on 5433. Swagger UI is at `/swagger-ui.html`.

Without Docker for the API itself (needs Java 25 and the database above running):

```
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

## Tests

```
mvn test      # unit and slice tests, no Docker
mvn verify    # adds *IT tests that use Testcontainers (Docker required)
```
