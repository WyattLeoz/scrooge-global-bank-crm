# Checkpoint 4: live-acceptance checklist

> Dated engineering reference restored from main. Its recorded results and gap inventory describe the original review, not a fresh run. Use [cloud operations](../../../cloud/operations.md) for current deployment steps and [final acceptance](final-acceptance-2026-10-27.md) for the later dated evidence.

Prepared 22 October 2026. **All checks below are pending, not executed.** Stage D approval covers
bounded local Feature 6 integration only. Use the [infrastructure-owner handoff](checkpoint-4-infrastructure-handoff.md)
for exact configuration, scopes and migration order. This checklist is a plan; it does not authorize
deployment, sync enablement, destructive testing or changes to shared accounts/infrastructure.

## Entry gate and evidence record

- [ ] Infrastructure owner supplies/reviews the handoff deliverables: approved target environment,
  compatible revisions, HTTPS connectivity, migrations, registrations, secrets, routes, human auth
  flow, runtime config, observability, operators and rollback plan. Do not use private HTTP URLs
  incompatible with current validation; transport exceptions remain unauthorized.
- [ ] Obtain separate authorization for implementation/deployment and the live acceptance window,
  including any designated worker enablement, restarts, outages, reassignment, deletion or key rotation.
  Sync remains false until specifically authorized. Do not run local reset scripts or fixture controls.
- [ ] Use designated synthetic Agent A, Agent B and Admin (Root only where needed), owned clients,
  accounts/deposits and a disposable test campaign in the actual configured legal entity. Agree
  permitted source changes and a cross-entity denial fixture with owners. Preserve unrelated data.
- [ ] Record environment, UTC/SGT times, service image digests/revisions, effective non-secret
  configuration, Flyway histories, operator/test IDs, expected/actual result and sanitized request/
  event/publication correlation IDs. Do not save tokens, codes, session storage or secret values.

Each row below needs dated evidence and a pass/fail result. Local Stage D screenshots, mocked
hosted tests or signed synthetic tokens cannot satisfy these live checks.

## Identity, session and machine boundaries

| Check | Required real systems | Expected evidence |
| --- | --- | --- |
| Real Agent/Admin sign-in and required MFA using the owner-selected supported flow | Cognito + User Management + deployed frontend | Actual provider challenge and authoritative `/api/v1/me`; correct role/status, no fixture token injection. Shared token opens Client Management and Outreach. Hosted flow, if chosen, also needs PKCE state, callback, logout and restoration checks; password-mode success does not claim hosted acceptance. |
| Token contract and scopes | Cognito + all receivers | Fresh access tokens have expected issuer/client/session claims and human Outreach read/write plus existing shared scopes. Anonymous, ID/expired/wrong-client tokens and missing scope requests are denied. Record validation outcomes without retaining tokens. |
| User/session revocation | Cognito + real User Management + Outreach | With approved synthetic identities, disabled/deleted users and terminated sessions cannot use Outreach. Check existing open page plus direct API; background profile checks do not refresh inactivity. Provider logout/refresh/session restoration must not revive a backend-revoked session. |
| Fail-closed authorization | Real User Management + Outreach | Approved dependency failure yields sanitized retryable error, never cached grant/role fallback. Recovery restores valid access. Distinguish denied user from unavailable service. |
| Machine grant/receiver registration | Cognito + User Management + Client Management | Four separate scope-specific grants succeed for the dedicated client; missing/wrong registration or scope denies. Humans/legacy clients cannot read facts; Outreach machine cannot use human/general client/promotion routes or audit reads. Existing service callers still work. |

No manual MFA recovery, password reset, email change or promotion UI acceptance is implied by login
success. Known [shared hosted-frontend gaps](verification.md#shared-hosted-frontend-gaps), especially the admin MFA body
and missing gateway promotion controls, remain separately owned. If they block provisioning or an
approved acceptance setup, stop that case for owner resolution; do not bypass authentication,
switch routes wholesale or weaken assertions.

## Publication and business acceptance

| Check | Required real systems | Expected evidence |
| --- | --- | --- |
| Pre-enable health / no publication | Deployed Outreach + its database | Sync false; no worker capture occurs. Liveness/readiness work, but missing/invalid generation causes client/count workflows to reject with sanitized `503 application/problem+json`, `Retry-After: 5`, `client-facts-unavailable`. Readiness alone is insufficient. |
| First approved sync/publication | Cognito machine grant + real Client Management + Outreach | After separately approved enablement, capture/manifest/pages traverse private HTTP application contracts over approved transport; entity/caller/count/digest/order validated, one complete publication appears. Record source `capturedAt`, publication time and source age; no direct database import. |
| Facts and queue correctness | Real Client Management + Outreach + browser gateway | Assigned clients, account types, non-deleted account count regardless of status and original non-deleted SGD deposits (including zero) match designated source data. Agent A sees own queues/profile/history; Agent B cannot read/write A's clients. No cross-entity facts/count leakage. |
| Campaign lifecycle/admin boundaries | Real User Management + Outreach + published facts | Admin preview/create/update/activate/stats and closure/reopen succeed where authorized; Agent administration and Admin agent-only operations remain denied. Counts match designated facts; existing shared client/case/meeting administrator read-only policy remains. |
| Contact, callback, history and reload | Real User Management + live Client Management access decisions + Outreach | Log external contact, persist across browser reload, refresh attempts/timeline/summary/statistics. Valid callback/closure rules hold. Follow-up eligibility uses existing same-campaign rules; do not require every contact to empty a queue. |
| Lost committed response | Same live services + approved client-side response loss only | One synthetic attempt commits, response is deliberately lost, retry uses identical body/key and returns existing result. Exactly one stored attempt/business effect; correlate with shared audit separately. Do not replay with a fresh key. |
| Reassignment | Source-owned approved real workflow + live write check + publication | Old owner write denied immediately after source commit, even before publication. Record temporary old-owner read window; publication revokes profile/attempts/timeline and refreshed cached heading/log action. New owner sees retained permitted history. Test-classpath transfer control is not evidence of live promotion/handover. |
| Source soft deletion | Real Client Management + Outreach + approved operator evidence | Live writes denied immediately; complete publication revokes profile/history/timeline (`404 client-not-found`), still denied after another fresh publication. Authorized service-owned observation confirms retained attempts, closures, events and tombstones; no direct cross-service app DB reads. Do not infer deletion from an incomplete export. |
| Stale cutoff and recovery | Approved sync interruption + source clock/wait + Outreach | With existing publication, prevent refresh only in the agreed test environment and wait until actual source age **>= 1 hour**. Do not mutate manifests/clocks or shared DB rows with fixture SQL. Queue/client-dependent and count-producing campaign operations (including pause/end and same-status requests) reject atomically with specified 503 and no effects. Deleted/inaccessible reads still deny first. Authorized restore + new complete publication recovers UI Retry and campaign operations without resets. |
| Recovery/concurrency/budgets | Approved restart/failure window + source/consumer + realistic designated volume | Interrupted capture/page/publication resumes durable original keys/cursors, partial staging never becomes live, multiple replicas publish once, normal requests remain coherent. Confirm source expiry/cleanup policy and retained receipts, pool/lock budgets, source-age/backlog alerts and safe compatible rollback. Long-duration expiry/capacity checks need an agreed window; local evidence is not shared capacity proof. |

If a safe real source reassignment workflow is unavailable, record that case as blocked by its owner.
Do not invent a production API. A missing second-entity or failure-injection window is likewise
pending evidence, not a pass or waived assertion. Previously rendered browser information cannot
be erased; acceptance concerns subsequent reads and current actions.

## Shared audit acceptance

These checks require **real User Management ingestion, its dispatcher and final audit store** in
addition to Cognito/Outreach; local outbox delivery or an ingestion 2xx alone is insufficient.

- [ ] Verify Outreach's first encrypted envelope is durably stored before sending, then follow its
  event ID through Outreach delivery, User Management ingestion/outbox and the final immutable
  audit record. Observe both services' backlog/failure states with approved operator access.
- [ ] Verify source `ENGAGEMENT_OUTREACH`, correct configured entity, actor/client/campaign attribution
  and encrypted-payload/key identifier. Audit receiver derives source from the machine identity;
  client actions require client ID; campaign actions carry no client/account/transaction ID.
- [ ] Exercise the implemented action allowlist with designated events: `OUTREACH_ATTEMPT_LOGGED`,
  `CONTACT_RULE_OVERRIDDEN`, `ENGAGEMENT_STATE_CHANGED`, `CLIENT_OUTREACH_CLOSED`,
  `CLIENT_OUTREACH_REOPENED`, `CAMPAIGN_CREATED`, `CAMPAIGN_UPDATED`, `CAMPAIGN_STATUS_CHANGED`.
  Arrange legitimate triggering data/operations for each; unexercised actions remain pending.
- [ ] Through authorized audit administration APIs, confirm intended Admin/Root visibility and Agent
  denial, correct entity isolation, and frontend source label. Shared Client Management activity
  views retain their existing source filters; do not change them to manufacture visibility.
- [ ] In an approved failure window, lose an ingestion response after commit and restart/retry the
  compatible sender: same persisted wire envelope/event ID converges on one final record, without
  conflict, duplicate event or lost history. Owner-approved rotation/redrive must reuse the original
  envelope; do not rotate keys or redrive all failed deliveries without a scoped authorization.
- [ ] Confirm unavailable ingestion/final-store dispatch creates visible durable backlog/failure,
  then delivery recovers. Verify designated User Management audit dispatcher actually runs;
  `AUDIT_DISPATCHER_ENABLED` defaults false. Preserve incompatible legacy-event conflicts for
  reconciliation; never suppress them or reassign event IDs.

## Exit gate

- [ ] Record each check's pass/fail/blocked state, evidence and responsible owner; all required live
  checks must pass before claiming the corresponding shared-environment acceptance. Do not mark
  unchecked provider/session/audit cases passed on the strength of Stage D.
- [ ] Record the final authorized sync/dispatcher disposition, remaining source age/backlog and
  ownership of monitoring/rollback. Do not assume turning sync off revokes current reads instantly.
- [ ] Confirm no unrelated data was reset and no tokens/keys/private logs entered artifacts.
- [ ] Present live results for explicit review. Shared hosted-frontend gaps remain separately tracked;
  production readiness requires its own reviewed evidence and operational approval.

Current stop point: Stage D approved; checkpoint 4 handoff/checklist prepared only. Infrastructure
owner inputs, implementation/deployment approvals, approved sync enablement and every live check
above are outstanding. No deployment/readiness claim is made.
