
# Feature 5 — Meeting Context AI Copilot

Owner: **Kai Zhe (Kz)**. Status: implemented (chat conversion, Phases 11–15);
Phase 18 then replaced every stand-in with a live adapter - see
`feature-05-build-plan.md`.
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
  → Gather external context (Gmail / Google Calendar via connector adapters, filtered to the
                             client's email; the only two external sources)
  → Transaction context     (not connected - no transaction service on main yet)
  → Select + dedupe + budget  → MeetingContextSnapshot (grown per tool call, not up front)
  → Chat with the meeting copilot (grounded in what its tools return, invariant 4)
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
    │   ├── MeetingConversationController.java   (legacy single-conversation routes → the default chat)
    │   ├── MeetingChatController.java           (a meeting's chats: list, open, rename, delete, messages)
    │   ├── GeneratedDocumentController.java
    │   ├── dto/
    │   └── error/GlobalExceptionHandler.java
    ├── domain/
    │   ├── meeting/       Meeting, MeetingRepository, MeetingNotFoundException
    │   ├── access/        AgentClientAccessService, AccessDeniedException
    │   ├── context/       MeetingContextSnapshot, ContextItem, SourceKind,
    │   │                  ContextSelectionPolicy, ContextAssemblyService,
    │   │                  MeetingContextSnapshotRepository
    │   ├── conversation/  MeetingConversation (= one chat), ConversationMessage, MessageRole,
    │   │                  ChatService, ChatLifecycleService, ChatCompletionPort,
    │   │                  ChatRequest/ChatReply, CitationPolicy
    │   ├── generation/    GeneratedDocument, DocumentKind, DocumentStatus,
    │   │                  DocumentPromotionService, GeneratedDocumentRepository
    │   ├── traceability/  SourceReference, SourceReferenceRepository
    │   ├── external/      ExternalContextPort (produces domain/context's ContextCandidate)
    │   ├── meeting/       Meeting, MeetingAccessService, MeetingPreparationService
    │   └── review/        DocumentReviewPolicy, DocumentReviewService
    └── infrastructure/
        ├── crm/           RestAgentClientAccessAdapter, RestClientDirectoryAdapter
        │                  (call client-/account-management with the Agent's own token)
        ├── google/        GoogleCalendarExternalContextAdapter, GoogleGmailExternalContextAdapter
        ├── ai/            AnthropicChatCompletionAdapter
        ├── security/      SecurityConfig (Cognito JWT resource server), CognitoAccessTokenValidator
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
                       GMAIL_THREAD, CALENDAR_EVENT,
                       ZOOM_MEETING_NOTE }   // retired: never produced; kept so old rows still load
```

### External sources

Gmail and Google Calendar are the only external sources, each read with the calling Agent's
own read-only connection. The only Google scopes ever requested are
`https://www.googleapis.com/auth/gmail.readonly` and
`https://www.googleapis.com/auth/calendar.readonly`. Zoom and Google Drive / Docs export were
removed (build plan, Phase 21): there is no `search_zoom` tool, no Google Docs export route, and
PDF is the only export. The model is only ever told about the CRM, transactions, Gmail and
Calendar.

**Relevance window.** Selection, the Gmail search and the Calendar query all use one window:
`relevance-lookback` (default 90 days) before to `relevance-lookahead` (default 14 days) after an
anchor. The anchor is a scheduled meeting's start, or *now* for a prep workspace (whose stored
start is only when it was opened and must not pin the window). Calendar events say their date,
start-end and time zone, and name the organizer and attendees.

**Superseded rows.** Re-fetching a source (a Gmail snippet that becomes a full body) adds a row
for the same kind + ref. Only the highest ordinal is live; older rows are *superseded* (derived,
no schema): kept so an earlier answer can preview exactly what it cited, but not counted toward
`max-items` / `max-characters` and not offered to the model again. Citations and traced sources
carry `contextItemId`.

`DocumentReviewPolicy` owns the legal transitions. `READY_TO_SHARE` in the spec
maps to `APPROVED` here — a document is shareable only once an agent approved it.

## API surface (draft)

All under `/api/v1`. Agent-facing only; nothing client-facing.

| Method    | Path                                                                         | Purpose                                        |
| --------- | ---------------------------------------------------------------------------- | ---------------------------------------------- |
| `GET`   | `/meetings`                                                                | Upcoming meetings, then prep workspaces        |
| `POST`  | `/meetings`                                                                | Open a prep workspace for one of the agent's clients |
| `GET`   | `/meetings/{meetingId}`                                                    | Meeting detail + readiness summary             |
| `GET`   | `/meetings/{meetingId}/context-snapshots/latest`                           | Inspect what the conversation has gathered     |
| `GET`   | `/connectors`                                                              | Which live connectors are configured           |
| `POST`  | `/meetings/{meetingId}/conversation/messages`                              | Send a chat message, get the assistant's reply |
| `GET`   | `/meetings/{meetingId}/conversation/messages`                              | Read the conversation history                  |
| `POST`  | `/meetings/{meetingId}/conversation/messages/{messageId}/save-as-document` | Promote a reply to a reviewable document       |
| `GET`   | `/meetings/{meetingId}/chats`                                              | List the meeting's chats, newest activity first |
| `POST`  | `/meetings/{meetingId}/chats`                                              | Open a new chat (hands back the newest while it is still empty) |
| `PATCH` | `/meetings/{meetingId}/chats/{chatId}`                                     | Rename a chat, or delete it (`archived: true`) |
| `GET`   | `/meetings/{meetingId}/chats/{chatId}/messages`                            | Read one chat's history                        |
| `POST`  | `/meetings/{meetingId}/chats/{chatId}/messages`                            | Send a message into one chat                   |
| `GET`   | `/documents/{documentId}`                                                  | Read one generated document                    |
| `PATCH` | `/documents/{documentId}`                                                  | Agent edits the draft                          |
| `POST`  | `/documents/{documentId}/regenerate`                                       | Regenerate that document                       |
| `POST`  | `/documents/{documentId}/approve`                                          | Agent approves the draft                       |
| `GET`   | `/documents/{documentId}/sources`                                          | Source references behind it                    |

A follow-up email is now just a chat request the Agent promotes with
`kind=FOLLOW_UP_EMAIL` - there is no separate `/follow-ups` endpoint.

**Chats.** A meeting can have many chats; each keeps its own history and only
that history is sent to the model, while the context the copilot has gathered
(the snapshot) stays the meeting's. The first message names a chat (≤ 40
characters, cut at a word boundary); the Agent can rename it. Deleting is
`PATCH {"archived": true}` - soft, audited as `CHAT_DELETED` (the chat's id,
never its title), one-way, and documents saved from the chat keep naming it
(`sourceChatId` / `sourceChatTitle` on the readiness list). The legacy
`/conversation/messages` routes read and write the meeting's *default* chat, which
is where every pre-multi-chat conversation was migrated (V11).

**Ownership.** Every meeting, chat and document route requires the calling Agent
to be the meeting's own Agent *and* assigned the client (403 otherwise); a chat id
that is unknown, another meeting's, or deleted is a 404, indistinguishable.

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
- `V6__add_citation_metadata.sql` — citation title / source URL
- `V7__add_meeting_prep_only.sql` — `meeting.prep_only` + one prep workspace per agent and client
- `V8__create_connector_tables.sql` — per-agent connector credentials and one-time OAuth state
- `V9__add_conversation_message_failed.sql` / `V10__add_conversation_message_citations_inferred.sql` — failure notices; "consulted" vs "relied on" sources
- `V11__add_chats_and_document_source_chat.sql` — many chats per meeting (`title`, `is_default`, `deleted_at`; the one-per-meeting constraint is dropped, a partial unique index keeps one live default), `generated_document.source_chat_id`. Roll-forward only: an older build that reads "the" conversation of a meeting breaks once a meeting has two.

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
| Unit        | `test/.../infrastructure/` | CRM, Gmail, Calendar and Claude adapters against *mocked HTTP*: allow/deny, client filtering, masking, fail-closed |
| Integration | `test/.../integration/` | End-to-end flows over real PostgreSQL with *named fakes* for CRM, calendar and model (`test/.../support/`)         |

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
