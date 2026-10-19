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
| GET | `/` | List my cases (`status`, `category`, `flagged`, `page`, `size` up to 100) |
| GET | `/{caseNumber}` | Case plus timeline |
| PATCH | `/{caseNumber}` | Edit details (not when closed) |
| POST | `/{caseNumber}/status` | `{targetStatus, reason}` |
| PUT / DELETE | `/{caseNumber}/flag` | Flag / unflag for me |

| POST | `/{caseNumber}/category/confirm` | Confirm an automatic category |
| PUT | `/{caseNumber}/requirements/{code}` | `{status, attachmentId, note}` for one checklist item |
| POST | `/{caseNumber}/replies` | `{body}`: reply to the client in their Gmail thread |
| GET | `/{caseNumber}/attachments/{id}` | Download an attachment (streamed from Gmail) |
| POST | `/{caseNumber}/attachments/{id}/reading` | Read (or re-read) the text in an attachment |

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
