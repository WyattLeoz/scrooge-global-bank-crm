# Manual identity verification

An active owning Agent attests to an actual in-person identity check or an existing completed
external review record. The CRM stores findings and a check reference, without uploading documents
or proving that an external record is genuine. The Agent's authenticated attestation is the trust
anchor. No separate document service or provider integration is required for this workflow.

## Product steps

1. Sign in as the Agent who owns the client, then open the client detail page.
2. Choose **Review verification**, inspect the displayed profile, and perform the actual review.
3. Select the review method and enter its non-sensitive check/case reference. Never enter a document
   identifier, personal details or an external link. The reference must identify an actual check.
4. Check only findings you confirmed, select Passed or Failed, and confirm your attestation.
5. For Passed, all findings must be confirmed; **Submit review and approve** records the review,
   activates the client and enables account opening. For Failed, leave the failed finding unchecked,
   select a failure reason and choose **Record failed review**. The client stays unapproved.
6. Expand **View findings and history** to inspect persisted findings, the Passed/Failed result, reviewer,
   time and reference.

If the profile changed, use **Reload latest profile** and perform a fresh review with a new reference.
An uncertain network failure preserves the form and retry key while the dialog remains open. Retry
the same submission to retrieve its original receipt, then let the page refresh current client state.
An earlier passing receipt cannot restore approval invalidated by a later edit.

## Public API and persistence

- `POST /api/v1/clients/{clientId}/verification-reviews`: requires clients.write, owning active Agent,
  UUID `Idempotency-Key`, required `profileVersion`, method, reference, result, reason and findings.
  See [example payload](../demo/manual-verification-review.json).
- `GET /api/v1/clients/{clientId}/verification-reviews?page=0&size=20`: requires clients.read and the
  same ownership/entity checks. Page size is 1–100; history is newest first.
- Creation returns 201; exact authorized replay returns 200 and the immutable original receipt.
  Key reuse with different input, stale version, new review of an already-approved client, or a
  reference bound to another client/version returns 409. Missing/invalid inputs return 400.
- Reviewer, legal entity and review timestamp are server-derived. A reference is scoped by legal
  entity and method and cannot be rebound to another client/version. Corrected findings for the
  same unapproved profile/check create another immutable review with a fresh retry key.
- Migration V15 adds reference bindings and append-only review history. Review, approval and
  audit/notification intent commit atomically. Outbox delivery remains asynchronous.
- A passing review covers `verifiedProfileVersion`; approval itself advances `recordVersion`.
  Clients without a manual receipt retain their legacy approval without invented provenance.

The synthetic `/verification-evidence` and standalone `/verify` staff routes are retired. Old
synthetic rows remain historical and cannot authorize approval. Existing already-approved clients
are preserved; their next profile edit invalidates approval through the existing update path.

## Verification evidence boundaries

`ClientVerificationIT` exercises the normal service security/profile with PostgreSQL and controlled
authorization decisions. It covers persistence, ownership, retries, concurrency, stale versions,
append-only history and transaction rollback. It does not prove live identity-provider sign-in.

From `frontend/`, `npm run test:review-ui` runs six focused browser checks against the actual review
component with mocked public API responses. The harness lives under `tests/browser/` and is excluded
from the production build. `npm test` includes review validation and API-wrapper checks.

Real-account acceptance still requires the separately provisioned authenticated environment.
The older validation-workspace scenarios in TEST-SCENARIOS.md do not establish that acceptance.
