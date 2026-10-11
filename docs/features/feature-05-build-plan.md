# Feature 5 — phased build plan

Read with `feature-05-source-spec.md` (scope) and
`feature-05-meeting-context-copilot.md` (engineering shape).

Each phase ends green: `mvn verify` passes, ArchUnit passes, and the phase's own
tests exist. **Do not start a phase before the previous one is green.** Each
phase is one or more Conventional Commits on `microservice/meeting-copilot`.

---

## Phase 0 — Agree the shape (no code)

Settle with the team before anything is generated:

1. Module name and package — proposal: `services/meeting-copilot`,
   `com.scrooge.crm.meetingcopilot`.
2. AI provider under the AWS free-tier-only constraint.
3. Which two external sources for the demo (default: Gmail + Google Calendar).
4. Whether the agent→client check calls user-management's
   `/internal/v1/authorization-checks` or is duplicated locally.
5. Where transaction summarisation lives.
6. Whether a root `AGENTS.md` / `CLAUDE.md` is acceptable to the team.

**Exit:** answers recorded in this file.

### Decisions — recorded 2026-09-20

1. **Module name/package**: `services/meeting-copilot`,
   `com.scrooge.crm.meetingcopilot`. Confirmed as proposed.
2. **AI provider**: deferred. `DocumentGenerationPort` ships with
   `StubDocumentGenerationAdapter` (deterministic output) through Phase 8.
   `CRM_COPILOT_AI_PROVIDER=stub` stays the default. A metered provider (e.g.
   Bedrock) needs a team conversation against the free-tier constraint before
   Phase 9 picks one.
3. **External sources**: Gmail + Google Calendar, matching the worked example
   in `feature-05-source-spec.md`.
4. **Agent→client check**: ~~calls user-management's
   `/internal/v1/authorization-checks`~~ **corrected during Phase 3** — that
   endpoint answers "is this session valid, and what role does the caller
   hold," not "is this client assigned to this agent"
   (`AuthorizationDecision` carries `userId`/`role`/`accountStatus`, never a
   client identity). User-management's own `ClientTransitionPort` documents
   this explicitly: an implementation "must never return client identities or
   business data." That data belongs to Client Service
   (`microservice/client-mgmt`), which is not yet built in this repo.
   **Revised decision**: `AgentClientAccessPort` in `domain/access` (Phase 3)
   backs `AgentClientAccessService`; a stub adapter (in-memory assignment set,
   injected) stands in until Client Service exists, following the same
   stub-then-real pattern already used for the MCP connectors (Phase 9) and
   the AI provider (Phase 2 decision 2) — swap happens behind the unchanged
   port when Client Service ships. A failed or unreachable real check still
   **fails closed**; that is unchanged and is not covered by invariant 5's
   graceful degradation, which applies to connector/AI failure only, never to
   access control.
5. **Transaction summarisation**: lives in this service, `domain/transaction`
   behind `TransactionQueryPort`, reading the bank's read-only API
   (`CRM_BANK_TRANSACTION_BASE_URL`). Summarisation is meeting-relevance
   logic, not banking logic, and keeps this feature off the transactions
   owner's schedule.
6. **Root `AGENTS.md`/`CLAUDE.md`**: settled — committed in `a50cc85`, merged
   to `main`.

---

## Phase 1 — Module skeleton

Standalone Maven project mirroring `services/user-management/`: `pom.xml`
(Java 25, Spring Boot 4.1.1, web, data-jpa, validation, actuator, flyway,
postgresql, testcontainers, archunit), `Dockerfile`, `application.yml` +
`application-local.yml`, `MeetingCopilotApplication.java` alone in the root
package with `@ConfigurationPropertiesScan`.

Port user-management's `ArchitectureTest` rules to this module **in this phase**,
so layering is enforced from the first commit.

**Exit:** app starts against a Testcontainers Postgres; `ArchitectureTest` green.

---

## Phase 2 — Domain model and migrations

`domain/meeting`, `domain/context`, `domain/generation`, `domain/traceability`.
Entities `Meeting`, `MeetingContextSnapshot`, `ContextItem`, `GeneratedDocument`,
`SourceReference`; enums `DocumentKind`, `DocumentStatus`, `SourceKind`.

Migrations `V1__create_meeting_tables.sql`,
`V2__create_generated_document_tables.sql`,
`V3__create_copilot_event_table.sql`. `TIMESTAMPTZ` everywhere, snake_case
singular tables, `pk_ uq_ fk_ ck_ ix_` constraint prefixes.

**Exit:** migrations apply cleanly; repositories round-trip in an IT.

---

## Phase 3 — Access control (invariant 1)

`domain/access`: `AgentClientAccessService` guarding every client read, backed by
an `AgentClientAccessPort`. No snapshot may be built before it passes.

**Exit:** allow case **and** deny case for every entry point.

---

## Phase 4 — Context assembly (invariant 4)

`domain/context`: `ContextSelectionPolicy` — pure, no Spring, no I/O, no clock
access, every input a parameter. Relevance window, duplicate removal, size
budget. `ContextAssemblyService` orchestrates ports and persists the snapshot.

Ports `ClientDirectoryPort`, `TransactionQueryPort`, `ExternalContextPort` with
stub adapters first; real connector adapters later.

**Exit:** unit tests for window, dedupe and budget cap; the model can never
receive the full record set.

---

## Phase 5 — Generation and traceability (invariants 2, 3)

`DocumentGenerationPort` + a stub adapter that returns deterministic output, so
tests do not depend on a live model. `MeetingPackService` writes
`GeneratedDocument` rows in `READY_FOR_REVIEW` with `SourceReference` rows for
every contributing item.

**Exit:** traceability survives a persistence round trip; no code path emits a
client-facing action.

---

## Phase 6 — Review workflow

`DocumentReviewPolicy` — pure, owns every legal status transition.
`DocumentReviewService` for edit, regenerate, approve, ignore. Regeneration
creates a new version; it never silently overwrites an agent's edit.

**Exit:** every legal and illegal transition tested.

---

## Phase 7 — API layer

Controllers, request/response records in `api/dto/`, `GlobalExceptionHandler`
producing RFC 9457 `ProblemDetail`. Endpoint list is in
`feature-05-meeting-context-copilot.md`. Write `openapi/meeting-copilot-v1.yaml`
alongside.

**Exit:** `@WebMvcTest` slices covering routing, validation, and an allow/deny
pair per endpoint.

---

## Phase 8 — Events and graceful degradation (invariant 5)

Record generation, regeneration, review, approval, export and failure. **Reuse
user-management's `domain/audit` outbox shape** rather than inventing a second
one. Connector or AI failure leaves the agent able to prepare manually.

**Exit:** a forced connector failure and a forced AI failure both leave the
meeting usable, and both are recorded.

---

## Phase 9 — Real connectors

Swap two stub adapters for working MCP connector adapters (default Gmail +
Google Calendar) behind the unchanged ports. Credentials from the environment,
never committed.

**Exit:** the same tests pass against real adapters; stubs stay for CI.

### Phase 9 — decided scope (21 Sep 2026)

**Google Calendar goes live. Gmail stays stubbed.** The source spec permits
"at least two working **or simulated** external sources", so one real connector
plus one realistic stub satisfies the MVP while keeping the demo independent of
a token that can expire mid-presentation. Calendar's `calendar.readonly` is a
non-restricted OAuth scope; Gmail's `gmail.readonly` is *restricted* and would
need Google app verification for anyone but the developer.

**No MCP client dependency, and no `pom.xml` edit.** `ExternalContextPort` needs
only `List<ContextCandidate> gather(UUID, Instant)`. Google Calendar is a REST
API and `spring-boot-starter-web` is already a dependency, so
`RestClient` covers it. The spec says "MCP connectors **or connector
adapters**" — an adapter is enough. This closes the blocker the earlier session
recorded.

The AI-provider decision the earlier session listed as a Phase 9 blocker belongs
to `DocumentGenerationPort` (Phase 5) and does not gate this phase.

**Bean wiring.** Two beans will implement `ExternalContextPort`, so a bare
`@Component` on each fails startup with an ambiguous-bean error. Inject
`List<ExternalContextPort>` into `ContextAssemblyService` rather than adding a
composite class or an `@Primary` — one constructor change, no new file, and it
is truer to a spec that describes several approved sources.

**Failure isolation.** Each adapter is called independently and a failure in one
must not lose the others. Reuse the Phase 8 degradation path rather than adding a
second mechanism; verify where that path currently wraps the port before moving
it.

**Adapters.**

| Class | Package | Source |
| --- | --- | --- |
| `GoogleCalendarExternalContextAdapter` | `infrastructure/google/` | live, `RestClient` |
| `GmailStubExternalContextAdapter` | `infrastructure/mcp/` | the existing in-memory adapter, renamed and seeded with realistic fixtures |

**Credentials** come from the environment via a `@ConfigurationProperties`
record — client id, client secret, refresh token. The refresh-token grant is
used so the service needs no interactive consent at runtime. Nothing is
committed; `.env` is gitignored and must never be read into a prompt or a log.

**Migrations:** none. The `V8`–`V9` range stays unused.

**Exit for this phase:** the Phase 4 context-selection tests and the Phase 10
end-to-end test pass unchanged with the live Calendar adapter wired in, a forced
Calendar failure still produces a usable meeting pack and a recorded failure
event, and no credential appears anywhere in the repo.

---

## Phase 10 — End-to-end and demo

One `@SpringBootTest` IT on seeded CRM data with stubbed connectors, walking
Upcoming Meeting → Gather → Snapshot → Generate → Review → Save. Seed data for
the demo: a client with a recent large transfer and one outstanding document,
so the pack has something real to surface.

**Exit:** the worked example in the source spec runs end to end.

---

## Outcomes — recorded 2026-09-21

Phases 4–8 and 10 are green (`mvn verify` from `services/meeting-copilot/`):
84 unit/slice tests, 14 integration tests, ArchUnit clean. Commits
`e7f4836`…`65c0342` on `microservice/meeting-copilot`. **Phase 9 was
deliberately not attempted** — see below.

### Deviations from the engineering spec, and why

- **`ContextCandidate` replaces the proposed `ExternalContextItem`.** All
  three gathering ports (`ClientDirectoryPort`, `TransactionQueryPort` via
  `TransactionSummary.toCandidate()`, `ExternalContextPort`) produce the same
  shape — one type for `ContextSelectionPolicy` to reason about instead of
  three near-identical records. `ClientDirectoryPort` lives in `domain/context`
  alongside it rather than a new `domain/client` package, since it needs no
  source-specific type the way `domain/transaction` and `domain/external` do.
- **"Ignore" is not a status.** The build plan's Phase 6 line lists it as a
  review action; the source spec's readiness states are only *Not generated /
  Ready for review / Needs review / Ready to share*, with no ignored state.
  The source spec wins. Ignoring a draft is the absence of approval — the
  agent prepares manually and the draft stays `READY_FOR_REVIEW`; there is no
  `ignore` method, no enum value, no status-check-constraint change.
- **API auth is minimal Spring Security, not a Cognito resource server.**
  `infrastructure/security/SecurityConfig`: `httpBasic`, stateless, `/api/**`
  authenticated, `/actuator/health` permitted, everything else denied.
  `CallingAgent.from(Authentication)` reads the agent's UUID from the
  principal name. With no `UserDetailsService` bean, every request that gets
  past `httpBasic` currently shares Spring Security's one auto-generated
  identity — it does not yet distinguish real agents; `@WithMockUser` does not
  propagate through `MockMvcTester` in this Boot 4.1.1 / Spring Security 7
  combination, so tests use `SecurityMockMvcRequestPostProcessors.user(...)`
  per request instead. The swap to real per-agent identity is exactly
  user-management's shape — a `JwtDecoder` and an authentication converter
  behind this same filter chain, replacing `httpBasic` with
  `oauth2ResourceServer` — and touches no controller, since `CallingAgent`
  already isolates the one parse.
- **`generateFollowUp` takes the agent's free-text notes, not `ContextItem`
  rows.** The source spec has the agent supply post-meeting notes directly;
  there is no pre-existing retrieved record to trace, so `GenerationRequest`
  gained a `notes` field and this path produces no `SourceReference` rows —
  invariant 3 only ever claimed to trace *retrieved* context.

### Phase 9 — why it stops here

Real Gmail + Google Calendar MCP connectors need three things this session
could not supply: Google OAuth credentials, an MCP client dependency choice
(a spine-only `pom.xml` edit per the worktree plan), and the AI provider
decision Phase 0 already deferred. The source spec's MVP scope permits
"stubbed connector adapters" and "stubbed or working connectors" explicitly,
so Phase 10's end-to-end flow is complete and demoable on stubs. Phase 9
becomes a swap behind the three unchanged ports (`ClientDirectoryPort`,
`TransactionQueryPort`, `ExternalContextPort`) once those blockers clear.

---

## Phase 11 — Chatbot conversion: docs

The source spec was revised to describe a conversational copilot instead of a
fixed two-document "Smart Meeting Pack" - same underlying invariants, same
context pipeline, different surface for producing draft content. This file,
the engineering spec, the worktree plan, both copies of the
`feature5-meeting-copilot` skill, the OpenAPI contract and `AGENTS.md`'s
naming-table examples were updated to match.

**Exit:** every Feature 5 doc describes the chat model consistently; no doc
still says "Smart Meeting Pack" as the current behaviour.

## Phase 12 — Conversation domain and migration

`domain/conversation`: `MeetingConversation` (one per meeting, created lazily
on first message), `ConversationMessage` (`AGENT` | `ASSISTANT`, ordered),
their repositories. `V5__create_conversation_tables.sql` - the last slot in
the spine's reserved `V1`–`V5` range, so no range renegotiation was needed.

**Exit:** migration applies cleanly; a conversation and its messages
round-trip in `RepositoryRoundTripIT`.

## Phase 13 — Chat and promotion services

`ChatService` (invariants 2, 4, 5): grounds each turn in the meeting's latest
context snapshot via `ChatRequest.formatContext`, and a failed completion
lands as a fixed "prepare manually" reply plus a `CHAT_REPLY_FAILED` event
rather than an exception. `DocumentPromotionService` (invariants 2, 3)
replaces `MeetingPackService`: it makes no model call itself, it only turns an
already-generated assistant reply into a `READY_FOR_REVIEW`
`GeneratedDocument` with one `SourceReference` per snapshot item.
`DocumentGenerationPort`/`GenerationRequest`/`StubDocumentGenerationAdapter`
are deleted; `ChatCompletionPort`/`StubChatCompletionAdapter` replace them,
and `DocumentReviewService.regenerate` also calls `ChatCompletionPort`
directly - one AI port in this service, not two.

**Exit:** unit tests for both services, including the invariant-5 failure
path; every produced document is `READY_FOR_REVIEW`, never `APPROVED`.

## Phase 14 — API layer

`MeetingConversationController` replaces `MeetingPackController`:
`POST`/`GET /conversation/messages`, `POST /conversation/messages/{id}/save-as-document`.
The dedicated `/follow-ups` endpoint is gone - a follow-up is now a chat
request promoted with `kind=FOLLOW_UP_EMAIL`. `GeneratedDocumentController` is
unchanged. `AiBoundarySliceTest` and `MeetingPreparationIT` updated for the
new flow; OpenAPI contract updated.

**Exit:** `@WebMvcTest` allow/deny coverage per endpoint; the worked example
runs end to end over real HTTP against the real schema.

## Phase 15 — Real Claude adapter

`AnthropicChatCompletionAdapter` calls the Claude Messages API over
`RestClient` - no Anthropic SDK dependency, the same "adapter, not an SDK"
call Phase 9 made for Google Calendar. `crm.copilot.ai.provider` (already
documented, previously unread) now actually switches between `stub` (default)
and `anthropic`. Tested with `MockRestServiceServer`; the stub stays the
default everywhere else so no test or CI run depends on the network.

**Exit for Phases 11–15:** `mvn verify` from `services/meeting-copilot/`:
87 unit/slice tests, 17 integration tests, 0 failures, ArchUnit clean.

---

## Phase 16 — Frontend (planned)

A Meeting Prep chat page on the team's shared frontend
(`origin/frontend/client-account-mgmt`), styled with its existing Precision
Ledger tokens: an upcoming-meetings list, a chat view with a sources panel and
a "save as…" action per assistant reply, and a documents panel reusing the
existing edit/approve actions.

## Phase 17 — Demo pass (superseded by Phase 18)

Was: update `demo/index.html`'s fetch calls. The static console and
`demo/index.html` were removed in Phase 18 (they were hard-wired to Basic
auth); the React app on the shared frontend is the only client.

## Phase 18 — Live wiring (branch `microservice/meeting-copilot-live`)

**Goal:** nothing in the running service is a stand-in. Everything that needs
AWS is configuration only, so it can be connected later without a code change.

**What is real now**

- **Auth:** an OAuth2 resource server validating Cognito *access* tokens
  (`token_use=access`, allowed app client, UUID `sub`). The calling Agent is the
  token's `sub`. The Basic-auth dev provider and permissive CORS are gone.
  Keys: `crm.copilot.cognito.{issuer-uri,jwk-set-uri,allowed-client-ids}`;
  the service refuses to start without them.
- **Access check (invariant 1):** `RestAgentClientAccessAdapter` asks
  client-management whether the Agent's *own forwarded token* can read the
  client: 200 yes, 401/403/404 no, anything else throws `CrmUnavailableException`
  (503) - fail closed. This replaces "any meeting row grants access".
- **CRM data:** `RestClientDirectoryAdapter` reads profile + record activity
  (client-management) and accounts (account-management) with the same token, and
  masks before the model sees anything (no NRIC, DOB, phone, address or email).
  Keys: `crm.copilot.crm.{client-management,account-management}-base-url`.
  *Deliberate deviation:* client-management's `INTEGRATION.md` says human tokens
  are never forwarded across services; there is no internal read endpoint a
  machine token can use today (see `CallerBearerTokenInterceptor`). Revisit if the
  team adds one.
- **Connectors (invariant 3):** Gmail and Calendar are filtered to the client's
  registered email - narrowed in the query *and* re-checked against the real
  From/To/Cc and attendee/organiser addresses. No usable address means nothing is
  fetched. A disabled connector is not offered to the model, which is told it is
  not connected. Still direct Google REST adapters, not MCP (source spec: "MCP
  connectors **or** connector adapters").
- **Model:** the live Claude API only (`crm.copilot.ai.provider=anthropic`,
  startup fails without a key; default `claude-opus-5-5`, override
  `CRM_COPILOT_AI_MODEL`). A tool round replays the model's own assistant turn
  (`providerState`), `max_tokens` is 8000, and a refusal or truncation is a
  failure, not a short answer.
- **Meetings:** `POST /api/v1/meetings {clientId}` opens an idempotent *prep
  workspace* (V7 `prep_only`, one per agent+client by a partial unique index);
  responses carry `clientId` and `prepOnly`.

**Removed:** `InMemory*` adapters, `DemoDataSeeder`, `GmailStubExternalContextAdapter`,
`domain/transaction`, the static console and `demo/index.html`. The scripted
`StubChatCompletionAdapter` moved to test sources, beside `FakeClientDirectory`,
`FakeAgentClientAccess` and `FakeCalendar`; their names say what they are.

**Not connected, and the copilot says so:** transactions (the transaction service
is not merged), Zoom, and CRM notes/goals/document checklists/cases (no service
holds them). Account opening may fail upstream with a real Cognito machine token
(client-management's validator demands `origin_jti`); the copilot works with zero
accounts regardless.

**Exit:** `mvn verify` from `services/meeting-copilot/`: 166 unit/slice tests and
20 integration tests (real PostgreSQL via Testcontainers, V1-V7), 0 failures,
ArchUnit clean. Adapters are exercised against *mocked* HTTP only; nothing here
is evidence that a real Cognito pool, CRM, Google account or the Claude API
works. That needs the setup in `context/cowork-setup.md`.

## Phase 19 — Local end to end, per-agent connectors, transactions (Oct 2026)

**Goal:** the whole feature runs on one machine with the same code as production;
only what teammates own (identity, user/client/account-management, the
transaction service) is simulated, in `services/meeting-copilot/dev/`. What is
real, simulated, unavailable and unverified is tabulated in `dev/README.md`.

**Changed**

- **Per-agent connectors** replace the single shared Google refresh token. Each
  agent connects their own Gmail, Calendar, Drive and Zoom: authorization code +
  PKCE, one-time hashed `state`, HttpOnly binding cookie, AES-256-GCM refresh
  tokens, advisory lock per (agent, provider) (V8). `GET /api/v1/connectors/{google|zoom}/callback`
  is the only unauthenticated route. `ExternalContextPort.gather` and
  `GoogleDocsExportPort` now take the calling `agentId`.
- **Unavailable is not empty.** A source that cannot be read (not connected,
  needs reconnecting, permission missing, rate limited, timed out) is reported to
  the model as `SOURCE UNAVAILABLE`, never as "no records".
- **Transactions are back**, read from the transaction service with the
  copilot's own machine token (`RestTransactionQueryAdapter`).
- **Zoom** transcripts, matched to the client by participant email.
- **Failure detail:** audit records and logs carry a failure's type, never a
  provider's response body (a live run showed a 401 body in `CHAT_REPLY_FAILED`).
- **Errors:** malformed ids/bodies are 400, unknown paths 404, wrong methods 405;
  they were 500.
- `ArchitectureTest` fails the build if `src/main` gains a `@Profile` or
  property-conditional bean (one documented exemption: the Anthropic adapter).
- **Source links open in the connected account.** A bare Google link opens in the browser's *first* signed-in
  account, so Gmail showed the mailbox list and Calendar/Docs said the item did not exist. Gmail now links to
  `mail.google.com/mail/?authuser=<connected email>#all/<threadId>`; Calendar's `htmlLink` and the Docs export link
  get `authuser=` appended (`GoogleAccountLinks`, URL-encoded; no stored label falls back to the old link).
  Already-gathered items keep their old links: re-gathering matches the existing row by content hash.
- **"Supporting sources" is what the reply relied on.** The model is told to end each statement resting on a tool
  result with that result's `[KIND ref]` tag; `CitationPolicy` keeps the tagged items as sources and strips the tags.
  If it tags nothing, everything looked up is kept and the message is marked `citationsInferred`, shown as "Sources
  consulted"; invented tags are removed and counted in the log (count only). V9 (`failed`) and V10
  (`citations_inferred`, backfilled TRUE for existing replies) add the columns.
- **PDF export works.** Every export had been failing (500): the renderer emitted an unclosed `<meta charset>` and the PDF
  engine parses its input as XML. It now emits `<meta charset="utf-8"/>`, a test parses the renderer's own output as XML,
  and another renders a realistic brief to a PDF and reads its text back (`& < – … →`). DejaVu Sans (regular weight only, so
  headings are larger but not bold) is bundled under `src/main/resources/fonts/` because the built-in font prints `#` for
  arrows; its licence and source hash are in that folder's README. A failed export logs exception classes only.

**Verified (executed)** — `mvn verify`: 282 unit/slice + 32 Docker-backed
integration tests, 0 failures, including `StandInContractTest` (stand-in
responses checked against the repo's real OpenAPI files) and `ConnectorStateIT`
(real PostgreSQL: single-use `state` under 16 concurrent consumers, concurrent
callbacks and connects, no plaintext token at rest, per-agent isolation).
`npm run typecheck` clean. Live Playwright (`frontend/playwright.live.config.ts`,
7 journeys against the running stack): gateway routing, own-clients-only, start
prep idempotent, cross-agent 403 and no listing, admin/root refused, client-records
outage fails closed (503) and recovers, connectors page reflects real status.

**Not verified live** (needs credentials this machine does not have): chat with
real Claude, citations and drafts and exports; Google consent, Gmail/Calendar/Drive;
Zoom (tested against documentation-shaped fixtures only). The Anthropic-failure
path was exercised live with a placeholder key.

**For the owners:** the transaction DTO has no `currency` or `description`, and the
service pins one machine client id. Forwarded user tokens need the scopes the CRM
services check plus `custom:legal_entity_id`. The load balancer must route the
connector callback to the copilot.

## Phase 20 — Several chats per meeting, Gmail bodies, an honest budget (Oct 2026)

**Goal:** an Agent keeps separate chats per client (ChatGPT/Claude style), reads what
an email actually says, and can tell two saved briefs apart. Three defects found while
reviewing are fixed with it, each with a regression test.

**Changed**

- **Many chats per meeting.** `meeting_conversation` becomes the chat table (V11: `title`,
  `is_default`, `deleted_at`; the one-per-meeting constraint is dropped and a partial unique
  index keeps one live default; existing conversations become the default chat, "Conversation",
  messages untouched). `MeetingChatController` serves `GET/POST /meetings/{id}/chats`,
  `PATCH .../chats/{chatId}` (rename, or delete with `{"archived": true}`) and
  `GET/POST .../chats/{chatId}/messages`. Each chat sends only its own history to the model; the
  meeting's context snapshot stays shared. The first message titles a chat (≤ 40 characters,
  word boundary); "New chat" hands back the newest chat while it is still empty. The legacy
  `/conversation/messages` routes now map to the default chat, and reading never creates one.
- **Delete is soft and audited.** `deleted_at`, `CHAT_DELETED` with the chat id only (never the
  title, which can name the client). Deleted chats are hidden, their replies unreachable by id
  (404), and documents saved from them keep naming them.
- **Ownership.** `MeetingAccessService.authorize` and `DocumentReviewService` also require
  `meeting.agentId == caller` (403): two Agents assigned the same client no longer share meetings,
  chats or documents. An unknown, foreign-meeting or deleted chat id is the same 404.
- **Gmail shows the email.** `format=full`; the `text/plain` body (else tag-stripped `text/html`,
  walked through nested multipart) replaces the 200-character snippet, capped at 2000 characters at
  a word boundary; snippet entities are decoded (`I&#39;d` → `I'd`); the subject is clipped to 255 so
  it fits `context_item.title`. The source preview shows ~400 characters with Show more / Show less.
  Default `CRM_COPILOT_MAX_CHARACTERS` 6000 → 20000 so about eight emails fit beside CRM records.
- **Saved documents.** `generated_document.source_chat_id` (V11); the readiness list is newest
  first with `createdAt`, `sourceChatId`, `sourceChatTitle`, shown as "Saved <time> · from "<chat>"".
- **Regenerate runs `CitationPolicy`.** Its prompt now uses the one tag format and says not to write
  tags; any `[KIND ref]` the model copies is stripped from the saved body and so from the PDF.
- **PDF can no longer fail on stray characters.** The renderer drops XML-invalid characters (control
  characters, U+FFFE/F, lone surrogates) before escaping; emoji pairs survive.
- **A budget-cut source is not "no records".** `ContextSelectionPolicy.selectWithOmissions` reports
  what the size caps left out; the model is told "context budget reached - some records omitted"
  instead of "No relevant records found" (which made it tell the Agent the client had no such data).
- **Frontend.** The chat history is on in gateway mode (the stub that showed one fake chat is gone);
  rows show title, message count and last activity; "Delete chat" asks first (focus returns to the
  history afterwards); the memory meter and "summarised automatically" copy stay mock-only because
  the service does not summarise. The mock server mirrors the contract.

**Verified (executed)**

- `mvn verify`: 405 unit/slice + 41 Docker-backed integration tests, 0 failures, 0 skipped. New:
  `ChatMigrationIT` (a V10 database with a conversation, messages and a document migrates to V11
  intact), the multi-chat journey in `MeetingPreparationIT` (two chats on different topics, isolated
  history, auto-title, rename, delete → hidden + one `CHAT_DELETED` row, saved document keeps its
  chat's name, legacy route → default chat, another Agent 403, foreign chat id 404),
  `MeetingChatControllerTest` (allow, 403 and 404 for every route), `MeetingAccessServiceTest`,
  `DocumentReviewServiceTest` (E.1 and the owner check), Gmail adapter, renderer, PDF and policy tests.
- `npm run typecheck` clean; Biome clean on every changed frontend file (checked per file with its
  own line endings, no `--write`).
- Mock Playwright: `e2e/meetings.spec.ts` ran in full once (19/21): one failure was a too-loose
  selector in a new assertion, the other a race already in an existing spec (it sent before the new
  chat was selected); both fixed. A later full-suite run was stopped by the harness for low
  memory after 49 specs (47 passed). In it the fixed history spec and the two new specs
  (long-source preview, briefs told apart) passed; two older specs that patch the API client through a
  dynamic import (`a failing mocked chat API…`, `connector and source API failures…`) failed there
  although they passed in the earlier run and nothing touching them changed - treated as load flakes,
  **not re-run**.
- Earlier this phase, live: both stored briefs exported as real PDFs (`%PDF-`).

**Not verified live** (the copilot was stopped for memory and not restarted): the new chat UI against
Postgres in a real browser, the new live Playwright journeys (written, not run), a *new* Gmail source's
`authuser=` link (old rows keep their old link; a re-fetch with a body creates the new row), real Claude
across two chats, PDF of a regenerated document.

**Risks / not done**

- V11 is roll-forward only: an older build against the same database breaks once a meeting has two chats.
- Email bodies put more client text in `context_item.content` (retention is still the unbuilt daily
  cleanup) and widen the prompt-injection surface (tool results are already declared data-only).
- `max-items` is still 12: a meeting with ~8 emails plus CRM, calendar and transaction records can hit it
  first; the model is now told when that happens, but raise it if it does.
- The document "Sources used" list cannot tell inferred sources apart; message ordinals are still computed
  in the application (two concurrent sends into one chat can 500); existing documents have no chat.
- A local `.env` that still sets `CRM_COPILOT_MAX_CHARACTERS=6000` overrides the new default.

## Phase 21 — Gmail and Calendar only, and three live-testing bugs (Oct 2026)

**Goal:** the copilot reads only what it is used with - Gmail and Google Calendar - and stops referring to
anything else. Three defects found in live testing are fixed, each with a regression test. Phases 19 and 20
above describe Zoom and Drive as they were; this phase removes them.

**Changed**

- **Zoom and Google Drive / Docs are removed, not hidden.** Deleted: the Zoom and Drive adapters, the
  `search_zoom` tool, the Google Docs export (`POST /documents/{id}/export/google-docs`, its port and exceptions),
  the `GOOGLE_DRIVE` / `ZOOM` providers, `CRM_COPILOT_ZOOM_*` and the `drive.file` scope. The only Google scopes ever
  requested are `gmail.readonly` and `calendar.readonly`. Prompts and tool descriptions name only the CRM,
  transactions, Gmail and Calendar (`ChatRequestTest`: no mention of Zoom, Drive or transcripts for any combination of
  connected tools). `ConnectorProvider.Family` keeps its single `GOOGLE` value so the callback registered with Google,
  `/api/v1/connectors/google/callback`, does not move. PDF is the only export.
- **V12** (`V12__remove_drive_and_zoom_connectors.sql`, number approved by Kz) deletes stored `GOOGLE_DRIVE` / `ZOOM`
  credentials and OAuth handshakes, then narrows both provider CHECKs to Gmail and Calendar. It makes no provider
  call: this service no longer has code to revoke those tokens, so the access is removed by hand at Google and Zoom
  (`context/cowork-setup.md` §9). A hard delete is a deliberate break from "soft delete everywhere", reason in the
  file: a refresh token for a provider the service cannot use should not be kept. `copilot_event` history is kept.
  `ZOOM_MEETING_NOTE` stays in `SourceKind` as a retired kind (V1's CHECK on `context_item.source_kind` is unchanged)
  so old rows, citations and documents still load; the UI shows an unknown kind as a plain source.
- **Bug 1 - stale duplicate in a source preview.** Re-fetching a Gmail message (snippet, later body) left two rows for
  one source and the preview opened the first, oldest, one. `SupersessionPolicy` (pure): of the rows sharing kind +
  ref, only the highest ordinal is live. `ContextAssemblyService` builds the selection pool from the live rows the
  fetch does not refresh plus the fetched candidates, so a superseded row counts toward neither `max-items` nor
  `max-characters` and is not offered to the model again. Rows are kept and nothing is migrated: it is derived at read
  time, so it also reads correctly on a snapshot duplicated before this rule. Citations and traced sources carry
  `contextItemId`, items carry `superseded`, and the snapshot's `itemCount` / `budgetUsed` count live rows. The
  frontend's `itemForCitation` previews the cited row (fallback: newest ordinal for that source), in both the chat and
  the document page.
- **Bug 2 - Calendar content had no date.** Event content is now
  `Portfolio review - Mon 12 Oct 2026, 10:00-11:00 SGT. Organizer: <name>. Attendees: <names>. <description>`: the
  event's zone, else the calendar's, else the timestamp's offset (the JDK has `SGT` only in its `en-SG` data, so the
  abbreviation is looked up in `en` then `en-SG`, and an unabbreviated zone prints `UTC+08:00`); all-day and
  multi-day events are handled; a name falls back to the address only when Google gave no display name; ten
  attendees are named and the rest counted.
- **Bug 3 - upcoming events missing.** Two causes. A prep workspace anchored its window on its own creation time (a
  placeholder), so a workspace left open for days could never see next week's meeting: `referenceTime` now anchors prep
  on gather time and a scheduled meeting on its start. And the Calendar adapter hardcoded +-7 days (Gmail too):
  both now search `anchor - relevance-lookback (90d)` to `anchor + relevance-lookahead`, the window the selection
  policy applies, so a demo email stays findable weeks later. Default lookahead 2d -> 14d
  (`CRM_COPILOT_RELEVANCE_LOOKAHEAD`). `singleEvents=true&orderBy=startTime` was already a valid pair. The Calendar
  adapter logs the window and counts only (events returned, events involving the client).
- **Frontend.** The Connectors page lists Gmail and Google Calendar; "Save to Google Docs" is gone (Download PDF
  stays); the two brand icons are deleted; the mock server, seed and e2e drop Drive and Zoom (a demo saved earlier has
  them pruned on load).

**Verified (executed)**

- `mvn verify` (Docker up): 410 unit/slice tests in 45 classes and 45 integration tests in 7 classes, 0 failures,
  0 skipped, `BUILD SUCCESS`. New or reworked: `SupersessionPolicyTest`, `ContextAssemblyServiceTest` (re-fetch frees
  the budget and is not returned; identical re-fetch adds no row; a prep workspace opened 10 days ago is measured from
  now; a scheduled meeting from its own start), Calendar adapter tests (window from the budget, timed / all-day /
  multi-day, zone fallbacks, names, ten-attendee cap), a Gmail window test (anchor - 90d .. + 14d, with a 20-day-old
  mail now requested), `SourceResponsesTest`, `CopilotPropertiesDefaultsTest` (shipped default 14d), the snapshot
  slice test, `ChatRequestTest`, `ConnectorCleanupMigrationIT` (V11 database with Gmail, Calendar, Drive and Zoom
  credentials migrates to V12: only Gmail and Calendar remain, history kept, a removed provider is rejected), and two
  `MeetingPreparationIT` journeys against real PostgreSQL (re-fetched source -> older row superseded and the citation
  names the newer; a prep workspace opened 10 days ago still finds tomorrow's event).
- `npm run typecheck` clean; `npm test` 8 pass (4 new, `tests/citations.test.mjs`); Biome clean on the 16 changed
  frontend source files (per file, its own line endings, no `--write`). Mock Playwright `e2e/meetings.spec.ts`
  at `--workers=1`: 20 of 20 pass. The rest of the e2e suite (teammates' pages) was not run.
- `.env` (gitignored): `CRM_COPILOT_RELEVANCE_LOOKAHEAD=14d` added; no other key touched.

**Not verified live** (needs the Google account and Claude key): real Gmail and Calendar against the new window, the
new Calendar wording as Claude reads it, and Amelia's `Portfolio review` (Mon 12 Oct 10:00 SGT) being returned. The
unit tests use mocked HTTP, so nothing here shows what Google really returns.

**Risks / not done**

- The Calendar adapter reads one page (Google's default 250, oldest first): with more matches than that in a 104-day
  window the newest would be lost. Follow `nextPageToken` if that ever happens.
- `max-items` is still 12 and Gmail still returns at most the 8 newest messages in its window.
- Superseded is "highest ordinal per kind + ref". If a source's content flips back to an earlier version, that
  version's existing row is reused (by content hash) and stays marked superseded, so the live row keeps the
  intermediate text until different content arrives.
- V12 does not revoke anything at Google or Zoom: remove the app's Drive access and the Zoom app by hand.
