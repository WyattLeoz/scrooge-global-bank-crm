# Client Request & Case Management

Java/Spring Boot service for Gmail/manual case intake, lifecycle, classification, checklists, client context and draft replies. It integrates with Client Management and the asynchronous document reader; Agents decide and send replies.

## Case lifecycle

| From | Allowed next status |
|---|---|
| NEW | IN_REVIEW, ESCALATED, REJECTED |
| IN_REVIEW | NEEDS_INFORMATION, ESCALATED, APPROVED, REJECTED |
| NEEDS_INFORMATION | IN_REVIEW, REJECTED |
| ESCALATED | IN_REVIEW, APPROVED, REJECTED |
| APPROVED | COMPLETED |
| REJECTED, COMPLETED | none (closed, no further edits) |

ESCALATED, REJECTED and NEEDS_INFORMATION require a written reason. APPROVED also requires every checklist item to be received or marked not applicable. A flag is private to the agent who set it. Every change is recorded in the case timeline and the same transaction appends metadata-only intent to the audit outbox. The dispatcher publishes those events to the [centralized audit trail](../user-management/audit.md). Agents see only their own cases. Admins and Root Admins can read stored cases for clients in their legal entity; Agent-only actions remain restricted.

## Categories and checklists

| Category | Checklist |
|---|---|
| PERSONAL_DETAILS_CHANGE | New details stated; identity document (government-issued photo ID or passport); proof of the new details (address: bill or statement within 3 months; name: marriage certificate or deed poll) |
| TRANSACTION_DISPUTE | Transaction details; statement showing the transaction; reason for the dispute; card status |
| GENERAL_ENQUIRY | None |

The old details are not asked for: they are already on the client's record.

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

## Meeting notes

An Agent can add facts from a meeting with the case's client. **Find meetings** looks in the Agent's own Google Calendar and Fireflies and stores nothing. **Add to case** reads one transcript once, has the model pick out what matters to the case, and checks every fact in code against the transcript. Only the checked facts are stored, never the transcript. See [api](api.md#meeting-notes) for the rules and [setup](setup.md#meeting-notes) for what each Agent and the team must set up.

## Client memory

An Agent can give a meeting transcript or a few typed lines about one of their clients, outside any case. The model suggests the moments and promises worth coming back to, and code keeps only quotes found in the text and works out each date. Nothing is stored here: the Agent keeps what they choose as Client Management notes with remind-me dates. It uses the same model setting as classification. The Agent can also speak their notes: the case service signs a short-lived Amazon Transcribe streaming address and the browser streams the microphone there itself, so no audio reaches or stays in this service. See [api](api.md) for the rules.

## Component details

Spring Boot service that owns agent case requests and their lifecycle. Cases come from an agent's own Gmail (each email from one of the agent's registered clients becomes a classified case) or are created manually.

Working directory for service commands: `services/client-request-case-management/`.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
