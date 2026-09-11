# User Management Microservice — Detailed Implementation Plan

This checklist turns [`docs/plan.md`](plan.md) into an executable build sequence for `services/user-management`. `docs/plan.md` remains the requirements and architecture source of truth; [`docs/CONVENTIONS.md`](CONVENTIONS.md) remains the binding code standard. If this checklist conflicts with either file, stop, reconcile the conflict in the source document, and update this checklist before writing code.

## Delivery rules

- Build only the User Management domain and its explicitly owned shared integration pieces. Never read or write another service's database.
- Keep one independently deployable Spring Boot service backed by its own Aurora Serverless v2 cluster.
- Use Java 21, Spring Boot 4.1.1, Maven, PostgreSQL, Flyway, Testcontainers, Cognito, DynamoDB, SES and Secrets Manager as already selected.
- Preserve `V1__baseline.sql`. Every schema correction starts in `V2` or later.
- Add no Cognito Plus dependency. Successful CRM login is audited when the first protected request creates the authoritative CRM session.
- Do not add the tables rejected by the final design. The finished schema has exactly seven service-owned tables.
- Treat AWS checks as unverified until executed against the deployed AWS configuration. A fake adapter proves application behavior only.
- Keep each completed task reviewable. Run the task's focused check before the milestone check; run `mvn verify` before every commit.
- Do not overwrite unrelated uncommitted work. Review the working tree before each task and retain the current in-progress scaffold changes.

## Current repository baseline — 11 September 2026

Already present:

- Spring Boot/Maven service scaffold and deterministic Docker artifact name.
- `CrmUser`, `CrmSession`, lifecycle enums, repositories and session policy.
- Initial internal authorization-check controller and M2M scope guard.
- RFC 9457 exception handler scaffold.
- `V1__baseline.sql` with `crm_user`, `crm_email_reservation` and `crm_session`.
- Unit, MVC slice and PostgreSQL Testcontainers test tiers.

Known drift to correct before extending the service:

- The implementation accepts a custom `crm_sid`; the final contract uses Cognito `subject`, `origin_jti` and `auth_time`.
- `crm_session` lacks `origin_jti` and `cognito_sub` binding.
- The authorization-check endpoint looks up a supplied UUID instead of finding or creating the session from validated token-derived fields.
- The existing schema has three of the required seven tables and lacks credential-transition fields and onboarding completion time.
- Most public workflows, Cognito/DynamoDB/SES/Secrets Manager adapters, dispatchers, reconciliation, OpenAPI and infrastructure are absent.
- The current local `mvn verify` run used Java 24.0.2. It ran 22 tests and ended with seven MVC-test context errors because Mockito could not self-attach its Byte Buddy agent. No business assertion failed. Re-establish the baseline with Java 21 before diagnosing application code.

## Milestones and dependency order

| Milestone | Tasks | Exit condition |
| --- | --- | --- |
| A. Reliable foundation | UM-001–UM-005 | Java 21 build is green; contracts and V2 schema are fixed |
| B. Security and delivery core | UM-006–UM-010 | audit/identity delivery, JWT validation and authoritative sessions work |
| C. User workflows | UM-011–UM-018 | all ordinary Feature 1 workflows and permissions work |
| D. Privileged and integration workflows | UM-019–UM-022 | root, promotion, reconciliation and audit reads work |
| E. Deployable system | UM-023–UM-027 | frontend contract, infrastructure, observability, load/security evidence and release dossier are complete |

## Task checklist

### Milestone A — Reliable foundation

- [ ] **UM-001 — Preserve the working state and establish a Java 21 baseline**
  - **Depends on:** none.
  - **Work:**
    - Record `git status --short`; distinguish tracked edits and untracked files from new implementation work.
    - Confirm the branch is `microservice/user-mgmt` or a feature branch based on it. Do not switch or discard work automatically.
    - Run `java -version`, `mvn -version` and confirm Maven uses JDK 21.
    - Run unit tests, slice tests and integration tests separately to locate failures.
    - If Mockito still fails on JDK 21, configure the supported test JVM agent explicitly and document why; do not weaken tests or production security.
    - Record Docker availability because `*IT` tests may skip when Docker is unavailable.
  - **Targets:** `pom.xml`, CI/toolchain configuration only if needed; no domain behavior.
  - **Acceptance:** all existing tests pass under Java 21, or any Docker-only skip is clearly reported; no unrelated working-tree change is lost.
  - **Verify:** `mvn -DskipITs test`; `mvn verify`; inspect Surefire/Failsafe summaries.

- [ ] **UM-002 — Create the requirements traceability matrix**
  - **Depends on:** UM-001.
  - **Work:**
    - Create `docs/USER_MANAGEMENT_TRACEABILITY.md`.
    - Add one row for every Feature 1 requirement, applicable NFR, Q&A decision and confirmed project decision.
    - Record source document, section/sheet/row, classification, owner, API/use case, implementation location, verification and status.
    - Mark Client Service responsibilities and shared infrastructure without implementing their domain behavior here.
    - Retain the Week 6 LCC06/LCC07 provenance clarification as non-blocking.
  - **Acceptance:** every behavior in `docs/plan.md` has an implementation or explicit external owner and a verification method.
  - **Verify:** review all plan headings and confirmation paragraphs against matrix rows; no `TBD` may hide a behavioral decision.

- [ ] **UM-003 — Publish the OpenAPI-first HTTP contract**
  - **Depends on:** UM-002.
  - **Work:**
    - Add `services/user-management/openapi/user-management-v1.yaml`.
    - Define public `/api/v1/...` and internal `/internal/v1/...` operations, request/response records, validation, pagination and RFC 9457 errors.
    - Cover directory/detail, self profile, creation, invitation resend, onboarding completion, disable/enable/delete, promotion, email change, password operations, MFA recovery, logout and audit reads.
    - Replace internal `sessionId` input with token-derived `subject`, `originJti`, `authTime`, `activityEligible` and `userInitiated`.
    - Document M2M authentication and the exact `user-management/authorization.check` scope.
    - Pin deleted-user behavior: normal reads return indistinguishable `404 USER_NOT_FOUND`; mutations return `409 USER_DELETED`.
    - Mark retry/idempotency headers and outcomes for commands that can be replayed.
    - Ensure no schema exposes password, TOTP, token, Cognito challenge session, recovery code or internal entity.
  - **Acceptance:** the contract expresses every route needed by the confirmed UI and integrations, and contains no `/auth/token` endpoint.
  - **Verify:** validate the YAML with an OpenAPI validator; compare operation IDs against the permission matrix and traceability matrix.

- [ ] **UM-004 — Add the forward-only V2 schema migration**
  - **Depends on:** UM-003.
  - **Work:**
    - Leave `V1__baseline.sql` byte-for-byte unchanged.
    - Add `V2__complete_user_management_schema.sql`.
    - Extend `crm_user` with `onboarding_completed_at`, `credential_transition_id`, `credential_transition_type` and `credential_transition_started_at` using rollback-compatible nullable additions.
    - Extend `crm_session` with immutable `origin_jti` and `cognito_sub`; plan the backfill/tightening sequence without inventing production values.
    - Add `audit_outbox`, `identity_command_outbox`, `email_change_request` and `promotion_transition`.
    - Add constraints for unique `origin_jti`, singleton root, irreversible deletion representation, one pending email change per user, pending proposed-email exclusivity and outbox/transition idempotency.
    - Add indexes for hot authorization lookup, active-session termination, pending dispatcher claims, audit retry, directory filters and transition status.
    - Keep passwords, codes, TOTP material, tokens, client ownership and business-domain data out of all tables.
  - **Acceptance:** exactly seven User Management tables exist after migration and all stated concurrency invariants are database-enforced where possible.
  - **Verify:** extend `SchemaMigrationIT` to inspect tables, columns, constraints and indexes and to prove each uniqueness/state constraint with real PostgreSQL.

- [ ] **UM-005 — Align JPA models, repositories and domain vocabulary with V2**
  - **Depends on:** UM-004.
  - **Work:**
    - Update `CrmSession` comments and fields to use `originJti`; remove the superseded custom-claim model.
    - Add entities/enums/repositories for the four new tables and credential-transition states.
    - Add explicit pessimistic-lock queries for affected users in ascending stable-ID order and then actor session.
    - Add repository projections for authorization without exposing entities through APIs.
    - Encode lifecycle guards: root protections, deleted terminal state, disabled re-enable eligibility, one role per user and credential-transition access denial.
    - Keep pure decisions in policies and orchestration in services under the canonical package rules.
  - **Acceptance:** Hibernate validation succeeds against V1+V2; models contain no AWS SDK type; deleted users cannot transition back through any entity method.
  - **Verify:** focused entity/policy unit tests plus a JPA/Testcontainers mapping integration test.

### Milestone B — Security and delivery core

- [ ] **UM-006 — Implement the audit domain and transactional outbox**
  - **Depends on:** UM-005.
  - **Work:**
    - Define `AuditEvent`, action/outcome enums, sanitized change values and `AuditPort`.
    - Provide one domain service that creates immutable outbox records with event ID, actor, target, action, occurrence time, outcome and correlation ID.
    - Insert business change and audit outbox in the same local transaction for successful mutations.
    - Use a separate local transaction for required denied/failed outcomes; emit nothing for no-op updates.
    - Add correlation-ID extraction/generation without logging credentials or session identifiers.
    - Add dispatcher claiming, ordered statuses, bounded retries, failure alert state and authenticated idempotent redrive.
  - **Acceptance:** a successful mutation cannot commit without its pending audit record; dispatch crashes and duplicate delivery do not lose or replace final events.
  - **Verify:** transaction rollback, crash-window, duplicate-ID, concurrent dispatcher, three-failure and redrive integration tests.

- [ ] **UM-007 — Implement the DynamoDB final-audit adapter**
  - **Depends on:** UM-006.
  - **Work:**
    - Add AWS SDK dependency and isolate all SDK types in `infrastructure/dynamodb`.
    - Use a conditional create on the immutable event ID; treat an identical existing event as idempotent success and a conflicting replacement as failure.
    - Define indexes required for administrator paging/search without client-oriented fabricated IDs.
    - Sanitize payloads before the adapter boundary and configure project-lifetime retention with no TTL.
    - Provide an in-memory/fake `AuditPort` for local tests, clearly labelled as non-AWS evidence.
  - **Acceptance:** the application cannot update/delete a final audit record through its public API or normal task-role permissions.
  - **Verify:** adapter contract tests; deployed DynamoDB conditional-write and least-privilege checks later in UM-024/UM-026.

- [ ] **UM-008 — Implement the identity-command outbox and Cognito/SES ports**
  - **Depends on:** UM-005, UM-006.
  - **Work:**
    - Define provider-neutral commands and results for user creation/resend, disable/enable, global sign-out/revoke, email activation, password/reset workflows and TOTP recovery.
    - Implement claim/retry/idempotency/uncertain-outcome state handling in `identity_command_outbox`.
    - Add `IdentityProviderPort` and `NotificationPort`; keep Cognito and SES SDK types inside their adapters.
    - Reconcile provider `AlreadyExists`, already-disabled/enabled and transient outcomes against stable CRM user ID.
    - Never persist or log temporary passwords, reset codes, challenge sessions, tokens or TOTP secrets.
  - **Acceptance:** local business state commits before external calls, and retry converges without duplicate identity or email side effects.
  - **Verify:** fake-adapter domain tests plus dispatcher integration tests for success, transient failure, uncertain success, terminal failure and replay.

- [ ] **UM-009 — Implement JWT validation and distinct human/M2M principals**
  - **Depends on:** UM-003.
  - **Work:**
    - Validate signature, issuer, expiry and `token_use=access` using cached/rotating JWKS.
    - Validate human access-token `client_id`; do not require ID-token `aud` semantics on access tokens.
    - Validate M2M issuer, expiry, configured machine client ID and exact internal scope.
    - Map each confidential app client to Client, Account or Transaction Service server-side; ignore claimed service identity in bodies.
    - Ensure the public app client cannot reach `/internal/**` and human tokens cannot satisfy the internal scope.
    - Return consistent 401/403 Problem Details without revealing token content.
  - **Acceptance:** public, internal and health boundaries match the plan, and no user bearer token is forwarded internally.
  - **Verify:** MVC slice tests for missing/wrong token type, issuer, client, scope and ID-token substitution; deployed-token tests are reserved for UM-026.

- [ ] **UM-010 — Rebuild authoritative session establishment and authorization checks**
  - **Depends on:** UM-005, UM-006, UM-009.
  - **Work:**
    - Change the internal DTO/service from UUID `sessionId` to `subject`, `originJti`, original `authTime`, `activityEligible` and `userInitiated`.
    - On first valid request, find the active user by subject, atomically create one session for `(subject, origin_jti)` and emit one `LOGIN_SUCCEEDED` outbox event.
    - Preserve original `auth_time` and never reopen an expired/terminated `origin_jti`.
    - Deny pending/disabled/deleted users, subject mismatch and any active credential transition without disclosing profile/role.
    - Make qualifying activity update monotonic and atomic with validity evaluation; final pre-commit rechecks never count as activity.
    - Serve reads from the writer/authoritative path and keep authorization decisions uncached.
  - **Acceptance:** all services observe current role/status/session on every request; concurrent first requests yield one session and one login event.
  - **Verify:** policy unit tests, repository concurrency ITs, controller slice tests and refresh-family integration test against real Cognito in UM-026.

### Milestone C — User workflows

- [ ] **UM-011 — Centralize permission and final-precommit authorization policy**
  - **Depends on:** UM-010.
  - **Work:**
    - Implement actor/target permission policies for Root Admin, Admin and Agent.
    - Apply entry authorization to every protected request.
    - Apply final authorization recheck to every authenticated user-initiated business mutation immediately before commit.
    - For local writes, lock affected user rows in ascending UUID order, then actor session, and re-evaluate actor role/status/session and target state.
    - Provide reusable guards for root, peer-admin, self-service, deleted target and protected-field cases.
  - **Acceptance:** no controller owns permission logic and every allow rule has a matching deny test.
  - **Verify:** permission-matrix parameterized unit tests and concurrent demotion/disable/write integration tests.

- [ ] **UM-012 — Implement directory, direct reads and self profile**
  - **Depends on:** UM-011.
  - **Work:**
    - Implement paginated Admin/root directory and user-detail reads.
    - Implement Agent self-only profile read.
    - Hide deleted users from lists and return the same 404 for deleted and unknown direct IDs.
    - Expose disabled status to authorized readers; omit Cognito internals, recovery state and authentication secrets.
    - Add self first/last-name updates and administrative name-edit permissions exactly as confirmed.
    - Reject role, email, status and other protected fields in generic profile payloads.
  - **Acceptance:** response schema is stable across roles and only the result set changes.
  - **Verify:** controller/service allow-and-deny tests, pagination tests and deleted/unknown equivalence tests.

- [ ] **UM-013 — Implement user creation, invitations and onboarding completion**
  - **Depends on:** UM-008, UM-011.
  - **Work:**
    - Allow Admin/root to create Agents; allow only root to create non-root Admins; reject all public registration and API root creation.
    - Normalize and reserve email atomically and create the local user as `PENDING` with audit and `CREATE_USER` identity command.
    - Configure Cognito internal username as stable CRM user ID, email alias, one-day temporary password and `FORCE_CHANGE_PASSWORD` flow.
    - Implement authorized invitation resend using `MessageAction=RESEND` and a new idempotent command.
    - Implement matching-subject onboarding completion after Cognito password setup and verified TOTP state; set `ACTIVE` and `onboarding_completed_at` once.
    - Keep partial setup pending and make repeated completion idempotent.
  - **Acceptance:** no credential enters Aurora/logs; expired invitation retains pending user and email reservation; concurrent duplicate creation cannot win twice.
  - **Verify:** service/API tests, PostgreSQL email-race IT, fake Cognito partial-failure tests and real Cognito onboarding evidence in UM-026.

- [ ] **UM-014 — Implement session-specific logout**
  - **Depends on:** UM-008, UM-010.
  - **Work:**
    - Terminate only the session resolved by current `origin_jti` and emit one logout audit record.
    - Enqueue refresh-token revocation as defense in depth; never use global sign-out for ordinary logout.
    - Keep other independent sessions valid and reject reopening the terminated family.
    - Make repeated logout idempotent without duplicating audit events.
  - **Acceptance:** logout on one device leaves another signed-in session usable.
  - **Verify:** two-session integration test, replay test and Cognito revocation integration check.

- [ ] **UM-015 — Implement disable, re-enable and irreversible soft deletion**
  - **Depends on:** UM-008, UM-011, UM-014.
  - **Work:**
    - Apply Agent and non-root Admin lifecycle permissions exactly as confirmed.
    - Reject root disable/delete on all normal paths and reject Agent lifecycle actions.
    - Disable/delete atomically changes Aurora state, terminates all sessions, audits and enqueues provider disable/global sign-out.
    - Keep Cognito profile; never call or grant `AdminDeleteUser`.
    - Allow eligible disabled users to be re-enabled with preserved identity/history and fresh password-plus-TOTP authentication.
    - Reject every restore/re-enable/mutation path for deleted users with `409 USER_DELETED`; retain email reservation.
  - **Acceptance:** disabled is reversible only by the authorized role; deleted is terminal; external failure cannot restore CRM access.
  - **Verify:** lifecycle matrix tests, root-path tests, failure injection, concurrent session tests and IAM inspection in UM-024.

- [ ] **UM-016 — Implement verified email changes**
  - **Depends on:** UM-008, UM-011, UM-015.
  - **Work:**
    - Create a 30-minute request with proposed presentation/normalized email, hashed single-use token, actor and state.
    - Reserve the proposed address and enforce one pending request per user; replacement invalidates the prior request.
    - Enforce Admin/root target permissions and root's five-minute password+MFA reauthentication window.
    - On valid confirmation, enter `APPLYING`, block session establishment, reconcile Cognito alias update, then atomically switch current email, retain old reservation, terminate all sessions, audit and notify old address.
    - On alias conflict leave the old address authoritative; make crash recovery after provider success idempotent.
    - Allow only the same original user to return to their own previously verified address through the complete flow.
  - **Acceptance:** unverified addresses never become login identifiers and neither old nor proposed addresses can be stolen concurrently.
  - **Verify:** expiry/single-use/concurrency tests, alias-conflict and crash-window tests, root freshness tests and real Cognito alias verification.

- [ ] **UM-017 — Implement password change and reset workflows**
  - **Depends on:** UM-008, UM-011, UM-015.
  - **Work:**
    - Implement authenticated self-change for Agent/non-root Admin with current password and TOTP reauthentication.
    - Implement non-enumerating forgot-password initiation and Cognito-owned one-hour reset code completion through controlled endpoints.
    - Implement administrator initiation: Admin/root for Agent; root only for non-root Admin; no ordinary root reset path.
    - Set credential-transition marker immediately before the final provider mutation and deny CRM access while populated.
    - Clear marker without terminating sessions on provider rejection; after provider success require a same-subject token with later `auth_time`, then terminate old sessions and complete audit idempotently.
    - Preserve disabled status throughout reset and never persist password or reset code.
  - **Acceptance:** no stale session survives a completed credential change and a crash cannot leave changed credentials with active CRM access.
  - **Verify:** permission, code-expiry, provider-rejection and post-success-crash tests; inspect logs/outboxes for secret absence.

- [ ] **UM-018 — Implement lost-TOTP recovery**
  - **Depends on:** UM-008, UM-011, UM-015.
  - **Work:**
    - Allow Admin/root recovery for Agent and root-only recovery for non-root Admin; reject self-authorization, peer-admin recovery and deleted users.
    - Record synthetic staff-record verification evidence without storing newly supplied untrusted identity data.
    - Set `MFA_RECOVERY`, terminate all sessions and enqueue idempotent global sign-out plus `AdminDeleteSoftwareToken`.
    - Use Cognito `MFA_SETUP`, `AssociateSoftwareToken` and `VerifySoftwareToken` challenge sessions without persisting TOTP material.
    - Keep incomplete recovery blocked; preserve `DISABLED` status after recovery until separately re-enabled.
  - **Acceptance:** the old authenticator and all prior sessions are unusable and protected access resumes only after verified new TOTP plus eligible account status.
  - **Verify:** full permission matrix, idempotency, disabled-target, incomplete-setup and real Cognito recovery checks.

### Milestone D — Privileged and cross-service workflows

- [ ] **UM-019 — Implement Agent-to-Admin promotion handover**
  - **Depends on:** UM-008, UM-011, UM-015.
  - **Work:**
    - Allow root only to create an idempotent promotion transition while retaining Agent role.
    - Add provider-neutral `ClientTransitionPort` and an authenticated Client Service adapter.
    - Call `PUT`, `GET` and compensation `DELETE /internal/v1/agent-transitions/{transitionId}` using the same transition ID.
    - Accept only assignment-block status and remaining count; never ingest client identities or business data.
    - Commit Admin role only after the block is active and remaining count is zero; cancel safely when permitted.
    - Recheck actor and target immediately before role commit and audit every state transition.
  - **Acceptance:** promotion cannot commit while the Agent owns clients or Client Service is unavailable.
  - **Verify:** stub contract tests, retry/compensation tests, stale-state concurrency tests and joint integration test with Client Service when available.

- [ ] **UM-020 — Implement private root bootstrap and emergency recovery commands**
  - **Depends on:** UM-008, UM-013, UM-018.
  - **Work:**
    - Add command-runner modes `bootstrap-root` and `recover-root` that disable the web server.
    - Bootstrap by stable server ID under the maintenance role; create pending root, reserve email, audit and enqueue Cognito creation in one transaction.
    - Make reruns/concurrent runs return the existing identity without changing credentials, email or MFA.
    - Recover only after synthetic staff verification and case reference; temporarily disable root, end sessions, remove old TOTP and require verified replacement.
    - Keep root identity/role immutable and require a distinct maintenance completion to restore eligible access.
    - Expose no HTTP equivalent and print no credentials.
  - **Acceptance:** exactly one root exists and ordinary CRM credentials cannot invoke either workflow.
  - **Verify:** command integration tests, concurrent bootstrap, partial-provider recovery, no-web-port check and deployed ECS maintenance-role test.

- [ ] **UM-021 — Implement reconciliation and durable worker operations**
  - **Depends on:** UM-007, UM-008, UM-015–UM-020.
  - **Work:**
    - Add scheduled/worker modes for audit dispatch, identity commands, email applying states and promotion transitions.
    - Claim work with database locking/lease semantics safe across multiple ECS tasks.
    - Reconcile Aurora-authoritative deleted/disabled state toward Cognito, never the reverse.
    - Alert if provider identity is missing; do not recreate automatically.
    - Recover expired claims and support authenticated redrive without changing event/command IDs.
    - Add graceful shutdown so in-flight claims become retryable.
  - **Acceptance:** every supported crash window converges or produces an actionable failed state while CRM authorization remains safe.
  - **Verify:** multi-worker concurrency IT, crash injection at each boundary and restart convergence tests.

- [ ] **UM-022 — Implement administrator-only audit reads**
  - **Depends on:** UM-007, UM-011.
  - **Work:**
    - Add paginated list, search and individual event reads against the final audit-store port.
    - Permit current Admin/root only; reject Agents including their own events.
    - Return User Management audit events only and exclude secrets/unnecessary PII.
    - Keep the API read-only with no update/delete route.
  - **Acceptance:** audit access cannot be used to retrieve client/account/transaction data or modify records.
  - **Verify:** role slice tests, adapter query tests, direct-record authorization tests and route inventory proving no mutation endpoint.

### Milestone E — Deployable system and evidence

- [ ] **UM-023 — Integrate the User Management frontend flows**
  - **Depends on:** UM-003, UM-012–UM-022.
  - **Work:**
    - Locate the shared frontend package before editing; keep frontend code outside the backend module.
    - Implement email-labelled custom login, invitation/password setup, required TOTP, reset, directory/profile, lifecycle, promotion, email-change, recovery, audit and root-permitted views.
    - After Cognito returns tokens, call the normal protected bootstrap and enter authenticated UI only after CRM session establishment succeeds.
    - Send the user-initiated header only for actual interactions; services retain route-classification authority.
    - Hide unavailable actions for usability while relying on API enforcement.
    - Add no deleted-user management or root emergency-recovery screen.
  - **Acceptance:** the confirmed role views work end to end and direct API calls cannot bypass hidden UI actions.
  - **Verify:** frontend unit/component checks plus browser journeys for every allowed/denied role combination and 30-minute inactivity behavior without warning prompts.

- [ ] **UM-024 — Provision independent infrastructure and least privilege**
  - **Depends on:** UM-007–UM-010, UM-021.
  - **Work:**
    - Add IaC for one User Management Aurora Serverless v2 cluster, credentials, security groups, subnet placement and migration deployment.
    - Add Cognito user pool/app clients/resource server using an available non-Plus tier, required TOTP, one-day temporary passwords, token revocation, refresh rotation and pre-token-generation scope suppression.
    - Add DynamoDB final audit table, SES integration, Secrets Manager references, ECS service/tasks, worker/maintenance modes, ALB forward rules and alarms.
    - Give each consuming service a distinct confidential app client and secret; never share database credentials or task roles.
    - Deny `AdminDeleteUser`; limit DynamoDB, Cognito, SES and secret access to required actions/resources.
    - Supply secret ARNs/names via environment and fetch values at runtime; define rotation refresh for the connection pool/clients.
  - **Acceptance:** the service builds, deploys and rolls back independently and no other service can connect directly to its Aurora cluster.
  - **Verify:** IaC validation/plan, image inspection, task-definition inspection, network tests and IAM allow/deny probes.

- [ ] **UM-025 — Add observability and operational controls**
  - **Depends on:** UM-021, UM-024.
  - **Work:**
    - Add structured operational logs with correlation ID and stable user ID where appropriate.
    - Add OpenTelemetry server spans and separate `CognitoIdentityProvider.<Operation>` client spans.
    - Add histograms for authorization read/activity paths, user-facing handlers and external dependencies; never aggregate precomputed percentiles.
    - Add metrics/alarms for pool exhaustion, authorization timeout, outbox backlog/failure, provider throttling and reconciliation drift.
    - Configure 30-day operational-log retention while excluding final audits, retained reservations and failed outbox entries.
    - Keep health endpoints minimal and credential/session/token data out of logs and traces.
  - **Acceptance:** operators can distinguish service time from Cognito time and detect fail-closed dependency behavior without exposing secrets.
  - **Verify:** log/trace capture tests, secret-pattern scan, retention configuration inspection and induced dependency failure.

- [ ] **UM-026 — Execute security, provider and resilience verification**
  - **Depends on:** UM-023–UM-025.
  - **Work:**
    - Test real Cognito access versus ID tokens, `client_id`, issuer, scopes, JWKS rotation, refresh-token `origin_jti`/`auth_time`, TOTP and provider disable/re-enable.
    - Inventory every public-app-client Cognito self-service API and prove protected account changes cannot bypass User Management.
    - Inspect actual CloudTrail events for supported authentication operations; retain them as operational evidence only and claim no unobserved coverage.
    - Exercise two sessions, logout, disable, demotion, credential transitions and final precommit races across services.
    - Exercise Aurora writer failover, service AZ loss, recovery, outbox restart and unavailable User Management; all protected requests fail closed.
    - Label any unexecuted cloud check as unverified with exact execution instructions.
  - **Acceptance:** no critical behavior relies on token claims, UI hiding, a fake adapter or assumed AWS semantics.
  - **Verify:** publish sanitized commands/results in the verification dossier created by UM-027.

- [ ] **UM-027 — Run performance tests and complete release evidence**
  - **Depends on:** all prior tasks.
  - **Work:**
    - Run steady-state API, login-storm, TOTP-enrolment and email handoff tests separately.
    - Exercise 100 concurrent users and 100 requests/second, including read-only and all-activity authorization paths plus the measured mutation recheck increment.
    - Check authorization p95 `<50 ms`, p99 `<150 ms`, consuming client span p95 `<60 ms`, User Management API p95 `<500 ms` and frontend render `<5 s`.
    - Seed users/TOTP outside measured runs, use provider simulators where defined and report Cognito throttle counters.
    - Update traceability statuses, OpenAPI examples, deployment/runbook, root maintenance runbook, recovery/redrive runbook and known limitations.
    - Run formatting/static checks, `mvn verify`, container build and local smoke test from a clean checkout.
    - Review `git diff --check`, the secret scan and generated artifact inventory; do not commit build outputs or credentials.
  - **Acceptance:** every mandatory traceability row is implemented and verified or explicitly marked external/unverified; the service is reproducibly buildable and independently deployable.
  - **Verify:** `mvn verify`; `docker build`; documented smoke/load commands; final requirements-to-evidence review.

## Cross-cutting acceptance matrix

Every implementation task must preserve these invariants:

| Concern | Required invariant |
| --- | --- |
| Database ownership | Only User Management connects to its Aurora cluster; cross-service work uses APIs |
| Identity ownership | Cognito owns credentials/MFA/authentication; Aurora owns CRM role/status/session validity |
| Root | One stable root; no normal delete, disable, demotion or replacement path |
| Roles | Exactly one of Root Admin, Admin or Agent; Root Admin is never API-assignable |
| Disabled/deleted | Disabled may be eligible for authorized re-enable; deleted is irreversible and hidden from normal reads |
| Email | Case-insensitive global uniqueness; current and historical addresses remain reserved as defined |
| Sessions | Unique `origin_jti`; 30-minute inactivity; eight-hour absolute limit; logout affects one session |
| Fresh authorization | Every protected request rechecks current state; every authenticated business mutation rechecks before commit |
| Audit | Business change plus local outbox are atomic; final record is immutable; no event for a no-op |
| External calls | No distributed transaction assumption; use durable idempotent commands and reconciliation |
| Secrets | No password, token, TOTP secret/response, verification/reset code or session ID in logs/audit/storage |
| Retention | Operational logs 30 days; final audits/reservations/minimal historical references persist for project lifetime |
| Availability | Authorization dependency failure denies protected access; no stale/cached positive fallback |

## Definition of done for each task

A checkbox may be marked complete only when:

1. Its code and documentation follow `docs/CONVENTIONS.md`.
2. Focused acceptance tests pass and prove both allow and deny behavior where permissions apply.
3. Required PostgreSQL behavior is tested with Testcontainers, never H2.
4. External-provider behavior is labelled fake, local emulator or real AWS evidence accurately.
5. OpenAPI and traceability entries are updated in the same task when behavior changes.
6. No secret or prohibited PII appears in source, configuration, logs, audit payloads or test fixtures.
7. `git diff --check` passes and the diff contains no unrelated accidental change.
8. `mvn verify` passes before a commit; skipped Docker/cloud checks are reported rather than presented as passing.

## Recommended first execution block

Start with UM-001 through UM-005 only. Do not begin public workflows while the test runtime, API contract, session key and schema still represent superseded decisions. Milestone A is complete only when the Java 21 baseline is green, V1 remains unchanged, V2 creates exactly seven tables, Hibernate validates the mapping, and the OpenAPI authorization-check contract uses `subject`, `originJti` and `authTime`.
