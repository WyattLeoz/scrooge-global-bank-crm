# Engagement & Outreach

Agents record their contacts with clients, book callbacks and work a queue of the callbacks that
are due. The contact rules are deterministic. Outreach keeps no copy of client facts: Client
Management decides, on each request, whether the caller may read or record outreach for a client.
User Management supplies current authorisation, and the shared audit pipeline receives change
metadata. Recording a contact does not send a message or create a bank transaction.

The app uses the service for the Follow-ups board (merged here, see below), the Calendar's
callbacks (the queue), the counts on the home page, recording a contact and each client's contact
history.

## What the service does

Every route is under `/api/v1/outreach`, except the Follow-ups board at `/api/v1/follow-ups`, and,
except `/me`, for Agents only. The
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

## The Follow-ups board

`GET /api/v1/follow-ups` returns the Agent's whole Follow-ups board, merged here instead of in the
browser: the clients to get back to this week, most pressing first, each once, in the column of
their most pressing reason, with their open cases.

- **Sources.** Client Management's `GET /api/v1/clients` (birthdays, ages 55 and 65, years with
  the bank) and `GET /api/v1/clients/reminders` (notes and promises with a remind-me day, and what
  the Agent marked done or snoozed); Smart Case Desk's `GET /api/v1/cases/by-client` (open cases,
  and a check-in three days after a completed one); and this service's own open callbacks. A
  check-in is left out for a client with an open closure here.
- **How they are read.** The three are called at once, each on its own thread with its own
  connect and read timeouts (200 ms and 1.5 s), circuit breaker and bulkhead, and the board waits
  at most 2.5 s for any of them. Each call carries the staff member's own access token, as the
  browser's did, so Client Management and the case service decide what that Agent may see and
  audit it as them. Nothing read is stored or logged; a failure logs the source and the kind of
  failure only. A clear refusal (4xx) does not count towards the breaker.
- **When a source is down.** The board is still returned, and `unavailable` names each source it
  could not read: `CLIENTS`, `REMINDERS` or `CASES`. What that source would have added is left out.
  Without reminders no client memory reason shows, since which are done or snoozed is unknown.
  Without clients there are no birthdays, milestones, anniversaries, callbacks or check-ins, which
  need the client to be the Agent's own. Without cases there are no check-ins and no open cases.
- **The rules** are the ones the browser used ([`FollowUpBoard`](../../../services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/followup/FollowUpBoard.java)),
  and a frontend test checks the app shows the server's board as it showed its own.
- **The old path stays for one release.** The app falls back to reading each source itself when
  the board can't be had (a release without it, or this service down), and `GET /queue` and the
  other sources are unchanged. The fallback and this note can go in the release after next.
- **Demo mode** has no Client Management or case service, so it names all three as unavailable
  and shows callbacks only.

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

## Client erasure

When an Admin erases a client, Client Management publishes `client.erased` on EventBridge, and a
rule delivers the event to this service's SQS queue (`CRM_CLIENT_ERASURE_QUEUE_URL`; see
[setup](setup.md#configuration)). Each replica long-polls it on its own thread. In one transaction,
under the same per-client lock as recording an attempt, Outreach removes the client's free text:

| Table | Removed | Kept |
| --- | --- | --- |
| `contact_attempt` | `notes` (set to NULL) | the attempt: agent, channel, direction, purpose, outcome, times, rule codes |
| `attempt_log_response` | the notes copy, the `summary` (older releases put the client's name in it; it becomes "Contact recorded."), and the legacy engagement and campaign text | ids, callback, closure, warnings: a retried `Idempotency-Key` still gets an answer |
| `client_closure` | `reopen_reason`, an admin's free text from earlier releases (becomes `[erased]`; the column is required once a closure is reopened) | the closure, its reason code and who closed and reopened it |

Callbacks hold no free text and stay. Outbox payloads, their encrypted audit copies and delivery
errors hold ids, codes and exception class names only, so they stay too. The ids, outcomes and
times left behind carry no personal data, and keep the queue, the home page counts and the contact
limits right.

Erasing is idempotent: a redelivered event or a second erasure changes nothing. An event for a
legal entity this deployment does not serve (`CRM_OUTREACH_LEGAL_ENTITY_ID`, `sg` in demo mode) is
logged and deleted without changes. An unreadable message stays on the queue and reaches the
dead-letter queue after five receives; a failed erasure, such as one while the database is down, is
retried after the 300-second visibility timeout. Logs carry event and client ids and counts only.
Outreach writes no audit event of its own: the audit record is Client Management's `CLIENT_ERASED`.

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
