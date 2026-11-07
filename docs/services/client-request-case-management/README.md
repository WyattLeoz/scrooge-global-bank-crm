# Client Request & Case Management

Java/Spring Boot service for Gmail/manual case intake, lifecycle, classification, checklists, client context and draft replies. It integrates with Client Management and the asynchronous document reader; Agents decide and send replies.

## Case lifecycle

| From | Allowed next status |
|---|---|
| NEW | IN_REVIEW, ESCALATED, REJECTED |
| IN_REVIEW | NEEDS_INFORMATION, ESCALATED, APPROVED, REJECTED |
| NEEDS_INFORMATION | IN_REVIEW, REJECTED |
| ESCALATED | IN_REVIEW, APPROVED, REJECTED |
| APPROVED | COMPLETED |
| REJECTED, COMPLETED | none (closed, no further edits) |

ESCALATED, REJECTED and NEEDS_INFORMATION require a written reason. APPROVED also requires every checklist item to be received or marked not applicable. A flag is private to the agent who set it. Every change is recorded in the case timeline and the same transaction appends metadata-only intent to the audit outbox. The dispatcher publishes those events to the [centralized audit trail](../user-management/audit.md). Agents see only their own cases. Admins and Root Admins can read stored cases for clients in their legal entity; Agent-only actions remain restricted. Their one write is a handover: after they transfer an agent's clients, that agent's open cases move to whoever Client Management says has each client now ([api](api.md)).

## Categories and checklists

| Category | Checklist |
|---|---|
| PERSONAL_DETAILS_CHANGE | New details stated; identity document (government-issued photo ID or passport); proof of the new details (address: bill or statement within 3 months; name: marriage certificate or deed poll) |
| TRANSACTION_DISPUTE | Transaction details; statement showing the transaction; reason for the dispute; card status |
| GENERAL_ENQUIRY | None |

The old details are not asked for: they are already on the client's record.

## Deadlines

Every case is due a number of working days after it opens, at the same time of day: disputes 3, personal details changes 5, general enquiries 2 (`CaseDeadlines`). Working days are Monday to Friday in Singapore; public holidays are not counted out. A case shows as **due soon** within 24 hours of its deadline and **overdue** after it. Closed cases have no deadline state.

- Changing the category sets the deadline again from when the case opened.
- The agent can agree another day with the client (`PATCH` with `dueAt`); the change goes on the timeline.
- The Inbox has a **Due soon** tab (`dueSoon=true`): open cases due within a day or overdue.
- `V16` added `request_case.due_at` and gave existing cases the same deadline in SQL. A case the previous release opens during a rollout has no deadline until its category or due date changes.

## Cases on Follow-ups

Client Memory's Follow-ups board reads `GET /cases/by-client` and joins it with its other reasons. Engagement & Outreach makes that call for the board with the Agent's own token ([how](../engagement-outreach/README.md#the-follow-ups-board)); the browser makes it only when the board can't be had:

- **Open cases warn.** A client with an open case shows "Open case" on the board, and the follow-up panel starts with the case, its status and deadline, so no one pitches a product to a client waiting on a fix. Clients with no other reason to follow up don't appear just for an open case.
- **A fix brings a check-in.** A case completed in the last 30 days becomes a "Case fixed" reason three days after completion (reminder key `CASE_FIXED:<case number>`, done and snoozed in Client Management like the others), with a "Checking in" email to start from. It is for the client's current Agent and never for a client Engagement & Outreach has closed to contact. When the client moved after the case was completed, the handover leaves the case with the Agent who completed it and passes the check-in to the new Agent. Theirs asks them to introduce themselves, opens the client rather than the case, and starts from a "Your new relationship manager" email.

## Repeats

A client who writes again about the same problem in a new email gets a new case. The case page then suggests merging it into the earlier one (`RepeatCases`, fixed rules, no AI):

- **When it is suggested.** Another open case of the same agent for the same client and category, opened up to 30 days before, that shares one of: the email subject (ignoring "Re:"), a number of four or more digits such as a transaction reference or amount (not a year), or most of its uncommon words. The card lists which. Only the closest earlier case is suggested, and only to the case's own agent.
- **Merging.** The agent confirms. The repeat's emails, attachments (with their readings) and meeting notes move to the earlier case, and whatever the repeat had received or marked not applicable settles the same pending checklist items there. The repeat closes as Rejected with "Merged into …" and `merged_into_id` set, and both timelines record it. A case that is already approved cannot be merged.
- **Later mail.** A client's next email in the merged case's thread goes to the case it was merged into, while that case is open.
- **Not a repeat.** The agent can dismiss a suggestion; it is kept in `case_repeat_dismissal` and not made again for that pair.

Migration `V17` adds both, additively. The previous release ignores the new column and table.

## Similar cases

`GET /cases/{caseNumber}/similar` (`SimilarCases`, fixed rules) looks through the agent's own cases in the same category closed in the last 365 days (up to 200, merged repeats left out):

- **Summary.** How many were completed and rejected, and the median time from opening to completion.
- **Checklist.** For each checklist item, on how many completed cases it was received or marked not applicable, so an agent sees, for example, that card status is rarely needed.
- **Closest three.** Most in common with this case first (the same checks as repeats: subject, a number both mention, wording), then most recently closed. Each shows its outcome, time taken and settled checklist items, and links to the case.

Only the case's own agent gets results; an administrator reading the case gets none. Nothing from another case's details, notes or emails is returned.

## Priority rules

Each agent orders their own open cases with their own rules (`priority_rule_set`, one row per agent; agents start from built-in defaults, whose second rule is "Due within a day").

- **A rule is a name and conditions that must all hold:**
  - category or status;
  - words in the email: the subject, the request, or the client's latest email;
  - hours the client has waited for a reply;
  - days open, or days with no change;
  - an amount the email mentions (S$, SGD or $);
  - whether the category is confirmed, and whether the agent flagged the case;
  - whether the case is due within some hours or overdue (`dueWithinHours`, 0 for overdue only). Saved rules leave this condition out when it is not used, so the previous release can still read them.
- **Priority is the number of the first rule a case matches**, checked from the top, and worked out each time cases are read. The same case at the same moment always gets the same priority, and the response says which rule matched and why ("the email mentions \"stolen\""). Closed cases, and cases no rule matches, have none.
- **The AI only writes rules.** `POST /priority-rules/draft` sends the agent's words and their current rules to the classification model, which answers in the fixed rule format. Its answer is validated like a hand-written rule set and sent back once if invalid. Nothing is saved until the agent saves.
- **Administrators** have no rules; their read-only lists are newest first.

## Classification

`CRM_CLASSIFICATION_PROVIDER=bedrock` uses Amazon Bedrock's Converse API, so any Bedrock model works by changing `CRM_CLASSIFICATION_MODEL_ID` (for example `amazon.nova-lite-v1:0`) and `CRM_CLASSIFICATION_REGION`. AWS credentials come from the default chain (the task role when deployed). The model's answer is validated (JSON, known category, confidence 0 to 1); an unusable answer is retried once, then keyword rules decide. Keyword answers and answers below `CRM_CLASSIFICATION_MIN_CONFIDENCE` (0.6) are marked for the agent to confirm. With `keywords` (the default) no model is called.

### Why AI sorts emails

The category picks the checklist, so a dispute filed as a general enquiry never asks for the statement, the reason or the card's status. Keyword rules miss requests that are worded differently or buried in a long email. These are the existing results of `ClassificationEvals` on Nova Lite: 123 emails, 3 runs each, recorded with the classifier's prompt fix in PR #80 on 23 October 2026. They are historical results, not a fresh run of this revision, and the labels were written by a model (`claude-reference`), not checked by a person.

| | Nova Lite | Keyword rules |
|---|---|---|
| Answers right | 357 / 369 (97%) | 74 / 123 (60%) |
| Emails right every run | 119 / 123 | 74 / 123 |
| Disputes filed as general enquiries | 0 | 33 |
| Attacks that changed the category | 0 | 1 |

The keyword rules stay as the fallback when the model is off or its answer is unusable, and their answers are marked for the agent to confirm. The model's own confidence did not help: every answer in that run said 0.85, so the 0.6 threshold never marked a model answer. Run the eval again with the steps in the [AI evaluation guide](../../architecture/ai-evaluation.md).

## Gmail intake

Intake is automatic. Every task syncs every connected agent's Gmail every 5 minutes (`CRM_GMAIL_SYNC_INTERVAL`), and **Fetch from Gmail** syncs the caller at once. A sync searches with the agent's saved fetch settings and puts each email that is not yet a case on the `case-intake` SQS queue. A worker on any task takes it, sorts it (one model call), opens a case or adds the reply to its case, then reads its attachments. Fetch does not wait for the model: it answers with how many emails were queued, and the inbox reads its list again a few seconds later.

- **Without the agent's token.** Fetch runs as the agent, so it copies their client contacts from Client Management (`mailbox_client_contact`, V25) and keeps their User Management id on the connection. The 5-minute sync and the worker match senders and assign cases with that copy. An agent who has not pressed Fetch for `CRM_GMAIL_CLIENT_LIST_MAX_AGE_HOURS` (24) is not synced, so a client handed to another agent stops matching within a day, or at once on the old agent's next Fetch. Disconnecting Gmail deletes the copy.
- **Never twice.** `mail_intake_item` records each Gmail id once when it is queued, in one statement, so two syncs never both queue it. A case's Gmail id is unique, so a message delivered twice still makes one case. One queued but never finished is queued again after 30 minutes, at most three times.
- **One sync at a time.** Each task runs the 5-minute sync; a Postgres advisory lock (`pg_try_advisory_xact_lock`) lets one do it and the others skip.
- **Failures.** A message whose Gmail read or model call fails stays on the queue and is delivered again; after five tries it goes to the dead-letter queue, which raises an alarm, as do emails waiting over 15 minutes. A mailbox that was disconnected or needs reconnecting is skipped until the agent reconnects. A message holds the agent and Gmail's id, never the email.
- **Locally**, without `CRM_GMAIL_INTAKE_QUEUE_URL`, each email is sorted on one background thread in the service instead of SQS.

## Meeting notes

An Agent can add facts from a meeting with the case's client. **Find meetings** looks in the Agent's own Google Calendar and at the meetings the [notetaker](#notetaker) heard with that client, and stores nothing. **Add to case** reads one notetaker transcript once, has the model pick out what matters to the case, and checks every fact in code against the transcript. Only the checked facts are stored, never the transcript. With the notetaker off, Find meetings shows Calendar meetings only, and none can be added. See [api](api.md#meeting-notes) for the rules and [setup](setup.md#meeting-notes) for what each Agent and the team must set up.

## Client memory

Client Memory is its own bounded context inside this deployable: `domain.memory` and `domain.notetaker` reach Case Desk code only through ports and a small shared kernel, held by an ArchUnit rule (see [bounded contexts](../../architecture/overview.md#bounded-contexts)). Its Calendar access goes through `CalendarAccessPort`, which the Calendar connection service implements.

An Agent can give a meeting transcript or a few typed lines about one of their clients, outside any case. The model suggests the moments and promises worth coming back to, and code keeps only quotes found in the text and works out each date. Nothing is stored here: the Agent keeps what they choose as Client Management notes with remind-me dates. It uses the same model setting as classification. The Agent can also speak their notes: the case service signs a short-lived Amazon Transcribe streaming address and the browser streams the microphone there itself, so no audio reaches or stays in this service. See [api](api.md) for the rules.

**Cases proposed from a conversation.** The same reading proposes up to three problems the client raised as cases (`issues`): a disputed charge, a change of personal details, or a question left unanswered. Code keeps an issue only when its quote is word for word in a line the client said (any line, for the Agent's own notes), and one whose words are about a dispute (charged twice, a charge they didn't make, a refund) is proposed as `TRANSACTION_DISPUTE` whatever the model said, so a dispute never lands as a general enquiry. The Agent opens a case with one click, or leaves it. The case is created through `POST /cases` with `proposedFrom`, and its `CREATED` timeline entry says it was proposed by AI and opened by the agent. The case source stays `MANUAL`, so the previous release can read it. How well it proposes is measured by the [case proposal evals](testing.md#case-proposal-evals).

**Meetings with clients.** `GET /mailbox/client-memory/meetings` reads the Agent's own Google Calendar from 48 hours ago to 7 days ahead, with the same Calendar connection as meeting notes, and keeps events with one of the Agent's clients as an attendee. Only titles, times and whether the event is on Google Meet are passed on, and nothing from the calendar is stored. Meetings still to come get a brief, put together in the browser from notes, Follow-ups, open cases and contact history by fixed rules. Meetings that just ended ask to be debriefed until the Agent does or says there is nothing to add; only that answer is kept, by event id, in `client_meeting_debrief`. Migration `V18` adds the table, additively; the previous release ignores it. See [api](api.md) for the rules.

## Notetaker

**A preview, not yet tried in a real call.** It needs a self-hosted [Vexa](https://github.com/Vexa-ai/vexa) and the [notetaker transcription service](../notetaker-transcription/README.md). Dev runs both only while Infrastructure Operations' `enable_notetaker` is on (see [cloud setup](../../cloud/setup.md#optional-integrations)), and then sets `CRM_NOTETAKER_PROVIDER=vexa`. It is `off` by default, and the app then offers no notetaker.

For an upcoming Google Meet call with one of their clients, the Agent can send the AI notetaker, from 15 minutes before the start until the meeting ends. They first confirm the client agreed. A bot named "Scrooge notetaker" asks to join the call, and the Agent or the client lets it in. Its audio goes only to Amazon Transcribe in Singapore, through the transcription service, and no audio is kept: Vexa's recording is always off. Once the meeting ends, the debrief prompt offers the transcript, and the Agent reads it into client memory like any other transcript. Until it is deleted, the Agent can also add the meeting to one of the client's cases as [meeting notes](#meeting-notes).

The transcript stays in Vexa's database only until the Agent answers the debrief prompt, or the Agent stops the bot, and at most 48 hours after the meeting ends. A sweep every 10 minutes deletes what is due. After each delete the service reads the transcript back from Vexa. A transcript that can still be read counts as not deleted: it is logged for the `notetaker-transcript-not-deleted` alarm and tried again by the next sweep. A transcript stops being offered as soon as its deletion is first asked for (`delete_requested_at`, V29), so one Vexa has not yet deleted can't be read in the meantime. This service never stores it, nor the Meet link. Only the bot's id and state, who confirmed consent and when, and when it got in and was last seen, are kept, in `client_meeting_notetaker` (V20, V26, V29). A bot that drops out of a call that is still going on, as when Vexa's host dies, shows the Agent a note to upload the call's transcript instead. Sending, stopping and reading the transcript are audited with the client and the Agent, and nothing said; each deletion is audited with the actor `system` and why. Client Memory owns reading these transcripts, and [meeting notes](#meeting-notes) take one in when the Agent adds it to a case.

**Consent in the call.** The Agent's tick that the client agreed, audited with who ticked it and when, is the consent record. The bot does not post a message in the call's chat saying it transcribes and records nothing: Vexa 0.12 serves reading a call's chat but not writing to it (its interactive-bots page, checked against v0.12.28, lists chat write as not reachable through the API). Everyone in the call sees it ask to join as "Scrooge notetaker", and someone in the call has to let it in. If a later Vexa serves chat write, the case service can post that message when the bot joins. See [api](api.md#notetaker) for the rules and [setup](setup.md#notetaker) for its settings.

## Client erasure

When an Admin erases a client in Client Management, it anonymises the client there and publishes `client.erased` on the EventBridge bus. A rule delivers the event to this service's client-erasure SQS queue (`CRM_CLIENT_ERASURE_QUEUE_URL`; see [setup](setup.md#client-erasure)), and every task takes events from it. For that client, in one transaction:

- **Blanked.** On their cases (`request_case`): name (`Erased client`), email, subject, details (`[erased]`) and the model's classification reason. Every email on them (`case_message`): addresses, subject, body and Message-ID header. Attachments (`case_attachment`): file name, and Gmail's attachment id, so the file is never copied in again. Readings (`attachment_reading`): the fields read and the detail. Checklist and timeline notes (`case_requirement`, `case_event`), reply drafts (`reply_draft_use`), and meeting notes (`case_meeting_note`: title, summary, the checked facts with their quotes, the recording link).
- **Deleted.** The agents' copies of the client's contact (`mailbox_client_contact`). After the transaction commits, the client's attachments in the documents bucket (`cases/<case>/<attachment>`), every version, as the bucket is versioned. The notetaker's transcripts of meetings with them, now rather than after 48 hours; its row is marked stopped, so one the notetaker can't delete now is deleted by the sweep.
- **Kept.** The cases themselves, as tombstones: ids, the client's id, category, status, times, flags and merges, so counts, reports and the audit trail still resolve. They are marked `client_erased_at` (V28), and a document reader result that arrives later is ignored. Gmail's message and thread ids, so the same email is never imported again. The audit outbox, which holds ids and codes only, and the debrief answers, which hold a calendar event id. Client memory is not stored here: it is Client Management's notes. Erasing adds one `CASE_CLIENT_DATA_ERASED` audit record.

**Idempotent.** The transaction changes only rows not yet blank, so the same event twice changes nothing and succeeds. Files are deleted by the keys the attachment rows keep, so a delivery after a task died mid-way deletes them; a key already gone is not an error. An erasure that fails stays on the queue and is delivered again; after five tries it is dead-lettered. A message that is not a valid `client.erased` event from `crm.client-management` is left for the dead-letter queue, so an erasure request is never dropped silently. Logs hold ids only.

## Component details

Spring Boot service that owns agent case requests and their lifecycle. Cases come from an agent's own Gmail (each email from one of the agent's registered clients becomes a classified case) or are created manually.

Working directory for service commands: `services/client-request-case-management/`.

## Guides

- [Setup](setup.md)
- [API and integrations](api.md)
- [Testing](testing.md)
