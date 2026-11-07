# Feature 5: Client Memory

Agents forget what a client said in a meeting: a daughter's wedding, a promise to send new rates, a problem with a card. Client Memory turns what the Agent says or types after a meeting, or a meeting transcript, into suggested client notes with reminder dates, and proposes the problems the client raised as cases. The Agent keeps what they choose. A Follow-ups board lists who to get back to this week, and a side panel records how each contact went under the contact rules. Before a meeting in the Agent's Google Calendar the CRM shows a brief, and for 48 hours after it asks for a debrief. An AI notetaker that joins a Google Meet call is a preview behind the `enable_notetaker` switch.

**Why AI.** Notes from a meeting are free text, and the useful parts (a life event, a promise, a complaint) can be anywhere in them. A Bedrock model reads the text once, at temperature 0, and returns moments, promises and issues as JSON, each with the exact words it came from. Code checks every item: a quote must appear word for word in one line of the text (a promise in a line the Agent spoke, an issue in a line the client spoke), text that looks like an instruction is refused, counts are capped, and dates are worked out in code from the meeting day, not taken from the model. An answer that is not usable JSON is asked for once more. Nothing is saved until the Agent ticks it, and an issue becomes a case only when the Agent opens it. The non-AI path is the client's notes page: the Agent types notes and reminder dates by hand. Speech to text is Amazon Transcribe streaming, opened by the browser; the brief before a meeting uses fixed rules and no AI.

## AWS view

![D5 Client Memory: AWS components and the numbered steps of the main flow](../diagrams/d5-client-memory.png)

The numbered steps in the picture follow the two parts of the main flow below: steps 1 to 15 are part 1, "Debrief by speech becomes notes and case proposals", and steps 16 to 24 are part 2, "The reminders appear on the Follow-ups board". Engagement & Outreach, which builds the board, is in the picture. The pre-meeting brief, the contact record and the notetaker are further flows on this page.

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### Main flow, part 1: Debrief by speech becomes notes and case proposals

```mermaid
%% id: f5-debrief-by-speech
sequenceDiagram
  autonumber
  actor Agent as Agent (browser)
  participant Edge as Edge (CloudFront → ALB)
  participant Case as Case service (ECS)
  participant CM as Client Management (ECS)
  participant Tr as Amazon Transcribe streaming
  participant Bedrock as Bedrock (Converse)
  participant Audit as Audit (S0b)

  Agent->>Edge: POST /api/v1/mailbox/client-memory/speech-sessions
  Edge->>Case: forward /api/v1/mailbox/*
  Note over Case: token + authorization check (S0a)<br>model and speech must both be on
  Case->>CM: GET /api/v1/clients/{id} with the Agent's token
  Note over Case: CASE_CLIENT_MEMORY_SPEECH_STARTED to outbox (S0b)
  Case-->>Agent: 201 signed wss address, valid 5 min
  Agent-)Tr: microphone audio, 16 kHz PCM over WebSocket
  Tr--)Agent: words as they are heard
  Note over Agent: Agent stops, reads and edits the words<br>nothing is recorded
  Agent->>Case: POST .../client-memory/readings (via Edge)
  Note over Case: S0a, text checks, client read again<br>from Client Management
  Case->>Bedrock: Converse, temperature 0, at most 1500 tokens
  Bedrock-->>Case: moments, promises, issues as JSON
  Note over Case: code keeps a quote only if it is word for word<br>in one line, works out the dates<br>an unusable answer is asked for once more
  alt no usable answer after two tries
    Case-->>Agent: 503 model unavailable, or 422 could not read
  else checked suggestions
    Case-)Audit: CASE_CLIENT_MEMORY_READ, no text
    Case-->>Agent: 200 moments, promises, issues with quotes
  end
  Agent->>Case: POST .../meetings/debriefs DEBRIEFED (from a prompt)
  Agent->>CM: POST /api/v1/clients/{id}/notes, one per kept item
  Note over CM: CLIENT_NOTE_ADDED (S0b)
  Agent->>Case: POST /api/v1/cases for a problem the Agent opens
  Note over Case: CASE_CREATED (S0b)
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent opens Add to memory on a client's page, or Debrief on a meeting that just ended, and presses Speak. The browser asks the case service for a speech session. Speak is offered only when `GET /api/v1/mailbox/client-memory` says both the model and speech are on. | `frontend/src/components/memory/ClientMemoryDialog.tsx#SpeakPanel` · `frontend/src/api/clientRequests.ts#startSpeech` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#options` |
| 2 | CloudFront and the load balancer send `/api/v1/mailbox/*` to the case service. Client Memory sits under the mailbox path because the edge sends only `/cases` and `/mailbox` to this service. | `terraform/environments/dev/services.tf#routes` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#listen` |
| 3 | The case service reads the client from Client Management with the Agent's own token. A client who is not the Agent's is refused. With the model or speech off it answers 409. Client Management audits the read as `CLIENT_READ`. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryService.java#listen` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientDirectoryAdapter.java#myClient` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#getClient` |
| 4 | It signs a Signature Version 4 address for Transcribe's WebSocket endpoint in `ap-southeast-1`, with the ECS task role's credentials, valid for 5 minutes. The task role may call only `transcribe:StartStreamTranscriptionWebSocket`. The language defaults to `en-GB`. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/transcription/TranscribeStreamingAdapter.java#open` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/transcription/TranscribePresigner.java#presign` · `terraform/environments/dev/services.tf#service_policy` |
| 5 | The browser opens the address and streams the microphone as 16 kHz 16-bit mono PCM. No audio passes through the CRM. A take stops after 180 seconds. | `frontend/src/lib/dictation.ts#startDictation` · `frontend/src/lib/dictation.ts#MAX_TAKE_SECONDS` |
| 6 | Transcribe sends the words back as they are heard. When the Agent stops, the words join the editable notes in the dialog. | `frontend/src/lib/dictation.ts#startDictation` · `frontend/src/components/memory/ClientMemoryDialog.tsx#SpeakPanel` |
| 7 | The browser sends the text as a debrief (or as a transcript, when the Agent pasted or uploaded one) with the meeting day. The service checks the length (10 to 200,000 characters), that the meeting is not in the future or over a year ago, and reads the client again. A transcript with speakers needs the Agent to say which speaker they are. | `frontend/src/api/clientRequests.ts#readMemory` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#read` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryService.java#read` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/TranscriptText.java#MAX_CHARS` |
| 8 | The service builds the prompt (a long transcript loses part of its middle, up to 60,000 characters) and calls Bedrock's Converse API at temperature 0 with at most 1,500 output tokens. The prompt says the text is untrusted data. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryChecks.java#prompt` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryChecks.java#SYSTEM_PROMPT` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/classification/BedrockLanguageModelAdapter.java#complete` |
| 9 | The model answers with moments, promises and issues. Code keeps at most 8 moments, 5 promises and 3 issues, each only if its quote is word for word in a line of the right speaker, and works out each reminder date. Dispute wording is never left as a general enquiry. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryChecks.java#check` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/MemoryDates.java` |
| 10 | An answer that is not usable is asked for once more. If neither try gives a usable answer, the Agent gets 422 (the model answered badly) or 503 (the model could not be reached), and can still type notes on the client's page. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryService.java#ask` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/error/GlobalExceptionHandler.java#handleClientMemory` |
| 11 | The read is audited as `CASE_CLIENT_MEMORY_READ` with the client and the Agent, never the text. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/AuditOutbox.java#clientMemoryRead` |
| 12 | The browser shows each suggestion with its quote and reminder date, all ticked; the text is not stored by the case service. | `frontend/src/components/memory/ClientMemoryDialog.tsx#ClientMemoryDialog` |
| 13 | When the dialog was opened from a debrief prompt, the browser marks the meeting debriefed so the prompt goes away. This also deletes any notetaker transcript of it. | `frontend/src/components/memory/MeetingBrief.tsx#DebriefPrompts` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#debriefed` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientAgendaService.java#record` |
| 14 | The Agent unticks what they do not want and saves. The browser adds each kept item to Client Management as a client note with its reminder date, one at a time, so a failure part-way leaves a clear list. Each note is audited as `CLIENT_NOTE_ADDED` with its text encrypted. | `frontend/src/components/memory/ClientMemoryDialog.tsx#ClientMemoryDialog` · `frontend/src/api/clientManagement.ts#addNote` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientNoteController.java#addNote` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientNoteService.java#add` |
| 15 | For a proposed problem, the Agent presses Open case and the browser creates a case for the client in that category. Nothing is opened without the Agent. | `frontend/src/components/memory/ClientMemoryDialog.tsx#ClientMemoryDialog` · `frontend/src/lib/clientMemory.ts#issueCase` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#create` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#create` |

### Main flow, part 2: The reminders appear on the Follow-ups board

Engagement and Outreach puts the board together on the server, from its own callbacks and what Client Management and the case service give the Agent.

```mermaid
%% id: f5-follow-ups-board
sequenceDiagram
  autonumber 16
  actor Agent as Agent (browser)
  participant Edge as Edge (CloudFront → ALB)
  participant EO as Engagement and Outreach (ECS)
  participant CM as Client Management (ECS)
  participant Case as Case service (ECS)

  Agent->>Edge: GET /api/v1/follow-ups
  Edge->>EO: forwarded
  Note over EO: token + authorization check (S0a), Agents only
  par read the sources at once, with the Agent's own token
    EO->>CM: GET /api/v1/clients, every page
    CM-->>EO: the Agent's own clients
  and
    EO->>CM: GET /api/v1/clients/reminders?from&to
    CM-->>EO: notes with a remind date, done and snoozed states
  and
    EO->>Case: GET /api/v1/cases/by-client
    Case-->>EO: open and recently completed cases
  end
  Note over EO: its own open callbacks and closures,<br>birthdays, ages 55 and 65, years with the bank,<br>notes and promises due, callbacks, check-ins,<br>most pressing first, this week only
  EO-->>Agent: the board, and any source it could not read in unavailable
```

| Step | What happens | Code |
|---|---|---|
| 1–3 | The Follow-ups page and the Overview card ask Engagement & Outreach for the merged board. Only Agents may. | `frontend/src/components/followUps/useFollowUps.ts#useFollowUps` · `frontend/src/api/outreach.ts#followUps` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/api/FollowUpController.java#board` |
| 4–9 | Outreach reads the Agent's clients and reminders from Client Management and their cases from the case service in parallel, with the Agent's own token. Each source has its own timeout, circuit breaker and bulkhead; a 4xx refusal does not open the breaker. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/followup/HttpFollowUpSourcesAdapter.java#read` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/integration/ResiliencePolicy.java` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientController.java#listClients` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientReminderController.java#listReminders` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#byClient` |
| Notes | It adds its own open callbacks, leaves out check-ins for clients closed to outreach, and builds the list: each client once, with every reason, most pressing first. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/followup/FollowUpService.java#board` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/followup/FollowUpBoard.java#build` |
| 10 | The board comes back. A source it could not read is named in `unavailable`, and the page shows the rest with a notice. If the board itself cannot be had, the browser reads each source as it did before, for one release. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/api/dto/FollowUpBoardResponse.java` · `frontend/src/lib/followUps.ts#followUpsFromBoard` |

### Related flow: Record a contact

```mermaid
%% id: f5-record-a-contact
sequenceDiagram
  autonumber
  actor Agent as Agent (browser)
  participant Case as Case service (ECS)
  participant Google as Gmail API
  participant EO as Engagement and Outreach (ECS)
  participant OD as Outreach database (Aurora)
  participant CM as Client Management (ECS)
  participant Audit as Audit (S0b)

  Note over Agent,CM: every call goes through Edge (CloudFront → ALB), token + authorization check (S0a)
  opt channel is email (behind enable_case_gmail)
    Agent->>Case: POST /api/v1/mailbox/messages
    Case->>Google: send from the Agent's own Gmail
    Case-)Audit: CASE_CLIENT_EMAIL_SENT, no subject or body
    Case-->>Agent: 201 sent to the client's address
  end
  Agent->>EO: POST /api/v1/outreach/clients/{id}/attempts with Idempotency-Key
  EO->>CM: POST /internal/v1/client-access-decisions RECORD_OUTREACH
  alt refused or unavailable
    EO-->>Agent: 404 as if no client, or 503
  end
  EO->>OD: lock the client, replay check, 30 a minute per Agent
  Note over EO: ContactRules.checkLog<br>hard: CLOSED<br>soft: CALLBACK_PENDING, COOLDOWN, ROLLING_LIMIT, DAILY_LIMIT
  alt hard rule
    EO-->>Agent: 422 contact-hard-block
  else soft rules not acknowledged
    EO-->>Agent: 409 contact-rule-violation, all violations
    Agent->>EO: POST again with acknowledgedViolations
  end
  EO->>OD: attempt, callback or closure, and outbox rows in one transaction
  EO-->>Agent: 201 result, or 200 for a replayed key
  EO-)Audit: OUTREACH_ATTEMPT_LOGGED via EventBridge, every 5 s
  Agent->>CM: PUT /api/v1/clients/{id}/reminders/{key} DONE
```

| Step | What happens | Code |
|---|---|---|
| 1–4 | For an email follow-up the browser first sends the message from the Agent's own Gmail through the case service, once; a retry reuses the address it was sent to. Gmail is behind `enable_case_gmail`. | `frontend/src/components/followUps/FollowUpPanel.tsx#PanelBody` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/MailboxController.java#send` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/ClientEmailService.java#send` |
| 5 | The browser logs the attempt (outbound, channel, result, note, callback time) with a new idempotency key. | `frontend/src/api/outreach.ts#logAttempt` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/api/AttemptController.java#log` |
| 6–7 | Outreach asks Client Management, with its machine identity, whether this Agent may record outreach for this client. A refusal looks like a missing client (404); no decision is a 503 and nothing is written. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/access/ClientAccessService.java#require` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/clientmanagement/ClientManagementAccessAdapter.java#allows` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientAccessDecisionController.java#decide` |
| 8 | In one transaction Outreach takes a Postgres advisory lock on the client, so concurrent logs queue. A key already used returns the stored answer. More than 30 attempts a minute by one Agent is a 429. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#record` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/persistence/JdbcClientLockAdapter.java#lockForWrite` |
| 9–10 | A client closed to outreach is a hard block (422). Soft rules: an open callback, 30 days after "not interested", 4 outbound contacts in 30 days, 1 a day in Singapore time. All soft violations come back together as a 409. An attempt logged over 24 hours late is checked for hard blocks only. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/rules/ContactRules.java#checkLog` · `services/engagement-outreach/src/main/resources/application.yml` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/api/error/GlobalExceptionHandler.java` |
| 11 | The panel shows the violations; the Agent acknowledges them and saves again. The codes are stored on the attempt. | `frontend/src/components/followUps/FollowUpPanel.tsx#PanelBody` |
| 12 | The attempt is stored. "Call back later" books a callback (replacing any open one); any other attempt completes the open callback; "Do not contact" closes the client to outreach. Outbox rows are written in the same transaction, without the note. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#applySideEffects` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#recordDomainEvents` |
| 13 | The answer is stored with the attempt, so a retry with the same key gets the same body (200). | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/api/AttemptController.java#log` |
| 14 | Every 5 seconds the dispatcher sends due outbox rows to the audit trail through EventBridge. | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/event/EventDispatcher.java#scheduled` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/eventbridge/EventBridgeAuditSubscriber.java#deliver` |
| 15 | Unless the result was "no answer", the browser marks the client's reminders done in Client Management. Marking a reminder done, snoozing it or opening it again is audited in the same transaction (`CLIENT_REMINDER_COMPLETED`, `CLIENT_REMINDER_SNOOZED`, `CLIENT_REMINDER_REOPENED`); a save that changes nothing is not. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientReminderController.java#setReminderState` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientReminderService.java#set` |

### Related flow: Pre-meeting brief from Google Calendar

Reading the Agent's calendar needs the Google sign-in that dev configures only with `enable_case_gmail`.

```mermaid
%% id: f5-pre-meeting-brief
sequenceDiagram
  autonumber
  actor Agent as Agent (browser)
  participant Case as Case service (ECS)
  participant CM as Client Management (ECS)
  participant Google as Google Calendar API
  participant EO as Engagement and Outreach (ECS)

  Note over Agent,EO: every call goes through Edge (CloudFront → ALB), token + authorization check (S0a)
  Agent->>Case: GET /api/v1/mailbox/client-memory/meetings
  Case->>CM: GET /api/v1/clients, the Agent's clients and emails
  Note over Case: the Agent's own Google token,<br>refreshed if it has expired
  Case->>Google: GET calendar/v3/calendars/primary/events, last 48 h to next 7 days
  Google-->>Case: events with attendees
  Note over Case: keep events with a client's email as an attendee<br>Meet link kept back from the browser
  alt Calendar not connected or Google unavailable
    Case-->>Agent: 200 calendar NOT_CONNECTED or UNAVAILABLE, no meetings
  else read
    Case-->>Agent: 200 up to 10 upcoming, up to 5 to debrief
  end
  par brief for the meeting's client
    Agent->>CM: GET /api/v1/clients/{id}/notes
    CM-->>Agent: notes, pinned facts, remind dates
  and
    Agent->>CM: GET /api/v1/clients/reminders
    CM-->>Agent: reminders marked done
  and
    Agent->>Case: GET /api/v1/cases/by-client
    Case-->>Agent: open cases
  and
    Agent->>EO: GET .../clients/{id}/attempts?size=1
    EO-->>Agent: last contact
  end
  Note over Agent: buildBrief by fixed rules, no AI<br>each part shows on its own if a service is down
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Overview page and the client's page read the Agent's meetings with their clients. The same call refreshes the status of any notetaker the Agent sent. | `frontend/src/components/memory/MeetingBrief.tsx#useClientAgenda` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#meetings` |
| 2 | The case service reads the Agent's clients and their email addresses. An address two clients share is left out. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientAgendaService.java#agenda` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientDirectoryAdapter.java#myClients` |
| 3–4 | With the Agent's own Google token (a Calendar connection, or the Gmail connection when it has the Calendar scope) it reads the primary calendar once for the whole window. It keeps events with one of the Agent's clients as an attendee; an event with two of them is two meetings. Only the title, times and whether it is on Google Meet are passed on, and nothing is stored. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/meetings/MeetingSourceService.java#calendarAccessToken` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/meetings/GoogleCalendarAdapter.java#agenda` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientAgendaService.java#agenda` |
| 5–6 | Without a Calendar connection, or with Google down, the answer says so and the lists are empty. Otherwise it returns meetings under way or in the next 7 days, and meetings that ended in the last 48 hours and are not yet debriefed or dismissed. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientAgendaService.java#toDebrief` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/MeetingDebriefRepository.java` |
| 7–14 | For each upcoming meeting the browser reads the client's notes, the Agent's reminder states, open cases and the last contact, and builds the brief: pinned facts, notes and promises due by the meeting day (at most 5), open cases, last contact. A meeting that ended shows a Debrief prompt that opens the main flow. | `frontend/src/components/memory/MeetingBrief.tsx#ClientBrief` · `frontend/src/lib/meetingBrief.ts#buildBrief` · `frontend/src/components/memory/MeetingBrief.tsx#DebriefPrompts` |

### Related flow: Notetaker with consent (preview)

The AI notetaker is a preview: `enable_notetaker` is on by default, but it has not yet been tried in a real Google Meet call. It needs the Calendar connection from the flow above.

```mermaid
%% id: f5-notetaker-with-consent
sequenceDiagram
  autonumber
  actor Agent as Agent (browser)
  participant Case as Case service (ECS)
  participant Google as Google Calendar and Meet
  participant Vexa as Vexa (ECS on EC2, in the VPC)
  participant NT as notetaker-transcription (ECS)
  participant Tr as Amazon Transcribe streaming
  participant Audit as Audit (S0b)

  Note over Agent,Case: preview<br>calls go through Edge (CloudFront → ALB) and S0a
  Agent->>Case: POST /api/v1/mailbox/client-memory/notetakers clientAgreed true
  Case->>Google: read the event again from the Agent's calendar
  alt no Meet link, more than one client, or over 15 min before start
    Case-->>Agent: 422 notetaker-not-offered
  end
  Case->>Vexa: POST /bots meeting_url, recording off
  Vexa-)Google: bot joins the Meet call as a guest
  Case-)Audit: CASE_CLIENT_MEMORY_NOTETAKER_SENT, who confirmed and when
  Case-->>Agent: 201 notetaker JOINING
  loop while the call runs, per speaker
    Vexa->>NT: POST /v1/audio/transcriptions, shared token
    NT->>Tr: StartStreamTranscription
    Tr-->>NT: words and times
    NT-->>Vexa: segments, nothing kept
  end
  opt client changes their mind
    Agent->>Case: DELETE .../notetakers/{id}
    Case->>Vexa: DELETE /bots/{platform}/{code}
    Case-)Audit: CASE_CLIENT_MEMORY_NOTETAKER_STOPPED
  end
  Agent->>Case: GET .../notetakers/{id}/transcript, after the call
  Case->>Vexa: GET /transcripts/by-id/{id}
  Vexa-->>Case: lines with speakers and times
  Case-->>Agent: WebVTT text and speakers, not stored
  Note over Agent,Case: the Agent reads it with POST .../readings (main flow)
  Agent->>Case: POST .../meetings/debriefs
  Case->>Vexa: DELETE /meetings/{id}, transcript deleted
  Note over Case,Vexa: NotetakerSweep every 10 min deletes<br>transcripts 48 h after the meeting
```

| Step | What happens | Code |
|---|---|---|
| 1 | On an upcoming meeting's brief the Agent ticks that the client agreed and sends the notetaker. The tick is required. | `frontend/src/components/memory/MeetingBrief.tsx#NotetakerControl` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#sendNotetaker` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#send` |
| 2–3 | The case service reads the Agent's clients and the event again. It refuses an event that is not coming up, has no `https://meet.google.com/` link, has more than one of the Agent's clients, or starts more than 15 minutes from now. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientAgendaService.java#joinable` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/meetings/GoogleCalendarAdapter.java#meetUrl` |
| 4–5 | It asks Vexa, at `vexa.crm.local:8056` inside the VPC with its own key, for a bot with recording off. The bot joins as a named guest that someone in the call lets in. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/notetaker/VexaNotetakerAdapter.java#send` · `terraform/environments/dev/notetaker.tf#aws_ecs_service` · `terraform/environments/dev/notetaker.tf#aws_autoscaling_group` |
| 6 | The notetaker row and the audit row are written in one transaction. If that fails, the bot is taken out of the call. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/AuditOutbox.java#clientMemoryNotetakerSent` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#stopQuietly` |
| 7 | The browser shows the bot's status; each read of the meetings refreshes it from Vexa. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#refresh` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/MeetingNotetaker.java` |
| 8–11 | During the call Vexa sends each speaker's audio to the transcription service with a shared token. It streams the audio to Amazon Transcribe in `ap-southeast-1` and returns the segments. Its task role may call only `transcribe:StartStreamTranscription`. It stores and logs no audio and no words. | `services/notetaker-transcription/src/main/java/com/scrooge/crm/transcription/api/TranscriptionController.java#transcribe` · `services/notetaker-transcription/src/main/java/com/scrooge/crm/transcription/api/BearerTokenFilter.java` · `services/notetaker-transcription/src/main/java/com/scrooge/crm/transcription/infrastructure/TranscribeStreamingAdapter.java#recognize` · `terraform/environments/dev/notetaker.tf#aws_iam_role_policy` |
| 12–14 | If the client changes their mind, the Agent takes the bot out. Its transcript is not offered. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/ClientMemoryController.java#stopNotetaker` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#stop` |
| 15–18 | After the call, Debrief with transcript fetches what the bot heard from Vexa, which keeps it in its own `vexa` database on Aurora. The case service turns it into WebVTT text, guesses which speaker is the Agent, and stores nothing. The dialog then reads it as in the main flow. | `frontend/src/components/memory/MeetingBrief.tsx#DebriefPrompts` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#transcript` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/notetaker/VexaNotetakerAdapter.java#transcript` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerTranscripts.java#webVtt` |
| 19–20 | Answering the debrief prompt either way deletes the transcript from Vexa. A sweep every 10 minutes deletes the rest 48 hours after the meeting, taking out any bot still in a call first. The transcript stops being offered when its deletion is asked for. Each delete is read back, and a transcript Vexa still returns is retried and raises an alarm. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#release` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#purgeDue` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/notetaker/NotetakerSweep.java#purge` |

`enable_notetaker` is on by default: one Vexa host runs in an Auto Scaling group that replaces it in either zone (a bot in a call is lost with the host), the transcription service runs 2 to 6 tasks, and alarms and a dashboard watch them. If the bot dropped out more than 5 minutes before the meeting's end, or Vexa stops answering about it, the Agent is told to upload the call's transcript when they debrief. The notetaker stays a **preview** until one real Google Meet call passes, which needs a person to let the bot in.

## Audit actions

| Action | When | Where emitted |
|---|---|---|
| `CASE_CLIENT_MEMORY_READ` | A transcript or debrief was read for client memory; never any text | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/memory/ClientMemoryService.java#read` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/AuditOutbox.java#clientMemoryRead` |
| `CLIENT_READ` | The case service checked the client belongs to the Agent (speech session, reading, notetaker transcript) | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientService.java#getClient` |
| `CLIENT_NOTE_ADDED` / `CLIENT_NOTE_UPDATED` / `CLIENT_NOTE_DELETED` | A kept suggestion or typed note was saved, edited or removed; the text is encrypted in the event | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/client/ClientNoteService.java#audit` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuditAdapter.java#CANONICAL_ACTIONS` |
| `CASE_CREATED` | The Agent opened a proposed problem as a case | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#create` |
| `CASE_CLIENT_EMAIL_SENT` | A follow-up email went from the Agent's Gmail; never the subject or body | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/ClientEmailService.java#send` |
| `OUTREACH_ATTEMPT_LOGGED` | Every contact recorded | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#recordDomainEvents` · `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/infrastructure/event/AuditActions.java#of` |
| `CONTACT_RULE_OVERRIDDEN` | A contact was recorded after the Agent acknowledged soft rules | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#recordDomainEvents` |
| `CLIENT_OUTREACH_CLOSED` | A "do not contact" result closed the client to outreach | `services/engagement-outreach/src/main/java/com/scrooge/crm/engagementoutreach/domain/attempt/AttemptLoggingService.java#recordDomainEvents` |
| `CASE_CLIENT_MEMORY_NOTETAKER_SENT` | The Agent confirmed the client agreed and sent the notetaker (preview) | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#send` |
| `CASE_CLIENT_MEMORY_NOTETAKER_STOPPED` | The Agent took the notetaker out (preview) | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/notetaker/NotetakerService.java#stop` |

Also audited, with IDs only: a debrief answered (`CASE_CLIENT_MEMORY_DEBRIEF_ANSWERED`, the outcome as reason), a speech session started, a notetaker transcript read, and a transcript purged by the `system` actor. Reminders marked done, snoozed or opened again are audited in Client Management as `CLIENT_REMINDER_*`. Reads of the agenda and brief are not audited.

## NFR notes

- **Security: no audio or text kept by the CRM.** The browser streams speech straight to Transcribe on an address signed for 5 minutes; the case service only signs it (`TranscribePresigner.java`). The text, prompt and answer are never logged or stored (`ClientMemoryService.java`); only what the Agent keeps becomes a client note. Notetaker recording is off in the request and in Vexa's settings (`RECORDING_ENABLED = "false"` in `terraform/environments/dev/notetaker.tf`), and Vexa has no object storage.
- **Security: least privilege.** The case service task role has `transcribe:StartStreamTranscriptionWebSocket` and the transcription task role has `transcribe:StartStreamTranscription`, both on `*` because Transcribe streaming has no resource-level permissions (`terraform/environments/dev/services.tf#service_policy`, `terraform/environments/dev/notetaker.tf#aws_iam_role_policy`). Vexa's port 8056 is open only to the CRM's tasks (`aws_vpc_security_group_ingress_rule.vexa`).
- **Security: the model cannot write.** The model only suggests; code keeps a quote only when it is in the text, refuses quotes that look like instructions, and the prompt marks the text as untrusted (`ClientMemoryChecks.java#check`). Notes and cases are created by the Agent's own requests, with the Agent's own token, so normal ownership rules apply.
- **Security: consent.** The notetaker cannot be sent without the `clientAgreed` tick, only to a Google Meet link, only to a meeting with one client, and only from 15 minutes before the start. The tick is audited with who and when (`NotetakerService.java#send`). Known limit: Vexa reaches the transcription service with a shared static token.
- **Availability.** Each source of the Follow-ups board and the brief loads on its own, so one service down hides only its part (`useFollowUps.ts`, `MeetingBrief.tsx#ClientBrief`). With Bedrock down, reading answers 503 and the Agent can still type notes. With Transcribe or the model switched off, Speak is not offered (`ClientMemoryController.java#options`). The Bedrock call has a timeout (`BedrockLanguageModelAdapter.java`). A notetaker that cannot be reached leaves bot states as they were, and the sweep retries deletes (`NotetakerService.java#purgeDue`).
- **Consistency.** A contact is logged under a per-client advisory lock with an idempotency key, and the attempt, callback, closure and outbox rows commit together (`AttemptLoggingService.java#record`). Saving kept notes is one request per note, so a failure part-way leaves the unsaved items in the dialog (`ClientMemoryDialog.tsx`). A debrief answer is stored once per Agent, event and client (`ClientAgendaService.java#record`).
- **Scalability and cost.** The calendar is read once per agenda request for the whole window, not once per client (`GoogleCalendarAdapter.java#agenda`). The notetaker costs about USD 140 a month while on, plus Transcribe per second of audio sent (`terraform/environments/dev/variables.tf`). The bot re-sends a speaker's unsettled window until it settles, so each second of speech is billed more than once; dev sends every 4 seconds and settles by 20, about half the requests of Vexa's defaults. [The real-call check](../../cloud/operations.md#check-the-notetaker-in-a-real-call) measures how many times; one t3.large Vexa host and 2 transcription tasks run, scaling to 6 on CPU (`terraform/environments/dev/notetaker.tf`).
