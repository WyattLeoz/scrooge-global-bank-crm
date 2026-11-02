# Engagement & Outreach

Agents record their contacts with clients, book callbacks and work a queue of the callbacks that
are due. The contact rules are deterministic. Outreach keeps no copy of client facts: Client
Management decides, on each request, whether the caller may read or record outreach for a client.
User Management supplies current authorisation, and the shared audit pipeline receives change
metadata. Recording a contact does not send a message or create a bank transaction.

The app uses the service for the Follow-ups and Calendar lists (the queue), the counts on the home
page, recording a contact and each client's contact history.

## What the service does

Every route is under `/api/v1/outreach` and, except `/me`, for Agents only. The
[OpenAPI contract](../../../services/engagement-outreach/openapi/engagement-outreach-v1.yaml) is
the reference.

| Route | Purpose | Client Management decision |
| --- | --- | --- |
| `GET /me` | The caller's id and role | none |
| `GET /me/summary` | `callbacksDueToday` (open callbacks due before the end of today, overdue included) and `contactedThisWeek` (distinct clients contacted outbound since Monday) | none |
| `GET /queue?until=&limit=` | The caller's open callbacks due before `until` (default: the end of today), soonest first, overdue ones flagged; `limit` 1 to 200, default 100 | none |
| `GET /clients/{clientId}/attempts` | The client's attempts, newest first, filtered by `outcome`, `channel`, `from`, `to` and paged | `READ_OUTREACH_HISTORY` |
| `POST /clients/{clientId}/attempts` | Record a contact, with an `Idempotency-Key` | `RECORD_OUTREACH` |

"Today" and "this week" are Singapore time. Queue items name the client by id only. A Client
Management refusal is `404 client-not-found`, so client ids cannot be probed; no answer is `503
dependency-unavailable` with `Retry-After`, and nothing is read or written.

Recording an attempt:

- **Rules** apply to outbound contact only. An outbound contact with a client closed to outreach is
  `422 contact-hard-block` (`CLOSED`) and cannot be acknowledged. Four soft rules answer `409
  contact-rule-violation` with the `violations`: `CALLBACK_PENDING` (a callback is booked for
  later), `COOLDOWN` (30 days after "not interested"), `ROLLING_LIMIT` (four outbound contacts in
  30 days) and `DAILY_LIMIT` (one a day). Resending with every code in `acknowledgedViolations`
  records the contact with those overrides. A contact logged more than 24 hours late skips the soft
  rules. Thresholds are in `application.yml`; see [setup](setup.md#tuning-the-rules).
- **Effects:** "callback requested" books a callback for the caller and replaces any open one; any
  other contact made after a callback was requested completes it; "do not contact" closes the
  client to outbound contact from that moment.
- **Safety:** a retry with the same `Idempotency-Key` returns the original answer (`200`), each
  Agent may record 30 attempts a minute, and writes for one client are serialised by a per-client
  advisory lock. Notes stay in the service.
- **Audit:** `ATTEMPT_LOGGED`, `CONTACT_RULE_OVERRIDDEN` and `CLIENT_OUTREACH_CLOSED` go through a
  transactional outbox to the [shared audit pipeline](../user-management/audit.md), metadata only.

Demo mode replaces User Management with a local roster and Client Management with the client owners
in the demo seed. It refuses to start on AWS.

## What was removed

Until November 2026 Outreach kept a copy of Client Management's client and account facts,
synchronised every 15 minutes. The copy existed for campaign targeting, engagement states and
priority scores. Campaigns and check-in workflows left the app in #131 and have now left the
service too, together with the copy, the nightly evaluation job, the admin and statistics routes,
the client profile, timeline and closure routes, callback cancellation and the development seed
command. [ADR 0006](adr/0006-per-request-client-access.md) records the decision.

Migration V8 added the legal entity to attempts, callbacks and closures and removed every foreign
key to the copy, while the release before it still ran. V9 then:

- fills in the legal entity on any row that release wrote during the rollout, and makes it required;
- deletes the retired development seed's history ("[DEV] Synthetic outreach history") and the
  callbacks it booked;
- drops the copy, campaign, engagement, workflow, sync, seed-receipt and job tables, and the
  campaign and priority columns on attempts and callbacks.

Only attempts, callbacks, closures, the outbox and stored answers remain. Earlier attempts keep
`purpose` `CAMPAIGN` and the rule codes they were recorded with.

## Guides

| Task | Guide |
| --- | --- |
| Run the service locally, configure integrated mode or tune the rules | [Service setup](setup.md) |
| Run the automated checks | [Testing](testing.md) |

Current AWS deployment and audit operations belong to [cloud operations](../../cloud/operations.md)
and the [shared audit guide](../user-management/audit.md).

## Design

- [Architecture decisions](adr/README.md).
- [OpenAPI contract](../../../services/engagement-outreach/openapi/engagement-outreach-v1.yaml).

## Historical records

These dated records describe earlier designs and evidence. They are not current instructions or
proof of deployed status.

- [Backend build spec](history/spec.md) and [client-facts contract](history/checkpoint-2-contract.md),
  for the campaign and snapshot design.
- [Check-in workflow architecture](history/lifecycle-outreach.md),
  [testing walkthrough](history/workflow-testing.md),
  [verification](history/workflow-verification.md),
  [SES handover](history/workflow-ses-handover.md) and
  [earlier reviews](history/workflow-reviews-2026-10.md).
- [Earlier backend verification](history/verification.md) and
  [27 October acceptance](history/final-acceptance-2026-10-27.md).
- [Infrastructure-owner handoff](history/checkpoint-4-infrastructure-handoff.md) and
  [live-environment acceptance checklist](history/checkpoint-4-live-acceptance.md).
