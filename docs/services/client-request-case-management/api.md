# Client Request Case Management: api

Working directory for component commands and source paths: `services/client-request-case-management/`, unless stated otherwise.

## API (`/api/v1/cases`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/` | Create a case: `{category, clientName, clientRef, details, proposedFrom?}`. `proposedFrom` (`TRANSCRIPT` or `DEBRIEF`) when the agent opens a case Client Memory proposed; the timeline's first entry then says so |
| GET | `/` | List my cases (`status`, `category`, `flagged`, `dueSoon` (open cases due within a day or overdue), `priority` (a rule number, or 0 for none), `sort` (`newest` or `priority`), `page`, `size` up to 100) |
| GET | `/by-client` | My open cases (soonest due first) and the cases completed in the last 30 days that I check in on, for Follow-ups: case number, client, category, status, deadline or completion time; no details or email text. A completed case carries `handedOver: true` when the client's previous agent completed it. Administrators get none |
| POST | `/handovers` | Admins only: `{fromAgentId}`. Moves that agent's open cases, and the check-ins on their recently completed ones, to the agents their clients have now; see below |
| GET / PUT / DELETE | `/priority-rules` | My priority rules; PUT `{rules}` replaces them in order, DELETE goes back to the defaults |
| POST | `/priority-rules/draft` | `{instruction, current}`: rules the AI wrote from my words, for me to check; nothing is saved |
| GET | `/{caseNumber}` | Case plus timeline; `repeatOf` (the earlier open case it looks like a repeat of, with reasons; only for its own agent) and `mergedInto` |
| PATCH | `/{caseNumber}` | Edit details or `dueAt` (not when closed). A new category sets the deadline again from when the case opened |
| POST | `/{caseNumber}/status` | `{targetStatus, reason}` |
| GET | `/{caseNumber}/similar` | How my closed cases in this category ended in the last year: counts, median time to complete, checklist counts, and the closest three (outcome, hours taken, settled checklist, what they share with this case). Fixed fields only |
| POST | `/{caseNumber}/merge` | `{caseNumber}`: merge this open case into that earlier open case for the same client; answers with that case |
| POST | `/{caseNumber}/not-a-repeat` | `{caseNumber}`: stop suggesting this case is a repeat of that one |
| PUT / DELETE | `/{caseNumber}/flag` | Flag / unflag for me |
| POST | `/{caseNumber}/category/confirm` | Confirm an automatic category |
| PUT | `/{caseNumber}/requirements/{code}` | `{status, attachmentId, note}` for one checklist item |
| POST | `/{caseNumber}/replies` | `{body}`: reply to the client in their Gmail thread |
| GET | `/{caseNumber}/attachments/{id}` | Download an attachment (streamed from Gmail) |
| POST | `/{caseNumber}/attachments/{id}/reading` | Read (or read again) an attachment |
| GET | `/{caseNumber}/document-checks` | Each attachment's kind and, for the checklist item it is evidence for, every check with its evidence |
| GET | `/{caseNumber}/client-context` | The client's profile, accounts, last 90 days of transactions with rule-based findings, and their other cases |
| POST | `/{caseNumber}/reply-draft` | A suggested reply for the agent to edit; nothing is sent or stored |

**Open cases follow handed-over clients** (`POST /api/v1/cases/handovers`). After an Admin transfers clients from one agent to another in Client Management, the frontend calls this so the clients' open cases go too.

- **Request:** `{fromAgentId}`, the User Management id of the agent the clients came from. The Admin doesn't name where cases go.
- **Where each case goes:** for each open case of that agent, the client's agent is read from Client Management with the Admin's own credentials. A case moves only when its client now has another agent; the rest stay. Clients the Admin can't see are left alone.
- **Completed cases:** a case completed in the last 30 days stays with the agent who completed it, so their record and similar cases don't change. Its check-in goes to the client's new agent instead (`check_in_user_id`, added in V23), who sees it in `/by-client` with `handedOver: true`. Handed back, the check-in returns to the agent who completed it.
- **Answer:** `200` with `{moved, stayed, checkIns}`: the case numbers that moved, how many open cases stayed, and the completed cases whose check-in was passed on. Calling it again moves nothing more.
- **Timeline and audit:** each moved case gets an `EDITED` entry, "Moved with the client to their new agent", and each passed check-in one saying "Check-in passed to the client's new agent", by the Admin, each with an audit outbox row in the same transaction.
- **Who:** Admins and Root Admins only (`403 handover-admins-only`); the staff guard lets them through for this one write.
- **Errors:** `502 client-management-unavailable` when the clients' agents can't be read; nothing has moved, and the frontend offers **Move open cases** to try again.

Gmail (`/api/v1/mailbox`): `GET /` status, `POST /connect`, `GET /callback` (Google's redirect), `POST /disconnect`, `GET`/`PUT /preferences`, `POST /fetch`, `POST /messages`, `GET /client-memory`, `POST /client-memory/speech-sessions`, `POST /client-memory/readings`, `GET /client-memory/meetings`, `POST /client-memory/meetings/debriefs`, `POST /client-memory/notetakers`, `DELETE /client-memory/notetakers/{id}`, `GET /client-memory/notetakers/{id}/transcript`.

**Emailing a client outside a case** (`POST /api/v1/mailbox/messages`, `{clientId, subject, body}`, `201` with `{messageId, to, sentAt}`). Reminders use it for a birthday or check-in email.

- **Sending:** the email goes from the Agent's own Gmail as a new message, not a reply in a case thread.
- **Recipient:** the address is the one Client Management holds now, read with the Agent's own credentials. A client the Agent can't see gets `403 client-access-denied` before Gmail is used.
- **Who:** Agents only. A subject of at most 200 characters and a body of at most 20,000 are required.
- **Errors:** without Gmail connected the answer is `409 gmail-not-connected`.
- **Audit:** `CASE_CLIENT_EMAIL_SENT` with the client and the Agent, and no case, subject or body. Its outbox row has no case, so `audit_outbox.case_id` is optional from V15.
- **Not logged in Outreach:** the send doesn't record an outreach contact attempt.

**Client memory from a conversation** (`POST /api/v1/mailbox/client-memory/readings`). The Agent gives a meeting transcript or a few typed lines about one of their clients, and gets back what is worth coming back to. It sits under `/mailbox`, next to meeting sources, because the edge sends only `/cases` and `/mailbox` to this service.

- **Request:** `{clientId, source, text, agentSpeaker?, meetingDate?}`. `source` is `TRANSCRIPT` or `DEBRIEF` (the Agent's own notes). `text` is 10 to 200,000 characters. `meetingDate` is a day in the past year, today when absent.
- **Transcripts:** WebVTT (Zoom, Teams, Google Meet), SRT, and plain text with `Name: words` lines, with or without a time, or a `Name 00:12` line above the words. When the transcript names speakers, `agentSpeaker` must be one of them, or the answer is `400` on `agentSpeaker`. Text with no names is read as the Agent's own notes.
- **Answer:** `200` with `{clientId, meetingDate, speakers, agentSpeaker, shortened, moments, promises, issues, modelId}`.
  - A **moment** is `{kind, about, quote, atSeconds, happensOn, precision, remindOn}`. `kind` is a client note kind: `FAMILY`, `PERSONAL`, `PREFERENCE` or `FOLLOW_UP`.
  - A **promise** is `{what, quote, atSeconds, dueOn, remindOn}`: something the Agent said they would do.
  - An **issue** is `{category, about, quote, atSeconds}`: a problem the client raised that a case could settle, at most three. `category` is a case category. Its quote must be in a line the client said (in the Agent's own notes, any line). An issue whose words are about a dispute is always `TRANSACTION_DISPUTE`. Problems sorted out in the conversation and interest in products are left out.
- **Checks in code:** the model reads; code decides what is kept.
  - A quote must be found word for word in one line. A promise must come from a line the Agent spoke.
  - Dates are worked out in code from what the model says was said ("in March", "by Friday", "in two weeks"), counted from the meeting day in Singapore. A date is kept only when its line talks about time.
  - A moment known to the day is brought up a week before, and one known to the month two weeks before the month starts, never before today. A promise is brought up on the day it is due, or two days after the meeting when no day was said.
  - Identity numbers are masked, and lines that try to instruct the model are not read. A transcript over 60,000 characters is read without part of its middle, and `shortened` says so.
- **Nothing is stored:** the text is dropped once read. The Agent ticks what to keep, and the frontend saves each as a Client Management note with its remind-me date, so it comes back in Reminders and on the Calendar.
- **Who:** Agents only, for their own clients, checked against Client Management with the Agent's credentials (`403 client-access-denied` otherwise).
- **Errors:** `409 client-memory-needs-model` when the AI model is off, `503` when it can't be reached, and `422 client-memory-unreadable` after two unusable answers.
- **Audit:** `CASE_CLIENT_MEMORY_READ` with the client and the Agent, and none of the text.

**Speaking client memory** (Speak, in the same dialog). The Agent's spoken notes become text in the browser, and then go through the readings endpoint above as a `DEBRIEF`.

- **`GET /api/v1/mailbox/client-memory`:** `{reading, speaking}`, so the app offers only what this deployment has switched on. Speaking needs the AI model and `CRM_TRANSCRIPTION_PROVIDER=transcribe`.
- **`POST /api/v1/mailbox/client-memory/speech-sessions`** with `{clientId}`: `201` with `{url, languageCode, sampleRate, expiresAt}`. The `url` is an Amazon Transcribe streaming WebSocket address, signed with the task role (Signature Version 4, query-signed) and good to open for 5 minutes.
- **Audio path:** the browser streams the microphone straight to Transcribe in the deployment's region as 16 kHz 16-bit mono PCM, and reads the words back as they are heard. No audio passes through or is stored by this service.
- **Who:** Agents only, for their own clients (`403 client-access-denied` otherwise). `409 client-memory-speech-off` when speaking is switched off, and `409 client-memory-needs-model` when the model is.
- **Language:** `CRM_TRANSCRIPTION_LANGUAGE_CODE`, British English (`en-GB`) by default. Transcribe has no Singapore English.
- **Permission:** the task role needs `transcribe:StartStreamTranscriptionWebSocket`.
- **Audit:** `CASE_CLIENT_MEMORY_SPEECH_STARTED` for each session opened, with the client and the Agent. No audio and no words.

**Meetings with clients** (`GET /api/v1/mailbox/client-memory/meetings`). The Agent's meetings with their own clients from their own Google Calendar: a brief before each one, and a prompt to debrief each one that just ended.

- **Answer:** `200` with `{calendar, message, notetaker, upcoming, toDebrief}`. `calendar` is `OK`, `NOT_CONNECTED` or `UNAVAILABLE`, and `message` says why when it isn't `OK`. `notetaker` says whether the notetaker can be sent here. Each meeting is `{eventId, title, startsAt, endsAt, clientId, clientName, googleMeet, notetaker}`: `googleMeet` when the event has a Google Meet link, and `notetaker` the bot the Agent sent for this client, as `{id, status, transcript, note}` (see [Notetaker](#notetaker)), or null.
  - `upcoming` are under way or start in the next 7 days, soonest first, at most 10.
  - `toDebrief` ended in the last 48 hours and the Agent hasn't answered their prompt, latest first, at most 5.
- **Which meetings:** one read of the calendar from 48 hours ago to 7 days ahead. An event counts when an attendee's email is the one Client Management holds for one of the Agent's clients. An address two clients share is left out, as in Gmail intake. An event with two of the Agent's clients is two meetings.
- **When the clients can't be read:** if Client Management can't list the Agent's clients, `calendar` is `UNAVAILABLE` with "Your clients could not be read from Client Management. Try again shortly." The case service logs a warning with Client Management's status, or the kind of failure such as a timeout, and never the token or a client's details.
- **Nothing from the calendar is stored:** only each event's id, title, times and whether it is on Google Meet are passed on; attendees, descriptions and links are not. The Meet link is read again, server side, only when the Agent sends the notetaker. The brief itself is put together in the browser from the client's notes, Follow-ups, open cases and contact history, by fixed rules and no model.
- **Who:** Agents only, with their own Calendar connection. With `CRM_MEETINGS_PROVIDER=seed` the seeded clients get their example meetings and the first three other clients get made-up ones (one ended an hour ago, and two are on Google Meet), so the brief, the prompt and the notetaker's checks can be tried without Google.

**Answering a debrief prompt** (`POST /api/v1/mailbox/client-memory/meetings/debriefs`, `{eventId, clientId, outcome}`, `204`). `outcome` is `DEBRIEFED`, sent by the app once the Agent's notes from that meeting have been read, or `DISMISSED` for Nothing to add. The meeting then leaves `toDebrief`. The first answer stands, and a repeat is accepted and ignored.

- **Stored:** the Agent, the event id, the client id, the outcome and when, in `client_meeting_debrief` (V18). Nothing else about the meeting.
- **Who:** Agents only. An answer only hides the Agent's own prompt.
- **Notetaker:** a notetaker transcript of that meeting is deleted from Vexa when the prompt is answered either way.
- **Audit:** `CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED` with the client, the Agent and the outcome (`DEBRIEFED` or `DISMISSED`) as the reason code, in the same transaction as the answer. A repeat is not audited again.

## Notetaker

The AI notetaker joins an Agent's Google Meet call with one of their clients, and its transcript can be read into client memory or added to a case's meeting notes once the meeting ends. **Preview:** it needs a self-hosted Vexa and the [notetaker transcription service](../notetaker-transcription/README.md), which dev runs only while `enable_notetaker` is on. `CRM_NOTETAKER_PROVIDER=off`, the default, answers `409 notetaker-off`.

**Sending it** (`POST /api/v1/mailbox/client-memory/notetakers`, `{eventId, clientId, clientAgreed}`, `201` with `{id, status, transcript, note}`).

- **Consent:** `clientAgreed` must be `true`, or the answer is `400` on `clientAgreed` and nothing is sent. The Agent confirms it in the app for each meeting.
- **Which meetings:** the event is read again from the Agent's own calendar. It must be on Google Meet, have exactly one of the Agent's clients (this one) and not have ended, and it is sent from 15 minutes before the start. Otherwise `422 notetaker-not-offered` says why.
- **The bot:** Vexa sends a bot named "Scrooge notetaker" with recording off. Someone in the call lets it in; it gives up after 15 minutes in the lobby, and leaves 2 minutes after everyone else has. Its audio is transcribed by Amazon Transcribe in Singapore, through the transcription service, and no audio is kept.
- **Once per meeting:** a bot already joining, in the call or done is returned as it is. One that failed or was stopped is deleted from Vexa and sent again, with consent confirmed again. `409 notetaker-busy` when Vexa says a bot is already in that call or none is free.
- **Stored:** the Agent, the event id, the client id, Vexa's id for the bot, its status, who confirmed consent and when, and when it was sent, got into the call, was last answered about, ended and deleted, in `client_meeting_notetaker` (V20, V26). Never the Meet link, the title or anything said.
- **Audit:** `CASE_CLIENT_MEMORY_NOTETAKER_SENT` with the client and the Agent who confirmed consent, at the time they did, and no case.

**Status.** `status` is `JOINING`, `WAITING` (in the lobby, or stuck and needing someone in the call to look), `IN_CALL`, `ENDED`, `FAILED` or `STOPPED`. Reading the Agent's meetings asks Vexa about their bots still joining or in a call, at most 10. `transcript` is true once the bot has left on its own and its transcript has not been deleted.

**When the bot drops out.** If Vexa's host dies or the bot is removed, the call goes on without it. On the Agent's meetings, `note` then says to upload the call's transcript when they debrief, the upload path every meeting already has; otherwise it is null. It is set when the bot got into the call and either left (`ENDED` or `FAILED`) over 5 minutes before the meeting was due to end, or is still `IN_CALL` but Vexa has not answered about it for over a minute while the meeting runs. A bot the Agent took out, or one that never got in, has no note. Whatever it heard before dropping out is still offered as its transcript: Vexa keeps what it heard in its database, and once it is back it marks a bot whose host died as `completed` (checked against Vexa 0.12.28's reconcile sweep). The sending answer always has a null `note`.

**Stopping it** (`DELETE /api/v1/mailbox/client-memory/notetakers/{id}`, `204`), as when the client changes their mind. The bot leaves the call, its transcript is not offered, and the sweep deletes it from Vexa. Audited as `CASE_CLIENT_MEMORY_NOTETAKER_STOPPED`.

**The transcript** (`GET /api/v1/mailbox/client-memory/notetakers/{id}/transcript`, `200` with `{notetakerId, clientId, text, speakers, agentSpeaker}`).

- **Text:** WebVTT, one cue per stretch of speech with the speaker's name from the call, as the readings endpoint already reads. Whole cues up to 200,000 characters.
- **`agentSpeaker`:** when there are two speakers and exactly one has the client's name, the other; otherwise null, and the Agent picks. The app sends it on to `POST /client-memory/readings` with `source: TRANSCRIPT`.
- **Errors:** `409 notetaker-no-transcript` while the bot is in the call, after it was stopped or deleted, or when it heard nothing. `403 client-access-denied` when the client is no longer the Agent's.
- The same transcript can be added to one of the client's cases as [meeting notes](#meeting-notes) until it is deleted.
- **Nothing is stored here:** the text is read from Vexa each time.
- **Audit:** `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_READ` with the client and the Agent, each time it is read. None of the text.
- **Who owns it:** Client Memory owns reading notetaker transcripts. Case Desk's [meeting notes](#meeting-notes) only take one in, as text the Agent adds to a case.

**Deleting transcripts.** A transcript is deleted from Vexa when the Agent answers the debrief prompt, and a sweep every 10 minutes deletes those of stopped bots and of meetings that ended (or bots sent) over 48 hours ago, taking out a bot still in a call first. Deleting waits while Vexa is still finishing a bot. Each deletion is audited as `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED` with the client, the actor `system` (this service did it, even when an Agent's answer set it off) and why as the reason code: `DEBRIEF_ANSWERED`, `NOTETAKER_SENT_AGAIN`, `NOTETAKER_STOPPED` or `KEPT_48_HOURS`.

**Who:** Agents only, for their own bots (`404 notetaker-not-found` otherwise). `503 notetaker-unavailable` when Vexa can't be reached.

Errors use RFC 9457 problem details.

## Gmail intake

Each agent connects their own Gmail (scopes `gmail.readonly` and `gmail.send`). Intake is automatic: every agent's Gmail is synced every 5 minutes and on Fetch, and each new email is sorted in the background ([how](README.md#gmail-intake)). A sync reads mail matching the agent's fetch settings, turned into a Gmail search query (nothing is changed in Gmail). An email becomes a case only when its sender matches a client Client Management lists for that agent. A later email in the same thread from that client is added to the open case, and a case in NEEDS_INFORMATION returns to IN_REVIEW. Gmail message ids are unique, so syncing or delivering an email twice never duplicates a case.

`POST /api/v1/mailbox/fetch` (`200`) refreshes the agent's client contacts, syncs, and answers without waiting for any email to be sorted: `{query, scanned, alreadyImported, queued, alreadyQueued, failed, ...}`. `queued` emails are being sorted now; `alreadyQueued` were queued by an earlier sync, or sorted without becoming a case; `failed` could not be queued and are queued again by a later sync. `skippedNotClient`, `skippedCalendar`, `createdCases` and `updatedCases` are always 0 or empty now, kept for the previous frontend. Attachments are not copied: only their description is stored and the file is streamed from Gmail on download.

Setup: create a Google OAuth client (web application) with the Gmail API enabled, and register `{CRM_GMAIL_REDIRECT_BASE_URL}/api/v1/mailbox/callback` as a redirect URI (locally `http://localhost:5173/api/v1/mailbox/callback`, through the Vite proxy). Set `CRM_GMAIL_GOOGLE_CLIENT_ID`, `CRM_GMAIL_GOOGLE_CLIENT_SECRET`, `CRM_GMAIL_REDIRECT_BASE_URL`, `CRM_GMAIL_FRONTEND_BASE_URL` and `CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY` (`openssl rand -base64 32`). Without them Gmail is reported as not configured and everything else works.

## Reading attachments

With `CRM_DOCUMENTS_PROVIDER=reader` (on in dev; `none`, the default, reads nothing and leaves files in Gmail), each attachment is read in the background when its email arrives, and again on **Read again**. The AI reads; rules in code decide.

**1. The file is stored and read** ([`DocumentReadingService`](../../../services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java)).
- **Stored:** when its email is sorted into a case, the file is copied from the agent's Gmail into the documents bucket under `cases/<case>/<attachment>` (KMS-encrypted, private, deleted after the retention period), and the reading shows "Reading the document…". Intake does not wait for it. Agents download stored files from the bucket; once the retention period has deleted one, it comes from Gmail again and is copied back in on **Read again**.
- **Read by the document reader Lambda** ([`lambdas/document-reader`](../document-reader/api.md)): storing the file queues a read; the Lambda reads it with Nova Pro and sends back what is on it, in a fixed form: the kind of document, issuer, names, address, dates, statement period and transactions, and where on the page each was found. It reads PDFs (every page) and PNG, JPEG, WebP or GIF images within Bedrock's per-file limits, never an identity number (any the model writes anyway is masked), and decides nothing.
- **Taken back:** a poller long-polls the readings queue and applies each result; one it cannot parse or apply is left for the queue's dead-letter queue. A reading with no result after 45 minutes (longer than the reader's retries) is marked failed, so it can be read again.
- **The change the client asks for comes from their email, not the document** ([`RequestedChanges`](../../../services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/RequestedChanges.java)):
  - the new address is the email's one postal code and unit;
  - for a marriage certificate or deed poll, the new name is asked of the text model, and kept only if every word is in the email.
- **Settings:** `CRM_DOCUMENTS_BUCKET`, `CRM_DOCUMENTS_READS_QUEUE_URL` and `CRM_DOCUMENTS_READINGS_QUEUE_URL`, set by Terraform on dev.

**2. Rules check it against the checklist** ([`DocumentChecks`](../../../services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentChecks.java)). Each check is ✓, ✗ or "can't tell", with its evidence.

| Checklist item | Rules |
|---|---|
| Identity document | an ID card or passport · in the client's name · not expired |
| Proof of a new address | a bill, statement or tenancy agreement · in the client's name · dated within 3 months, not in the future · at the new address (postal code and unit) |
| Proof of a new name | a deed poll showing the new name, or a marriage certificate naming the client, whose new surname is the spouse's |
| Statement | a bank or card statement · in the client's name · listing the disputed amount from the email |

**How names and the client compare:**
- **Names match** whatever their case, order, punctuation or title; a name more or less is "can't tell".
- **The client's name** comes from Client Management, read live with the agent's token. When it is down, that check is "can't tell".

**3. Storage and display:**
- **On the case page,** the checks show on the checklist item, worked out again each time. The agent still ticks the item: nothing is approved automatically.
- **The checks do not prove a document is genuine:** a forged bill can pass them all.
- **Reader warnings** show above a document's checks and on its attachment, in plain words: text on the document addressed to whoever checks it (`INSTRUCTIONS`), one side of an identity card only (`ONE_SIDE`), dates that cannot all be right (`DATES_CONTRADICT`), and a date in the future (`FUTURE_DATE`). They change no check. They are kept in `extraction_json`; a reading from before they were kept has none, and a code this service doesn't know is left out.
- **`attachment_reading` keeps** the kind, the fields read, and each check's outcome as worked out when it was read (for the lake). No document text is kept.
- **How well it reads** is measured through the [document-check evaluation](testing.md#run-the-ci-safety-checks-locally).

## Client context and reply drafts

The case page's **Client** card reads Client Management live, with the agent's own token, so Client Management decides which clients the agent may see. Nothing is copied into this service.
- **What it reads:** the profile, accounts and up to 300 transactions from the last 90 days, plus this client's other cases from our own database (an agent's own cases; all of them for an administrator).
- **Findings, from fixed rules rather than a model:**
  - transactions matching amounts the client wrote (S$89.90, SGD 1,234.50, $320, 2450.00);
  - the same amount charged twice within 10 minutes;
  - a failed payment followed by a completed one for the same amount within 30 minutes;
  - a payment pending more than 5 days.
- **When records can't be shown,** the status says why: `NOT_LINKED` (a typed-in client reference, not a client ID), `NOT_VISIBLE` (Client Management answers 403 or 404), or `UNAVAILABLE` (no answer).

**Draft reply** builds a reply from the latest client email, the category, the checklist items still pending (in client-facing wording), the findings, up to 10 relevant transactions and earlier cases.
- **Who writes it:** with `CRM_CLASSIFICATION_PROVIDER=bedrock` the same Bedrock model writes it (700 tokens, temperature 0.3), instructed to use only those facts and never promise a refund or outcome. Otherwise, or if the model fails, a template per category is used.
- **Checks on every draft:** long numbers and identity numbers in the NRIC format are masked, and warnings are listed for anything to double-check. Only failure types are logged, never the prompt.
- **Each use is recorded** (`reply_draft_use`): who wrote it (the model, or the standard reply and why: `records-unavailable`, `model-off`, `model-failed`, `claimed-outcome`) and how many warnings it had. When the agent then sends a reply on the case, their latest unsent draft records the reply and how much of the draft it changed, by words (0 = sent as written, 100 = nothing kept). The draft's text is kept only to measure that; the lake exports everything else, never the text.

**Local testing:** set `CRM_CLIENT_MANAGEMENT_LOCAL_IDENTITY=agent.active-assigned` (local profile only) and run Client Management with its `local-console` profile. Calls then use that preset's `X-CRM-Local-Identity` header instead of a token.

## Meeting notes

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/v1/mailbox/meeting-sources` | `{calendar: {state, accountEmail, connectedAt, lastUsedAt, viaGmail}, builtIn}`. `builtIn` is true only with `CRM_MEETINGS_PROVIDER=seed`, where example meetings stand in for Google Calendar and nothing can be connected. |
| GET | `/api/v1/cases/{caseNumber}/meetings` | `{notes, candidates, nextMeeting, lookup: {status, message}}`. With `?find=true` it also looks up meetings; otherwise it returns stored notes only. |
| POST | `/api/v1/cases/{caseNumber}/meetings` | `{transcriptId}`, a candidate's notetaker id. 201 with the new note, or 200 with the existing one if the meeting was already added. 400 when it is not an id. |
| DELETE | `/api/v1/cases/{caseNumber}/meetings/{noteId}` | Soft delete. |

**Who:** only the case's own Agent can find, add or remove, and not on a closed case (`REJECTED`, `COMPLETED`). Admins can read the stored notes on a case in their legal entity (GET only, no lookup). `/mailbox/meeting-sources` is for Agents only.

**Finding meetings** uses the client's email from the case, else from Client Management's profile. Only the profile is read, not the client's accounts or transactions. The window is 30 days before the case was created to 14 days after now.
- **Google Calendar** is read with the Agent's own Calendar access token (`events?q=<email>`). Only events that list the client as an attendee are kept.
- **The notetaker:** the Agent's meetings with the case's client (`clientRef`) that ended and whose transcript the [notetaker](#notetaker) still holds. The Agent's live bots are asked about first, so a meeting that just ended is listed. None while the notetaker is off.
- A notetaker meeting takes its title, start and length from the Calendar event it was sent to; when the Calendar no longer shows it, it is listed as "Google Meet call" at the time the bot was sent.
- `candidates` are past meetings: title, date, length, whether a transcript exists (`transcriptId` is the notetaker's id), whether it is already added. `nextMeeting` is the next Calendar event with the client within 14 days.
- If Google Calendar fails, the notetaker's meetings still show (`lookup.status` `PARTIAL`, or `UNAVAILABLE` with the notetaker off).

**Adding a note** needs the model (`CRM_CLASSIFICATION_PROVIDER=bedrock`); with it off the answer is 409 and nothing is stored.
1. The service reads that one transcript from the notetaker: 409 when it has been deleted or the notetaker is off, 404 when the bot is not the Agent's. It refuses (422) when the bot was sent for another client, and when no speaker in the call goes by the client's name.
2. It sends the model the case category, the pending checklist items and the transcript as numbered lines, `[mm:ss] SPEAKER (agent|client): text`, cut to about 12,000 characters (start and end kept). The transcript is described as untrusted data. Temperature 0, 800 tokens.
3. The model answers with one JSON object. Code then keeps:
   - a **statement** only if its type is known and its quote is, word for word (ignoring case, spacing, punctuation and curly quotes), inside one sentence the client said. The time in the call replaces the model's;
   - an **amount** only if it is said in the transcript;
   - a summary of at most 3 sentences or 500 characters, and at most 5 commitments and 5 follow-ups of 200 characters;
   - nothing from a line that tries to instruct the system ("ignore your instructions…").
   NRIC numbers and long digit runs are masked in everything kept.
4. An answer that is not the expected JSON is asked for once more; if it is still unusable, nothing is stored (422 "could not read this meeting").

The client's sentences are those whose speaker goes by the client's name in Client Management, as the call showed it ("Jane" for Jane Tan). Everyone else counts as the Agent's side, so nobody else's words are kept as the client's. The title and start come from the Calendar event, as in the lookup; the length is when the last line ends.

**Where the notes are used.** AI reads and code decides; the Agent still ticks the checklist and sends the reply.
- A kept statement shows under the pending checklist item it answers (`NEW_DETAILS` → new details stated, `DISPUTE_REASON`, `CARD_STATUS`, `TRANSACTION_DETAILS`). `DOCUMENT_PROMISED` and `OTHER` show on the note only. Nothing is ticked automatically.
- Kept client quotes count as the client's words when amounts are matched against transactions.
- Draft reply does not ask again for what a call answered, may say "as discussed on our call on <date>", and keeps every existing draft check.
- Adding and removing a note go on the case timeline and the audit outbox (`CASE_MEETING_NOTE_ADDED`, `CASE_MEETING_NOTE_REMOVED`) with the note id and meeting date only, never a quote.

**Stored** in `case_meeting_note` (title, date, length, summary, the checked facts as JSON, model id, who and when). Its `provider` is `NOTETAKER`; a note added from Fireflies before that integration was removed keeps `FIREFLIES` and a link to the recording (V21). **Never stored:** the transcript, the prompt, the model's raw answer. V22 deleted the Fireflies keys that earlier releases saved; `meeting_source_connection` holds Google Calendar connections only. The tables are not exported to the lake.

## Audit actions

Every action below goes to the audit outbox in the same transaction as the change, with identifiers and codes only: never an email, a document, a prompt, a draft or a rule. The [centralized audit trail](../user-management/audit.md) receives them.

| Action | When | Also carries |
|---|---|---|
| `CASE_CREATED` | A case is opened | `origin = AI_PROPOSED` when the Agent opened it from a Client Memory proposal |
| `CASE_STATUS_CHANGED`, `CASE_FLAGGED`, `CASE_UNFLAGGED`, `CASE_CLASSIFIED`, `CASE_REQUIREMENT_UPDATED`, `CASE_REPLY_SENT`, `CASE_CLIENT_REPLIED`, `CASE_MEETING_NOTE_ADDED`, `CASE_MEETING_NOTE_REMOVED` | As named, one per timeline entry | |
| `CASE_EDITED` | The client or the details are edited | Records written before the split below also use it, and stay as they are |
| `CASE_CATEGORY_CHANGED`, `CASE_CATEGORY_CONFIRMED`, `CASE_DUE_DATE_CHANGED`, `CASE_MERGED`, `CASE_MARKED_NOT_REPEAT` | That kind of edit | The timeline entry is still `EDITED`, so the previous release reads it |
| `CASE_HANDED_OVER`, `CASE_CHECK_IN_HANDED_OVER` | An Admin's handover moves an open case, or the check-in on a completed one | |
| `CASE_REPLY_DRAFTED` | Draft reply returns a draft | `origin` `AI_MODEL` or `STANDARD_REPLY`; for the standard reply, why as the reason code (`MODEL_OFF`, `MODEL_FAILED`, `RECORDS_UNAVAILABLE`, `CLAIMED_OUTCOME`) |
| `CASE_PRIORITY_RULES_SAVED`, `CASE_PRIORITY_RULES_RESET` | An Agent saves or resets their rules | No case or client |
| `CASE_PRIORITY_RULES_DRAFTED_BY_AI` | The model drafts rules for the Agent to check | `origin = AI_MODEL`; no case or client |
| `CASE_MAILBOX_CONNECTED`, `CASE_MAILBOX_DISCONNECTED`, `CASE_CALENDAR_CONNECTED`, `CASE_CALENDAR_DISCONNECTED` | The Agent connects or disconnects Gmail or Google Calendar | No case, client or address |
| `CASE_DOCUMENT_READ_REQUESTED` | An attachment is sent to the document reader, by the Agent or by intake (`system`) | |
| `CASE_DOCUMENT_CHECKED` | The reader's result is applied (`system`) | The outcome as the reason code: `CHECKS_PASSED`, `CHECKS_FAILED`, `CHECKS_INCOMPLETE`, `NO_CHECKLIST_ITEM` or `NOT_READ_<status>` |
| `CASE_ATTACHMENT_DOWNLOADED` | The Agent downloads an attachment | |
| `CASE_CLIENT_EMAIL_SENT`, `CASE_CLIENT_MEMORY_READ`, `CASE_CLIENT_MEMORY_SPEECH_STARTED`, `CASE_CLIENT_MEMORY_NOTETAKER_SENT`, `CASE_CLIENT_MEMORY_NOTETAKER_STOPPED`, `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_READ` | See the sections above | The client; no case |
| `CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED` | The Agent answers a debrief prompt | The outcome as the reason code: `DEBRIEFED` or `DISMISSED` |
| `CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED` | A notetaker transcript is deleted from Vexa (`system`) | Why as the reason code: `DEBRIEF_ANSWERED`, `NOTETAKER_SENT_AGAIN`, `NOTETAKER_STOPPED`, `KEPT_48_HOURS` or `CLIENT_ERASED` |
| `CASE_CLIENT_DATA_ERASED` | The client's data here was [erased](README.md#client-erasure) (`system`), once per client however often the event arrives | The client only; no case |

Client Memory connects to Google Calendar through the Agent's one Calendar connection, so connecting or disconnecting it is the `CASE_CALENDAR_CONNECTED` or `CASE_CALENDAR_DISCONNECTED` above, not a Client Memory action.

`origin` and `reason_code` were added to `audit_outbox` in V24, both nullable.

## Authentication

* Deployed profiles require a staff member's Cognito access token from this app: `token_use = access`, a `client_id` from `CRM_COGNITO_ALLOWED_CLIENT_IDS`, and the sign-in session claims (`sub`, `origin_jti`, `auth_time`). ID tokens and machine tokens are refused with 401.
* Every `/api/**` request then asks User Management's `POST /internal/v1/authorization-checks` with this service's own machine token (the `case-service` Cognito client). Only the token's subject, `origin_jti` and `auth_time` are sent, never the staff member's token, and no answer is reused. A denial is 403, or 401 when the sign-in session is over; if User Management can't answer, the request gets 503, not a sign-out. Agents access their own cases; administrators have read-only case visibility within their legal entity, plus `POST /handovers`.
* Calls to Client Management still carry the staff member's own token, so Client Management decides what that Agent or Admin may see and audits the read as them.
* `local` profile only: the agent id is read from the `X-Agent-Id` header. Never enable this profile in a deployed environment.

**Which id names the agent.** A case belongs to its agent's User Management user id (`assignedUserId`), the id Client Management, Outreach and the staff directory use, and the Admin case pages look the agent's name up by it. The id comes from the same live User Management check that authorizes each request; a profile without one is refused.

- Cases used to be assigned by the agent's Cognito subject. The move took four releases, so each one could be rolled back: V9 added the user id and the seed task linked every existing case (65 on dev), then cases were found by it, then V11 stopped using the subject, and V12 dropped `assigned_agent_id` and made the user id required.
- Flags, mailbox connections, fetch settings, priority rules, draft uses and timeline entries still name the agent by Cognito subject.
- The `local` header sign-in has no user id, so it gets one made from the `X-Agent-Id` value (a name-based UUID). The same header always reaches the same cases.

Client ownership and legal-entity restrictions apply to case access; see the [product overview](../../../README.md#client-requests-case-service).

## Circuit breakers

Calls to the three dependencies go through one Resilience4j circuit breaker each, shared by every caller of that dependency. Calls keep their own timeouts (3 s for User Management, 3 s connect and 5 to 15 s read for Client Management, `CRM_CLASSIFICATION_TIMEOUT_SECONDS` for Bedrock), and a timeout counts as a failure. A breaker opens when half of the last 20 calls failed, judged once at least 10 were made. It then stays open for 30 s, failing each call at once without sending it, and afterwards lets 3 calls through to decide whether to close. A 4xx from User Management or Client Management is an answer and doesn't count. User Management's breaker is the exception to those numbers: it judges the last 100 calls once 50 were made, stays open 5 s and lets 10 calls through, as Client Management's does, so a short run of slow answers after a deploy doesn't refuse every request for half a minute. The settings below don't change it.

| Breaker | Calls | While it is open |
| --- | --- | --- |
| `user-management` | the authorization check on every `/api/**` request | `503`, never allowed and never a sign-out. A denial from User Management doesn't open it. |
| `client-management` | Admin client scope (`StaffReadScopeAdapter`) | `503` `dependency-unavailable`. A client never becomes visible by default. Any other failure to get this answer is `503` too. |
| `client-management` | the Agent's clients, records, profile updates and client owners | the same as Client Management being down: `502` `client-management-unavailable` or `client-directory-unavailable`, or a draft reply without the client's records |
| `bedrock` | every model call (classification, reply drafts, new-name reading, client memory, meeting facts, priority rules) | the feature's non-AI path: keyword rules, the standard reply, no new name ("can't tell"). Client memory and meeting notes answer `503`, as when the model is down. Drafting priority rules has no non-AI draft, so it answers `503` `dependency-unavailable`. |

Settings live under `crm.client-request.circuit-breakers` (`CRM_CIRCUIT_BREAKER_SLIDING_WINDOW`, `_MINIMUM_CALLS`, `_FAILURE_RATE_PERCENT`, `_OPEN_FOR`, `_HALF_OPEN_CALLS`).
