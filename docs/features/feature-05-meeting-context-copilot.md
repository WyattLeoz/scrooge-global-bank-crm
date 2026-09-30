
# Feature 5 — Meeting Context AI Copilot

Owner: **Kai Zhe (Kz)**. Status: implemented (chat conversion, Phases 11–15).
Source of truth for scope: `feature-05-source-spec.md`. This file is the
engineering-facing distillation that Claude/Codex sessions should load first.

## One-line scope

For an upcoming client meeting, gather CRM + approved external context, select
only what is relevant, and let the agent converse with an AI meeting copilot
grounded in that context - any reply can be saved as a reviewable draft
document - keeping the agent in control of every AI output.

Pipeline:

```
Upcoming Meeting
  → Authorize agent→client
  → Gather CRM context      (profile, goals, notes, docs, history)
  → Gather external context (Gmail / Calendar / Zoom via MCP connectors)
  → Gather transaction context (Scrooge bank, read-only, summarized)
  → Select + dedupe + budget  → MeetingContextSnapshot
  → Chat with the meeting copilot (grounded in the snapshot, invariant 4)
  → Agent saves a reply as a draft document (source references, invariant 3)
  → Agent reviews / edits / regenerates / approves
  → Save outcome + sources back to the relationship record
```

## Non-negotiable invariants

These are the ones that get tested and the ones a reviewer will look for.

1. **Authorization first.** No client data is read — not even to build a
   snapshot — before the agent→client access check passes.
2. **AI output is always a draft.** No chat reply, generated email, document
   or recommendation may become a client-facing action without explicit agent
   approval. There is no code path that sends to a client.
3. **Traceability.** Every generated document retains `SourceReference` rows
   pointing at the CRM records and external items that fed the conversation
   it was saved from.
4. **Bounded context.** The model never receives the full client record set.
   Selection, dedupe and a size budget run before the prompt is built.
5. **Graceful degradation.** Connector failure or AI failure must leave the
   agent able to prepare manually; failures are recorded as events.

## Module layout

Standalone Maven project mirroring `services/user-management/`: `domain/`
grouped into cohesive sub-packages by workflow, `infrastructure/` grouped by
technology.

```
services/meeting-copilot/
├── pom.xml                              ← standalone; no root aggregator exists
├── Dockerfile
├── openapi/meeting-copilot-v1.yaml
└── src/main/java/com/scrooge/crm/meetingcopilot/
    ├── MeetingCopilotApplication.java   ← ONLY file in the root package
    ├── api/
    │   ├── MeetingController.java
    │   ├── MeetingConversationController.java
    │   ├── GeneratedDocumentController.java
    │   ├── dto/
    │   └── error/GlobalExceptionHandler.java
    ├── domain/
    │   ├── meeting/       Meeting, MeetingRepository, MeetingNotFoundException
    │   ├── access/        AgentClientAccessService, AccessDeniedException
    │   ├── context/       MeetingContextSnapshot, ContextItem, SourceKind,
    │   │                  ContextSelectionPolicy, ContextAssemblyService,
    │   │                  MeetingContextSnapshotRepository
    │   ├── conversation/  MeetingConversation, ConversationMessage, MessageRole,
    │   │                  ChatService, ChatCompletionPort, ChatRequest/ChatReply
    │   ├── generation/    GeneratedDocument, DocumentKind, DocumentStatus,
    │   │                  DocumentPromotionService, GeneratedDocumentRepository
    │   ├── traceability/  SourceReference, SourceReferenceRepository
    │   ├── external/      ExternalContextPort (produces domain/context's ContextCandidate)
    │   ├── transaction/   TransactionQueryPort, TransactionSummary
    │   └── review/        DocumentReviewPolicy, DocumentReviewService
    └── infrastructure/
        ├── crm/           InMemoryClientDirectoryAdapter, InMemoryAgentClientAccessAdapter
        ├── bank/          InMemoryTransactionQueryAdapter
        ├── google/        GoogleCalendarExternalContextAdapter, GoogleGmailExternalContextAdapter
        ├── mcp/           GmailStubExternalContextAdapter
        ├── ai/            StubChatCompletionAdapter, AnthropicChatCompletionAdapter
        ├── security/
        └── config/
```

`domain/generation`'s old `MeetingPackService` (fixed two-document generation,
one LLM call per document) and its `DocumentGenerationPort` are gone.
Generation now happens turn-by-turn in `ChatService`, behind the single
`ChatCompletionPort`; `DocumentPromotionService` only packages an already-
generated reply into a `GeneratedDocument` with its `SourceReference` rows -
it makes no model call itself. `DocumentReviewService.regenerate` also calls
`ChatCompletionPort` directly (a one-turn request with no history), so there
is exactly one AI port in this service, not two.

Layering is enforced by ArchUnit, not by review — see
`services/user-management/src/test/java/.../architecture/ArchitectureTest.java`
and add equivalent rules for this module. `api → domain ← infrastructure`;
`domain` imports neither of the others. No MCP client type, no AI SDK type and
no bank HTTP client may appear outside `infrastructure/`.

Audit already exists as a pattern in user-management (`domain/audit` with an
outbox and a dispatch scheduler). **Reuse that shape** for Feature 5's event
recording rather than inventing a second one.

## Domain enums

```java
enum DocumentKind    { MEETING_BRIEF, TALKING_POINTS, FOLLOW_UP_EMAIL,
                       CLIENT_RECAP, ACTION_ITEM_SUMMARY, PROPOSAL_OUTLINE }

enum DocumentStatus  { NOT_GENERATED, GENERATING, READY_FOR_REVIEW,
                       NEEDS_REVIEW, APPROVED, GENERATION_FAILED }

enum SourceKind      { CRM_PROFILE, CRM_GOAL, CRM_NOTE, CRM_DOCUMENT_STATUS,
                       CRM_INTERACTION, BANK_TRANSACTION_SUMMARY,
                       GMAIL_THREAD, CALENDAR_EVENT, ZOOM_MEETING_NOTE }
```

`DocumentReviewPolicy` owns the legal transitions. `READY_TO_SHARE` in the spec
maps to `APPROVED` here — a document is shareable only once an agent approved it.

## API surface (draft)

All under `/api/v1`. Agent-facing only; nothing client-facing.

| Method    | Path                                                                         | Purpose                                        |
| --------- | ---------------------------------------------------------------------------- | ---------------------------------------------- |
| `GET`   | `/meetings`                                                                | Upcoming meetings for the calling agent        |
| `GET`   | `/meetings/{meetingId}`                                                    | Meeting detail + readiness summary             |
| `POST`  | `/meetings/{meetingId}/context-snapshots`                                  | Build/refresh the snapshot                     |
| `GET`   | `/meetings/{meetingId}/context-snapshots/latest`                           | Inspect gathered context                       |
| `POST`  | `/meetings/{meetingId}/conversation/messages`                              | Send a chat message, get the assistant's reply |
| `GET`   | `/meetings/{meetingId}/conversation/messages`                              | Read the conversation history                  |
| `POST`  | `/meetings/{meetingId}/conversation/messages/{messageId}/save-as-document` | Promote a reply to a reviewable document       |
| `GET`   | `/documents/{documentId}`                                                  | Read one generated document                    |
| `PATCH` | `/documents/{documentId}`                                                  | Agent edits the draft                          |
| `POST`  | `/documents/{documentId}/regenerate`                                       | Regenerate that document                       |
| `POST`  | `/documents/{documentId}/approve`                                          | Agent approves the draft                       |
| `GET`   | `/documents/{documentId}/sources`                                          | Source references behind it                    |

A follow-up email is now just a chat request the Agent promotes with
`kind=FOLLOW_UP_EMAIL` - there is no separate `/follow-ups` endpoint.

Conventions: plural resource paths, records in `api/dto/`, RFC 9457
`ProblemDetail` errors from `api/error/`, never expose an entity over HTTP,
paginated list bodies, camelCase JSON.

## Migrations

`services/meeting-copilot/src/main/resources/db/migration/`

- `V1__create_meeting_tables.sql` — `meeting`, `meeting_context_snapshot`, `context_item`
- `V2__create_generated_document_tables.sql` — `generated_document`, `source_reference`
- `V3__create_copilot_event_table.sql` — event log for generation/review/export/failure
- `V4__add_generated_document_review_columns.sql` — `edited_at`, pack/kind/version uniqueness
- `V5__create_conversation_tables.sql` — `meeting_conversation`, `conversation_message` (last slot in the spine's `V1`–`V5` range)

snake_case, singular table names, `pk_`/`uq_`/`fk_`/`ck_`/`ix_` constraint prefixes,
`TIMESTAMPTZ` for every instant. Never edit an applied migration.

## Test matrix (MVP requires all of these)

| Tier        | Location                  | What                                                                                                               |
| ----------- | ------------------------- | ------------------------------------------------------------------------------------------------------------------ |
| Unit        | `test/.../domain/`      | `ContextSelectionPolicy` relevance, dedupe, budget cap                                                           |
| Unit        | `test/.../domain/`      | `DocumentReviewPolicy` legal/illegal status transitions                                                          |
| Unit        | `test/.../domain/`      | `ChatService` persists both turns, and a throwing port yields a fallback reply, never an exception (invariant 5) |
| Unit        | `test/.../domain/`      | `DocumentPromotionService` writes `READY_FOR_REVIEW` with one `SourceReference` per contributing item        |
| Slice       | `test/.../api/`         | Permission allow**and** deny per endpoint (`@WebMvcTest`)                                                  |
| Slice       | `test/.../api/`         | AI-boundary: no endpoint emits a client-facing action                                                              |
| Integration | `test/.../integration/` | Source traceability survives a real round trip                                                                     |
| Integration | `test/.../integration/` | One end-to-end flow, seeded CRM data, stubbed connectors, real (stub-provider) chat                                |

Testcontainers + PostgreSQL, never H2. `Clock` is injected everywhere so meeting
windows and snapshot freshness are testable at exact boundaries.

## Out of scope for MVP

Building MCP itself; every external platform; autonomous financial advice;
automatic sending; fraud/anomaly models; complex product recommendation;
vector search / advanced RAG if curated context suffices.

## Open questions for the team

**Answered** — see `feature-05-build-plan.md` Phase 0 decisions (module name,
AI provider, external sources, authorization check, transaction
summarisation) and its Phase 10 "Outcomes" section (API auth, the
`ContextCandidate` naming, why "ignore" is not a status, and why Phase 9 is
still open).
