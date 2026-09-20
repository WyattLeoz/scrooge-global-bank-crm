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
