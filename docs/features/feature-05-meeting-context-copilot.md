# Feature 5 — Meeting Context AI Copilot

Owner: **Kai Zhe (Kz)**. Status: design → implementation.
Source of truth for scope: team spec in the CS301 project doc. This file is the
engineering-facing distillation that Claude/Codex sessions should load first.

## One-line scope

For an upcoming client meeting, gather CRM + approved external context, select
only what is relevant, generate a reviewable **Smart Meeting Pack**, and keep
the agent in control of every AI output.

Pipeline:

```
Upcoming Meeting
  → Authorize agent→client
  → Gather CRM context      (profile, goals, notes, docs, history)
  → Gather external context (Gmail / Calendar / Zoom via MCP connectors)
  → Gather transaction context (Scrooge bank, read-only, summarized)
  → Select + dedupe + budget  → MeetingContextSnapshot
  → Generate Smart Meeting Pack (draft documents + source references)
  → Agent reviews / edits / regenerates / approves
  → Save outcome + sources back to the relationship record
```

## Non-negotiable invariants

These are the ones that get tested and the ones a reviewer will look for.

1. **Authorization first.** No client data is read — not even to build a
   snapshot — before the agent→client access check passes.
2. **AI output is always a draft.** No generated email, document or
   recommendation may become a client-facing action without explicit agent
   approval. There is no code path that sends to a client.
3. **Traceability.** Every generated document retains `SourceReference` rows
   pointing at the CRM records and external items that fed it.
4. **Bounded context.** The model never receives the full client record set.
   Selection, dedupe and a size budget run before the prompt is built.
5. **Graceful degradation.** Connector failure or AI failure must leave the
   agent able to prepare manually; failures are recorded as events.

## Proposed module layout

> **Team decision needed** — module name not yet agreed. Proposal follows the
> shape that `services/user-management/` actually has today: a standalone Maven
> project, `domain/` grouped into cohesive sub-packages by workflow, and
> `infrastructure/` grouped by technology.

```
services/meeting-copilot/
├── pom.xml                              ← standalone; no root aggregator exists
├── Dockerfile
├── openapi/meeting-copilot-v1.yaml
└── src/main/java/com/scrooge/crm/meetingcopilot/
    ├── MeetingCopilotApplication.java   ← ONLY file in the root package
    ├── api/
    │   ├── MeetingController.java
    │   ├── MeetingPackController.java
    │   ├── GeneratedDocumentController.java
    │   ├── dto/
    │   └── error/GlobalExceptionHandler.java
    ├── domain/
    │   ├── meeting/       Meeting, MeetingRepository, MeetingNotFoundException
    │   ├── access/        AgentClientAccessService, AccessDeniedException
    │   ├── context/       MeetingContextSnapshot, ContextItem, SourceKind,
    │   │                  ContextSelectionPolicy, ContextAssemblyService,
    │   │                  MeetingContextSnapshotRepository
    │   ├── generation/    GeneratedDocument, DocumentKind, DocumentStatus,
    │   │                  MeetingPackService, DocumentGenerationPort,
    │   │                  GeneratedDocumentRepository
    │   ├── traceability/  SourceReference, SourceReferenceRepository
    │   ├── external/      ExternalContextPort, ExternalContextItem
    │   ├── transaction/   TransactionQueryPort, TransactionSummary
    │   └── review/        DocumentReviewPolicy, DocumentReviewService
    └── infrastructure/
        ├── crm/           CrmClientDirectoryAdapter
        ├── bank/          ScroogeTransactionQueryAdapter
        ├── mcp/           McpExternalContextAdapter (+ per-connector clients)
        ├── ai/            <Tech>DocumentGenerationAdapter
        ├── security/
        └── config/
```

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

| Method | Path | Purpose |
| --- | --- | --- |
| `GET`   | `/meetings` | Upcoming meetings for the calling agent |
| `GET`   | `/meetings/{meetingId}` | Meeting detail + readiness summary |
| `POST`  | `/meetings/{meetingId}/context-snapshots` | Build/refresh the snapshot |
| `GET`   | `/meetings/{meetingId}/context-snapshots/latest` | Inspect gathered context |
| `POST`  | `/meetings/{meetingId}/meeting-packs` | Generate the Smart Meeting Pack |
| `GET`   | `/meetings/{meetingId}/meeting-packs/{packId}` | Read pack + document statuses |
| `GET`   | `/documents/{documentId}` | Read one generated document |
| `PATCH` | `/documents/{documentId}` | Agent edits the draft |
| `POST`  | `/documents/{documentId}/regenerate` | Regenerate that document |
| `POST`  | `/documents/{documentId}/approve` | Agent approves the draft |
| `GET`   | `/documents/{documentId}/sources` | Source references behind it |
| `POST`  | `/meetings/{meetingId}/follow-ups` | Generate follow-up draft from notes |

Conventions: plural resource paths, records in `api/dto/`, RFC 9457
`ProblemDetail` errors from `api/error/`, never expose an entity over HTTP,
paginated list bodies, camelCase JSON.

## Migrations

`services/meeting-copilot/src/main/resources/db/migration/`

- `V1__create_meeting_tables.sql` — `meeting`, `meeting_context_snapshot`, `context_item`
- `V2__create_generated_document_tables.sql` — `generated_document`, `source_reference`
- `V3__create_copilot_event_table.sql` — event log for generation/review/export/failure

snake_case, singular table names, `pk_`/`uq_`/`fk_`/`ck_`/`ix_` constraint prefixes,
`TIMESTAMPTZ` for every instant. Never edit an applied migration.

## Test matrix (MVP requires all of these)

| Tier | Location | What |
| --- | --- | --- |
| Unit | `test/.../domain/` | `ContextSelectionPolicy` relevance, dedupe, budget cap |
| Unit | `test/.../domain/` | `DocumentReviewPolicy` legal/illegal status transitions |
| Slice | `test/.../api/` | Permission allow **and** deny per endpoint (`@WebMvcTest`) |
| Slice | `test/.../api/` | AI-boundary: no endpoint emits a client-facing action |
| Integration | `test/.../integration/` | Source traceability survives a real round trip |
| Integration | `test/.../integration/` | One end-to-end flow, seeded CRM data, stubbed connectors |

Testcontainers + PostgreSQL, never H2. `Clock` is injected everywhere so meeting
windows and snapshot freshness are testable at exact boundaries.

## Out of scope for MVP

Building MCP itself; every external platform; autonomous financial advice;
automatic sending; fraud/anomaly models; complex product recommendation;
vector search / advanced RAG if curated context suffices.

## Open questions for the team

1. Module name and package — `meeting-copilot` / `com.scrooge.crm.meetingcopilot`?
2. Which AI provider, given AWS free-tier-only constraint?
3. Which two external sources for the MVP demo (Gmail + Calendar is the default)?
4. Does the authorization check call user-management's
   `/internal/v1/authorization-checks`, or is it duplicated locally?
5. Where does transaction summarisation live — this service, or the bank service?
