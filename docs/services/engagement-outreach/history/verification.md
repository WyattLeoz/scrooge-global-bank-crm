# Feature 6 verification

> Dated engineering reference restored from main. Its recorded results and gap inventory describe the original review, not a fresh run. Use [cloud operations](../../../cloud/operations.md) for current deployment steps and [final acceptance](final-acceptance-2026-10-27.md) for the later dated evidence.

Recorded local results through 22 October 2026, consolidated on 23 October 2026. This cleanup
reruns documentation checks only. It does not rerun application suites or establish deployment
readiness. Original detailed reports/screenshots remain in Git history before this cleanup.

## Latest PostgreSQL 17.7 verification

| Suite | Executed | Failures/errors | Skipped |
| --- | ---: | ---: | ---: |
| Outreach units | 405 | 0 | 0 |
| Outreach integration | 281 | 0 | 2 optional load cases |
| Client Management units | 623 | 0 | 0 |
| Client Management Feature 6 integration | 16 | 0 | 0 |

All 11 real-service gateway/browser groups passed; Outreach's coverage gate passed. Runtime
assertions reported `server_version_num=170007` for source and consumer in both real HTTP and
browser fixtures. The Client Management integration run selected only `OutreachSnapshotExportIT`
and `OutreachPostgres17MigrationIT`; unrelated shared suites were not executed in that run.

The pinned multi-platform image digest, resolved from `postgres:17.7-alpine`, is
`sha256:bb377b7239d2774ac8cc76f481596ce96c5a6b5e9d141f6d0a0ee371a6e7c0f2`.
Tests use digest-only syntax for Boot/Testcontainers compatibility; Compose uses tag plus digest.
Executed platform: Docker Desktop Linux arm64, Java 25. No live Aurora acceptance is implied.

Fresh migrations and V2→V4 Outreach / V18→V19 Client Management upgrade tests passed while
preserving existing rows. No production SQL or applied migration checksum needed changing.
Compose uses a new `engagement-outreach-postgres-17-7` volume mounted at
`/var/lib/postgresql/data`; its sentinel persisted across container recreation. All six
pre-existing volumes were retained. Never mount PostgreSQL 18 files into PostgreSQL 17 or delete
old volumes to perform a downgrade. Use separately reviewed logical export/import if data is needed.

From the repository root with Java 25 and healthy Docker:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn -pl services/engagement-outreach \
  -Doutreach.gateway.acceptance=true verify
JAVA_HOME=/opt/homebrew/opt/openjdk@25 mvn -pl services/client-management \
  -Dit.test=OutreachSnapshotExportIT,OutreachPostgres17MigrationIT verify
```

Adjust JAVA_HOME for the host. Reports are generated under each service's `target/surefire-reports`
and `target/failsafe-reports`; gateway artifacts are in Outreach's `target/stage-d-browser`.
Do not commit generated tokens, credential-bearing logs or runtime connection files.

## What the integration checks establish

- Signed machine routes/scopes, human/machine separation, entity denial and existing authorization.
- Immutable source paging, exact account aggregates, zero deposits, receipt expiry and cleanup.
- Lost-response retries, same-key replay, staging rollback, restart recovery and atomic publication.
- Reassignment, deletion/absence and reappearance while preserving attempts, closures and audit.
- Missing/stale snapshots, the exact one-hour cutoff, long-operation rollback and coherent reads.
- Real Client Management HTTP source plus real Outreach consumer in separate disposable databases.
- Browser queues, campaign administration, contact/history, lost-response replay, reassignment,
  soft-deletion denial, stale controls/recovery and mobile rendering through the gateway.

Cognito issuance and User Management identity/authorization responses are local stand-ins. Audit
outbox/envelope tests execute, but the browser fixture disables shared-audit delivery. Source
ownership transfer uses a test-classpath-only control; it does not prove the promotion UI workflow.

## Earlier frontend and manual-fixture checks

Stage D recorded passing typecheck, lint, gateway build, 120 frontend units and 39 existing mock
browser journeys. The interactive fixture had seven passing control groups with no uncaught page
errors, covering identities, protected controls, contact/deletion, reassignment, recovery and cleanup.
The manual fixture guide and browser checklist are in Git history before this cleanup.

## Shared hosted-frontend gaps

The separate hosted-component suite remains **35 passed / 37 failed**. All failed identities also
reproduced on pre-Stage-D baseline `b1994afd`, so none is a Feature 6 regression. They block a claim
that the full hosted frontend is verified. Each case is counted once, by its first observed cause:

| Cause | Cases | Kind | Proposed owner |
| --- | ---: | --- | --- |
| Tests expect a role-specific landing page; callbacks with `returnTo: '/app'` open the overview | 17 | Test/setup mismatch | Shared frontend auth/router owner |
| Blank-name save expects an enabled button; `ProfilePage` disables it with no field message | 2 | Test mismatch plus UX decision | Profile frontend owner |
| Email completion assumes controls the active profile/team screens don't expose | 2 | Missing workflow integration | User Management frontend owner |
| MFA recovery: frontend sends `{verificationReference}`, backend requires `{identityVerified:true}` | 2 | **Confirmed contract defect** | User Management frontend and identity owners |
| Promotion: gateway Start is disabled; no server-backed refresh/transfer UI (alternate `TeamMemberPage` is unrouted) | 11 | **Confirmed capability gap** | Team/promotion owner, with User and Client Management |
| Admin password reset lacks the tested shareable success panel | 1 | Test mismatch plus missing guidance | User Management frontend owner |
| Team deletion doesn't show the command reference/Done panel | 2 | Test mismatch plus receipt visibility | Team lifecycle owner |

Fix test setup without dropping security or business assertions. Keep typed deletion confirmation,
live ownership checks and role restrictions; don't loosen MFA validation or enable promotion
speculatively. The full case-by-case triage is in Git history before this cleanup.

## Remaining acceptance

Synchronization stays off by default. PostgreSQL 17.7 compatibility is locally verified for
Feature 6, not for every shared-service test suite. Live Aurora/restricted-role migration wiring,
real Cognito sessions, deployed User Management, shared-audit final-store delivery, transport and
representative capacity remain subject to the [live checklist](checkpoint-4-live-acceptance.md)
and [infrastructure handoff](checkpoint-4-infrastructure-handoff.md).
