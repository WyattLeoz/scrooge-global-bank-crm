# Feature 6 final acceptance — 27 October 2026

Baseline: fetched GitHub `main` at `0f46c329f3c663a98fbf8d6d470adcc3df4cb74c`.
Work is isolated from the user's original frontend checkout. No AWS deployment, Terraform
apply/destroy, shared data reset or infrastructure modification was performed.

## Application behavior

- Outreach client pages reuse Client Management's transaction panel and read-only API.
  Filters reset between clients; unavailable transactions do not block contact logging.
- Transactions do not alter engagement, priority or conversion rules.
- Demo controls navigation/page is removed. Local backend demo APIs and tests remain.
- Root README describes Feature 6 and links to its service guide.
- A separate development maintenance command creates two default campaigns and a few attempts/
  callbacks for the existing synchronized synthetic clients. It runs after rollout and a source
  capture newer than client seeding, with a 20-minute wait limit. Normal startup does not seed.
- V5 adds durable completion receipts. Publication and per-client locks protect atomic writes;
  reruns preserve user edits/activity and cancelled callbacks. No Terraform configuration changed.

## Local evidence

| Check | Result |
| --- | --- |
| Frontend API type generation, lint, 125 unit tests, gateway production build | Passed; existing large-chunk warning remains |
| Outreach desktop/mobile plus Client Management transaction browser tests | 33 passed |
| Additional desktop/mobile client switching and transaction filter reset checks | 2 passed |
| Transaction UI visual review at desktop and mobile sizes | Passed; screenshots are ignored test artifacts |
| Outreach baseline units | 408 passed on main |
| Client Management baseline units | 582 passed on main |
| Client Management snapshot export and PostgreSQL 17.7 migration checks | 16 passed after Docker restart |
| Deployment orchestration, including seed placement/overrides/warnings | 54 passed |
| Final Outreach units and architecture/contract checks | 413 passed |
| Final Outreach integration suite on PostgreSQL 17.7 | 293 passed; 2 optional load tests skipped; no failures/errors |
| New integrated-development seed tests, included above | 11 passed, including the real maintenance entry point |
| Real-service gateway/browser acceptance, included above | All 11 groups passed; no browser page errors |
| Pure-domain coverage gate | Passed |
| Initial database integration attempts | Blocked by Docker Desktop disk I/O error; retried after user restarted Docker |

Commands (Java 25, Docker and installed frontend/OpenAPI dependencies):

```sh
cd frontend
VITE_API_MODE=gateway npm run validate
npm run test:e2e -- outreach.spec.ts outreach.mobile.spec.ts transactions.spec.ts --workers=2
```

The final complete backend run finished successfully at 08:39 SGT on 27 October 2026.
The unrelated repository-wide browser suite is outside this targeted regression run.

The seed checks cover Python-compatible deterministic IDs; explicit development-only command
enablement; no scheduler/HTTP server in maintenance; fresh and stale facts; source-capture
ordering; reruns; new agents; concurrent runs; per-client rollback and recovery; existing user
activity; reassignment; edited campaign dates; and preserved campaign/callback edits. The real
entry-point smoke test starts a second JVM against only its disposable PostgreSQL database.

Backend commands from the repository root:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn -pl services/engagement-outreach \
  -Doutreach.gateway.acceptance=true verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn -pl services/client-management \
  -Dit.test=OutreachSnapshotExportIT,OutreachPostgres17MigrationIT verify
python3 -m unittest discover -s scripts/deploy/tests -v
```

Adjust `JAVA_HOME` for the host. The last command requires the existing `boto3` test dependency.
The existing real-service gateway fixture uses local identity stand-ins and disables shared
audit delivery, so it cannot establish live Cognito or final shared-audit-store acceptance.

Review branch: `feat/outreach-final-ui` contains the transaction context, demo-page removal,
development seed command, V5 migration, post-rollout invocation and all verification evidence.
Use one PR from this branch to `main`. The earlier `feat/outreach-development-seed` branch is
retained as a reference and does not need a separate PR. No pull requests were created.

## AWS acceptance — pending

The available CLI credentials returned `InvalidClientTokenId`; the account could not be
identified. The user chose to defer AWS testing until the project-account login is available.
Do not use a personal lab account. No deployed image digests, runtime configuration or live
workflow results have been verified by this work.

When project access is available:

1. Select the project AWS profile and confirm its account with `aws sts get-caller-identity`.
   Coordinate the shared-dev testing window with the team; obtain the website address from
   the successful Dev Environment workflow summary.
2. Record the release commit, frontend revision, service image digests, migration results,
   effective sync setting and last complete publication's capture time/source age. A healthy
   ECS task alone does not prove client facts or workflows are ready.
3. Use real Cognito/MFA sessions for Agent A, Agent B and Admin. Use designated synthetic
   clients and test campaigns. Never inject local fixture tokens or run local reset scripts.
4. Execute the following table and record expected/actual results, SGT/UTC timestamps and
   sanitized request/event IDs. Do not retain tokens, passwords, MFA codes or credential-bearing logs.

| Test | Expected | Result |
| --- | --- | --- |
| Transactions in Client Management and Outreach | Same client, IDs, amounts, statuses and dates | Pending |
| New imported transaction, if simulator already enabled | Appears on refresh in both views; contact-based engagement unchanged | Pending |
| Contact logging and callback scheduling/cancellation | Correct queue/history/summary after reload | Pending |
| Same-body/key attempt replay | One persisted attempt | Pending |
| Admin campaign preview/create/edit/activate/pause/end/statistics | Correct eligibility, counts and agent view | Pending |
| Agent admin access and Agent B access to A's client | Denied by backend | Pending |
| Synthetic client closure/reopen | Correct contact restrictions and later eligibility | Pending |
| Shared audit delivery | Event reaches final store with correct source/entity/actor/client | Pending |
| Seed rerun after user edits/callback cancellation | No duplicate history, overwritten edits or revived callbacks | Pending |
| Removed Demo controls URL and desktop/mobile smoke | No demo operations; usable layouts | Pending |

Deployment/resume or sync enablement that applies Terraform still needs explicit approval
under `AGENTS.md`. Resume restores the saved release, so confirm its revision afterward.
AWS outage/restart/freshness-expiry tests and production readiness are separate from this
normal-flow acceptance pass. Disabled simulator checks stay pending.
