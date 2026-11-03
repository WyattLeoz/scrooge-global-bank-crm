# Feature 4: Smart Case Desk

Clients email their Agent to change their details, dispute a charge or ask a question. Each email has to be read, sorted, checked against the client's records and answered, and attached documents have to be read too. Smart Case Desk turns client emails in the Agent's own Gmail into cases, reads attachments, runs checks, and drafts a reply for the Agent to edit and send.

Why AI: emails and documents are free text, and fixed rules sort and read them poorly. Bedrock Nova Lite picks a category, drafts replies and drafts priority rules. Nova Pro reads documents into fixed fields. Code checks every answer and never trusts it as given. A category must be one known value with a confidence between 0 and 1. Document checks are fixed rules over the fields the model read. Before a draft is shown, code checks it for promised outcomes, masks long numbers and NRICs, and adds warnings. The model never decides an outcome, ranks a case or sends anything. Without the model, code still does the job: keyword rules sort emails (and the Agent confirms the category), a template writes the reply, and the Agent writes priority rules by hand.

## AWS view

![D4 Smart Case Desk: AWS components and the numbered steps of the main flow](../diagrams/d4-smart-case-desk.png)

The numbered steps in the picture match the main sequence diagram below, "From a client email to a sent reply".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)). Every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

### From a client email to a sent reply

Gmail and Calendar work only while `enable_case_gmail` is on. Without it the case service has no Google OAuth credentials, the `case-intake` queue does not exist, and the mailbox reports "not configured" (HTTP 503 on connect).

```mermaid
%% id: f4-email-to-sent-reply
sequenceDiagram
  autonumber
  actor A as Agent
  participant E as Edge (CloudFront → ALB)
  participant CS as Case service
  participant CM as Client Management
  participant G as Google Gmail
  participant BR as Amazon Bedrock
  participant S3 as S3 documents bucket
  participant Q as SQS queues
  participant DR as Document reader Lambda
  A->>E: Fetch emails
  E->>CS: POST /api/v1/mailbox/fetch
  Note over CS: token + authorization check (S0a)<br>the 5-minute sync starts at step 4 for every Agent
  CS->>CM: list my clients (Agent's token)
  CS->>G: search for new message ids
  CS-)Q: one message per new email to case-intake
  Note over CS: Fetch replies now: "n new emails are being sorted"
  Q-)CS: the intake worker takes a message
  CS->>G: read the email
  alt model on and answer usable
    CS->>BR: classify the email (Nova Lite)
  else model off, failed, or unusable twice
    Note over CS: keyword rules decide
  end
  Note over CS: open case, checklist, timeline<br>CASE_CREATED, CASE_CLASSIFIED to outbox (S0b)<br>keyword or low confidence: Agent confirms
  CS->>S3: put attachment copied from Gmail
  S3-)Q: ObjectCreated under cases/ to document-reads
  Q-)DR: read request (batch of 1)
  DR->>BR: read the document (Nova Pro)
  DR-)Q: result to document-readings
  CS->>Q: poll document-readings
  Note over CS: requested change and fixed-rule checks stored
  A->>CS: Draft reply (through Edge)
  CS->>CM: profile, accounts, transactions
  CS->>BR: write the draft (Nova Lite)
  Note over CS: code checks outcome claims, masks long numbers,<br>adds warnings. Model off or records down: template<br>CASE_REPLY_DRAFTED to outbox (S0b)
  A->>CS: send the edited reply
  CS->>G: send in the client's thread
  Note over CS: CASE_REPLY_SENT to outbox (S0b)
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent presses Fetch on the Case Desk. Fetching is optional: the 5-minute sync finds the same emails. | `frontend/src/components/cases/GmailFetchActions.tsx#fetchNow` |
| 2 | The request reaches the case service through the edge. The staff guard asks User Management for the caller's current role (S0a). | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/MailboxController.java#fetch` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/security/StaffReadGuard.java#configure` · `terraform/environments/dev/variables.tf#enable_case_gmail` |
| 3 | The case service reads the Agent's client list from Client Management with the Agent's own token and keeps a copy of the contacts for up to 24 hours, which the sync and the worker use. An email address shared by two clients is left out. If the list cannot be read, nothing is queued (502). | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeService.java#fetch` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeStore.java#refreshClients` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientDirectoryAdapter.java#myClients` |
| 4 | With the Agent's Gmail access token, it searches with the Agent's fetch preferences (up to 50 messages). Every 5 minutes one case service task, holding a Postgres advisory lock, runs the same search for every connected Agent. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeService.java#sync` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeService.java#syncAll` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/GmailQuery.java#build` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/GmailRestAdapter.java#searchMessageIds` |
| 5 | Each message not yet imported or queued is claimed and sent to the `case-intake` queue. The message holds the Agent and Gmail's message id, never the email. Fetch then returns without waiting for the model. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeStore.java#claim` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/MailIntakeQueueAdapter.java#send` · `terraform/environments/dev/case-intake.tf#case_intake_queue` |
| 6 | Every case service task long-polls the queue (20 s) and hands each message to the intake worker. A message that fails is delivered again, and after 5 tries it goes to the dead-letter queue, which raises an alarm. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/MailIntakeScheduler.java#poll` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/MailIntakeScheduler.java#take` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeWorker.java#process` · `terraform/environments/dev/case-intake.tf#aws_cloudwatch_metric_alarm` |
| 7 | The worker reads the email. It skips one already imported and calendar invitations. A reply in an open case's thread from that case's client is added to the case (`CASE_CLIENT_REPLIED`). Mail from anyone who is not one of the Agent's clients is left alone. The same email delivered twice is still one case. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/GmailRestAdapter.java#message` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailIntakeWorker.java#process` |
| 8 | A new client email is classified through the Bedrock Converse API. The prompt treats the email as untrusted data. The answer must be one JSON object with a known category and a confidence from 0 to 1. An unusable answer is asked for once more. If the model is off, fails or answers badly twice, keyword rules decide. Keyword answers, and answers below confidence 0.6, are marked for the Agent to confirm. The case is then opened with its email, attachments, checklist and timeline in one transaction, with `CASE_CREATED` and `CASE_CLASSIFIED` in the audit outbox. The Agent confirms a marked category later (`CASE_CATEGORY_CONFIRMED`). | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/classification/RequestClassifier.java#classify` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/classification/KeywordClassifier.java#classify` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/classification/BedrockLanguageModelAdapter.java#complete` · `terraform/environments/dev/variables.tf#case_classification_model_id` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#openFromEmail` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#confirmCategory` |
| 9 | Each PDF or image attachment is copied from Gmail into the documents bucket under `cases/<case id>/<attachment id>`. This is best effort: a file that cannot be stored never fails the message. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java#read` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/AwsDocumentPipelineAdapter.java#store` |
| 10 | S3 sends an object-created event for the `cases/` prefix to the `document-reads` queue. | `terraform/environments/dev/documents.tf#aws_s3_bucket_notification` · `terraform/environments/dev/documents.tf#aws_sqs_queue_policy` |
| 11 | SQS triggers the document reader Lambda one message at a time, at most 5 at once. | `terraform/environments/dev/documents.tf#aws_lambda_event_source_mapping` · `lambdas/document-reader/reader/handler.py#process` |
| 12 | The Lambda sends the file to Nova Pro and checks the answer in code. | `lambdas/document-reader/reader/handler.py#read_file` · `lambdas/document-reader/reader/extract.py#read` · `terraform/environments/dev/documents.tf#document_model_id` |
| 13 | The result, keyed by the file's S3 key, goes to the `document-readings` queue. | `lambdas/document-reader/reader/handler.py#process` · `terraform/environments/dev/documents.tf#document_queue` |
| 14 | A poller on every case service task long-polls the readings queue. It adds the change the client asked for and runs the fixed-rule checks, then deletes the message. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/ReadingsPoller.java#poll` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java#apply` |
| 15 | On the case page the Agent presses Draft reply. | `frontend/src/components/cases/CaseWorkspace.tsx#draftReply` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#replyDraft` |
| 16 | The case service loads the client's profile, accounts and the last 90 days of transactions from Client Management with the Agent's token. Rule-based findings match amounts the client mentioned. Checked meeting notes from Client Memory (Feature 5) add the client's own words. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/context/CaseContextService.java#contextFor` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientRecordsAdapter.java#load` |
| 17 | The same Nova Lite model writes the draft from the case facts. If the draft says a change was made or an outcome is settled, it is asked for once more without the claim, and then the template is used instead. Code then cuts text after the sign-off, masks long numbers and NRICs, and adds warnings for refunds, numbered steps, case numbers and "we can see a charge" when no finding matched. If the model is off or Client Management is down, the template writes the draft. Nothing is sent. `CASE_REPLY_DRAFTED` records the draft's source, with no text. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/drafting/ReplyDraftService.java#draft` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/drafting/ReplyWriter.java#check` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/drafting/ReplyWriter.java#claimedOutcome` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordDraft` |
| 18 | The Agent edits the text and sends it. | `frontend/src/components/cases/CaseWorkspace.tsx#sendReply` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#reply` |
| 19 | The reply goes from the Agent's own Gmail, threaded under the client's last email. It is recorded on the case (`CASE_REPLY_SENT`) only after Gmail accepts it. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/CaseMailService.java#reply` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/GmailRestAdapter.java#send` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordReply` |

### Attachment to reading and checks

```mermaid
%% id: f4-attachment-reading-checks
sequenceDiagram
  autonumber
  actor A as Agent
  participant CS as Case service
  participant CM as Client Management
  participant G as Google Gmail
  participant S3 as S3 documents bucket
  participant RQ as SQS document-reads
  participant DR as Document reader Lambda
  participant BR as Amazon Bedrock
  participant RD as SQS document-readings
  A->>CS: Fetch brings an attachment, or Read again
  alt not PDF or image, or over the size limit
    Note over CS: reading UNSUPPORTED, nothing sent
  else already stored (Read again)
    CS-)RQ: bucket and key
  else first read
    CS->>G: get the attachment bytes
    CS->>S3: put cases/case-id/attachment-id (KMS)
    S3-)RQ: ObjectCreated event
  end
  Note over CS: reading READING
  RQ-)DR: one message
  DR->>S3: head and get the file
  alt gone, wrong type, or bytes do not match the type
    DR-)RD: FAILED or UNSUPPORTED result
  else readable
    DR->>BR: Converse with the file (Nova Pro)
    Note over DR: answer checked in code, asked once more if unusable<br>judging notes dropped, NRIC masked
    alt Bedrock throttled, down or timed out
      DR-->>RQ: batch item failure, tried again
      Note over RQ: after 5 receives, dead-letter queue
    else answered
      DR-)RD: READ result with the fields
    end
  end
  CS->>RD: long poll (10 s)
  opt name-change proof with no new name read
    CS->>BR: new name the email asks for (Nova Lite)
  end
  Note over CS: requested address or name kept only if in the email<br>DocumentChecks: fixed rules, PASS, FAIL or UNKNOWN
  CS->>RD: delete the message
  Note over RD: not applied: delivered again, then dead-lettered
  Note over CS: no result in 45 minutes: FAILED, read again
  A->>CS: GET /api/v1/cases/{caseNumber}/document-checks
  CS->>CM: client name and records
  CS-->>A: readings, checklist item, checks with evidence
```

| Step | What happens | Code |
|---|---|---|
| 1 | A Fetch brings an attachment (on a new case or a client reply), or the Agent presses Read again. Only PDF, PNG, JPEG, WebP and GIF files up to Bedrock's size limits are sent. Other files are stored as UNSUPPORTED. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java#read` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/CaseMailService.java#readAttachment` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#readAttachment` |
| 2 | A file still in the bucket is queued again directly with its bucket and key. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/AwsDocumentPipelineAdapter.java#readAgain` |
| 3 | Otherwise the file is downloaded from the Agent's Gmail. This also covers a file deleted after the retention period. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/gmail/GmailRestAdapter.java#attachment` |
| 4 | It is stored in the bucket, encrypted with the bucket's default KMS key. The case service may write only under `cases/`. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/AwsDocumentPipelineAdapter.java#store` · `terraform/environments/dev/documents.tf#aws_s3_bucket_server_side_encryption_configuration` · `terraform/environments/dev/services.tf#client-request-case-management` |
| 5 | S3 queues the read request. Only this bucket, in this account, may send to the queue. | `terraform/environments/dev/documents.tf#aws_s3_bucket_notification` · `terraform/environments/dev/documents.tf#document_reads` |
| 6 | The Lambda takes one message per call (batch size 1, at most 5 calls at once). | `terraform/environments/dev/documents.tf#aws_lambda_event_source_mapping` · `lambdas/document-reader/reader/handler.py#handler` |
| 7 | It checks the file's type and size, then reads the bytes. | `lambdas/document-reader/reader/handler.py#read_into` |
| 8 | A file that is gone, of the wrong type, or whose first bytes do not match its type gets a FAILED or UNSUPPORTED result. It is never sent to the model. | `lambdas/document-reader/reader/extract.py#unsupported` · `lambdas/document-reader/reader/extract.py#wrong_contents` |
| 9 | Nova Pro reads the file into fixed fields. Code checks the JSON and asks once more if it is unusable. It drops model warnings except ONE_SIDE, drops notes on the document that try to judge it, and masks identity numbers. | `lambdas/document-reader/reader/handler.py#bedrock_model` · `lambdas/document-reader/reader/extract.py#_read` · `lambdas/document-reader/reader/extract.py#parse` |
| 10 | On Bedrock throttling, outage or timeout, the message is reported as a batch item failure and tried again. After 5 receives it goes to the dead-letter queue. | `lambdas/document-reader/reader/handler.py#transient` · `terraform/modules/sqs/main.tf#aws_sqs_queue` |
| 11 | A good read goes to the readings queue with the model id and the fields. | `lambdas/document-reader/reader/handler.py#process` |
| 12 | The case service poller long-polls (10 s, up to 10 messages). The reading is matched to its attachment by the case and attachment ids in the key. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/ReadingsPoller.java#poll` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/AwsDocumentPipelineAdapter.java#results` |
| 13 | For a name-change proof with no new name read, Nova Lite is asked what name the email requests. The requested address or name is kept only if every part of it appears in the client's email. The checklist item and fixed-rule checks are then worked out and stored. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/RequestedChanges.java#add` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentChecks.java#requirementFor` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentChecks.java#check` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java#apply` |
| 14 | The message is deleted only after it is applied. A message that cannot be parsed or applied stays on the queue and is dead-lettered. A reading with no result after 45 minutes is marked FAILED so the Agent can read it again. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/ReadingsPoller.java#apply` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/documents/ReadingsPoller.java#expireStale` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java#expireStale` |
| 15 | The case page asks for the document checks. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#documentChecks` |
| 16 | The checks run again against the client's name in Client Management and the amounts the client wrote. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentCheckService.java#forCase` |
| 17 | Each attachment comes back with its reading, the checklist item it is evidence for, and each check's outcome and evidence. The Agent still marks the checklist item. A check never decides that a document is genuine. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#updateRequirement` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#updateRequirement` |

### AI drafts priority rules, the Agent saves them

```mermaid
%% id: f4-priority-rules
sequenceDiagram
  autonumber
  actor A as Agent
  participant E as Edge (CloudFront → ALB)
  participant CS as Case service
  participant BR as Amazon Bedrock
  participant DB as Case database (Aurora)
  A->>E: describe the order in own words
  E->>CS: POST /api/v1/cases/priority-rules/draft
  Note over CS: token + authorization check (S0a)<br>on-screen rules validated, else saved rules used
  alt model off
    CS-->>A: 400, add rules by hand
  else model on
    CS->>BR: write rules in the fixed format (Nova Lite)
    Note over CS: parse and PriorityRules.validate<br>unusable: asked once more, then 400
    CS-->>A: draft rules and notes, nothing saved
  end
  A->>CS: PUT /api/v1/cases/priority-rules (edited rules)
  CS->>DB: validate, save the Agent's rule set
  CS-->>A: saved rules
  Note over CS: not audited today
  A->>CS: GET /api/v1/cases
  CS->>DB: open cases, latest messages, flags
  Note over CS: PriorityRules.rank in code, the model never ranks
  CS-->>A: cases in priority order
```

| Step | What happens | Code |
|---|---|---|
| 1 | On the priority rules page the Agent writes how cases should be ordered, for example "stolen cards first". | `frontend/src/pages/PriorityRulesPage.tsx#PriorityRulesPage` |
| 2 | The case service validates the rules on screen and falls back to the saved rules if they are invalid. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/PriorityRuleController.java#draft` |
| 3 | With the model off, drafting is refused and the Agent adds rules by hand. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityRuleDrafter.java#draft` |
| 4 | Nova Lite writes rules in the fixed JSON format (temperature 0). Code parses and validates them, leaves out rules with no condition, and asks once more if the answer is unusable. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityRuleDrafter.java#parse` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityRules.java#validate` |
| 5 | The draft and the model's notes go back to the Agent. Nothing is saved. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityRuleDrafter.java#draft` |
| 6 | The Agent edits the rules and saves them. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/PriorityRuleController.java#save` |
| 7 | The rules are validated again and stored as the Agent's own rule set. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityService.java#save` |
| 8 | The saved rules come back. Saving is not audited today. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityService.java#rulesFor` |
| 9 | The case list is requested. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#list` |
| 10 | Each open case is ranked in code from its facts: the latest message, flags and time. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#ranks` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityRules.java#rank` |
| 11 | Cases come back in priority order. Cases that match no rule come last. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#sortKey` |

### Repeat merge, suggested then confirmed

```mermaid
%% id: f4-repeat-merge
sequenceDiagram
  autonumber
  actor A as Agent
  participant E as Edge (CloudFront → ALB)
  participant CS as Case service
  participant DB as Case database (Aurora)
  participant AU as Audit (S0b)
  A->>E: open a case
  E->>CS: GET /api/v1/cases/{caseNumber}
  Note over CS: token + authorization check (S0a)
  CS->>DB: Agent's open cases, same client and category
  Note over CS: RepeatCases.find: opened up to 30 days before, and<br>same subject, a shared number, or mostly the same words<br>pairs the Agent dismissed are skipped
  CS-->>A: case with the repeat suggestion and reasons
  alt Agent merges
    A->>CS: POST /api/v1/cases/{caseNumber}/merge
    CS->>DB: move emails, attachments, meeting notes<br>settle checklist, repeat REJECTED
    CS-)AU: CASE_STATUS_CHANGED, CASE_EDITED to outbox
    CS-->>A: the case that carries on
  else Agent says it is not a repeat
    A->>CS: POST /api/v1/cases/{caseNumber}/not-a-repeat
    CS->>DB: save the dismissal
    CS-)AU: CASE_EDITED to outbox
    CS-->>A: case, no longer suggested
  end
  Note over CS: later email in the merged thread goes to the case that carries on
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent opens a case. | `frontend/src/pages/CaseWorkPage.tsx#CaseWorkPage` |
| 2 | The case service loads it. Only the case's own Agent is offered a merge, not an administrator reading it. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#get` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#repeatOf` |
| 3 | It finds the Agent's other open cases for the same client and category. No model is involved: this is a pure comparison in code. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/RepeatCases.java#find` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/RepeatCases.java#WINDOW` |
| 4 | The suggestion comes back with its reasons, in plain words. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/RepeatCases.java#inCommon` |
| 5 | The Agent confirms the merge. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#merge` |
| 6 | In one transaction, the repeat's emails, attachments and meeting notes move to the earlier case. Checklist items it settled settle the same pending items there. The repeat is rejected and points to the earlier case. Only open cases of the same client can merge, and an approved case cannot. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#merge` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#settleFrom` |
| 7 | Both timeline events are written to the audit outbox in the same transaction. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/AuditOutbox.java#AuditOutbox` |
| 8 | The case that carries on comes back. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#merge` |
| 9 | Or the Agent says it is not a repeat. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#notARepeat` |
| 10 | The dismissal is stored, so the pair is not suggested again. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#notARepeat` |
| 11 | It is recorded as `CASE_EDITED`. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/AuditOutbox.java#AuditOutbox` |
| 12 | The case comes back without the suggestion. Later mail in a merged case's thread follows the merge chain to the open case. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#openCaseInThread` |

### Case completed, profile update and check-in

```mermaid
%% id: f4-complete-profile-check-in
sequenceDiagram
  autonumber
  actor A as Agent
  participant E as Edge (CloudFront → ALB)
  participant CS as Case service
  participant CM as Client Management
  participant EO as Engagement & Outreach
  participant AU as Audit (S0b)
  A->>E: Complete, with the confirmed profile changes
  E->>CS: POST /api/v1/cases/{caseNumber}/status (COMPLETED)
  Note over CS: token + authorization check (S0a)<br>personal details change in APPROVED only
  CS->>CM: GET the client's profile (Agent's token)
  CS->>CM: PUT the merged profile with recordVersion
  alt Client Management refuses or is down
    CM-->>CS: error
    CS-->>A: 403, 409, 422 or 502, case stays APPROVED
  else written
    CM-->>CS: updated (CLIENT_UPDATED in its own audit)
    CS-)AU: CASE_STATUS_CHANGED to outbox
    CS-->>A: case COMPLETED
  end
  Note over A: later, on the Follow-ups board
  A->>CS: GET /api/v1/cases/by-client
  CS-->>A: open cases, cases completed in the last 30 days
  A->>EO: any DO_NOT_CONTACT attempt for this client
  EO-->>A: yes or no
  Note over A: check-in 3 days after completion,<br>left out for a client who asked not to be contacted
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Agent completes an approved personal-details case with the changes they confirmed. A case can be approved only when every checklist item is received or not applicable. Other categories complete as a plain status change. | `frontend/src/pages/CaseWorkPage.tsx#moveTo` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#changeStatus` |
| 2 | The status route sends a completion with profile changes to the profile update. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#changeStatus` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/context/ClientProfileUpdateService.java#complete` |
| 3 | The case service reads the current profile from Client Management with the Agent's own token, marked as user-initiated. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientProfileAdapter.java#apply` |
| 4 | It writes the merged profile with the record version it read, so a concurrent edit is refused rather than overwritten. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientProfileAdapter.java#merged` |
| 5 | Client Management refuses the write or cannot be reached. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/crm/RestClientProfileAdapter.java#failure` |
| 6 | The case stays APPROVED and nothing changed on the client. Pressing Complete again writes the same values again. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/error/GlobalExceptionHandler.java#handleProfileUpdate` |
| 7 | Client Management records its own `CLIENT_UPDATED` audit event. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/eventbridge/CanonicalAuditPublisher.java#"CLIENT_UPDATED"` |
| 8 | Only after the write does the case move to COMPLETED, with the changed fields in the timeline note. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#changeStatus` |
| 9 | The completed case comes back. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/context/ClientProfileUpdateService.java#complete` |
| 10 | The Follow-ups board asks for the Agent's cases by client. | `frontend/src/components/followUps/useFollowUps.ts#useFollowUps` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/CaseController.java#byClient` |
| 11 | Open cases and cases completed in the last 30 days come back. A case completed by the client's previous Agent is marked as handed over. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#clientCases` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#RECENTLY_COMPLETED` |
| 12 | For each client with a check-in, the browser asks Engagement & Outreach whether the client asked not to be contacted. | `frontend/src/api/outreach.ts#attempts` |
| 13 | The check-in is due 3 days after completion. It is left out for a client who asked not to be contacted. | `frontend/src/lib/reminders.ts#fromFixedCase` · `frontend/src/lib/reminders.ts#CHECK_IN_AFTER_FIX_DAYS` |

## Audit actions

Every case timeline event writes one metadata-only row to the case service's audit outbox, in the same transaction. The action is `CASE_` followed by the event type. A scheduler publishes rows to EventBridge (S0b). No subject, body or document content is recorded.

| Action | When | Where emitted |
|---|---|---|
| `CASE_CREATED` | A case is opened from an email or by hand | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#openFromEmail` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#create` |
| `CASE_CLASSIFIED` | The category is set on intake, by the model or keyword rules | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#openFromEmail` |
| `CASE_CLIENT_REPLIED` | A later client email in the case's thread is added | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordClientReply` |
| `CASE_STATUS_CHANGED` | A status change, including a merge (repeat rejected) and completion | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#changeStatus` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#merge` |
| `CASE_DUE_DATE_CHANGED` · `CASE_CATEGORY_CHANGED` · `CASE_CATEGORY_CONFIRMED` · `CASE_MERGED` · `CASE_MARKED_NOT_REPEAT` · `CASE_HANDED_OVER` · `CASE_CHECK_IN_HANDED_OVER` | Details or due date edited, category changed or confirmed, a repeat merged into this case, not a repeat, a case or its check-in handed over. Readers still accept the older `CASE_EDITED`. | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java` |
| `CASE_REQUIREMENT_UPDATED` | A checklist item is marked received, not applicable or pending | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#updateRequirement` |
| `CASE_REPLY_SENT` | A reply was sent through Gmail | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordReply` |
| `CASE_FLAGGED` · `CASE_UNFLAGGED` | The Agent flags or unflags a case | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#flag` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#unflag` |
| `CASE_MEETING_NOTE_ADDED` · `CASE_MEETING_NOTE_REMOVED` | A checked meeting note from Client Memory (Feature 5) is added to or removed from a case | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/meetings/MeetingNoteStore.java#MeetingNoteStore` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordMeetingEvent` |
| `CASE_CLIENT_EMAIL_SENT` | An Agent emails a client from outside a case, for example a reminder | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/ClientEmailService.java#send` |
| `CASE_REPLY_DRAFTED` | A draft reply is made, with its source as `origin` (`AI_MODEL` or `STANDARD_REPLY`); no text | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/CaseService.java#recordDraft` |
| `CASE_PRIORITY_RULES_SAVED` · `CASE_PRIORITY_RULES_RESET` · `CASE_PRIORITY_RULES_DRAFTED_BY_AI` | Priority rules are saved, reset, or drafted by the model | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/priority/PriorityService.java` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/api/PriorityRuleController.java` |
| `CASE_MAILBOX_CONNECTED` · `CASE_MAILBOX_DISCONNECTED` · `CASE_CALENDAR_CONNECTED` · `CASE_CALENDAR_DISCONNECTED` | The Agent connects or disconnects Gmail or Calendar | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/MailboxConnectionService.java` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/meetings/MeetingSourceService.java` |
| `CASE_DOCUMENT_READ_REQUESTED` · `CASE_DOCUMENT_CHECKED` | A document is sent for reading, and its checks are stored (outcome only) | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/documents/DocumentReadingService.java` |
| `CASE_ATTACHMENT_DOWNLOADED` | The Agent opens an attachment | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/domain/mailbox/CaseMailService.java` |
| (publishing) | Every 5 s the pending outbox rows go to EventBridge | `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/audit/CaseAuditScheduler.java#dispatch` · `services/client-request-case-management/src/main/java/com/scrooge/crm/clientrequest/infrastructure/audit/CaseAuditPublisher.java#publish` |

A Fetch or sync that opens no case is not audited. Audit records carry IDs, codes and the optional `origin`, never email text or quotes. The `CASE_CLIENT_MEMORY_*` actions belong to Feature 5.

## NFR notes

- **Availability.** The case service runs two tasks (`terraform/modules/ecs-service/main.tf#desired_count`). Fetch never waits for the model. On any model failure, keyword rules decide (`RequestClassifier.java#classify`). Each email is its own queue message, so one bad message never loses the rest; a message that fails 5 times goes to the `case-intake` dead-letter queue, which raises an alarm (`MailIntakeWorker.java#process`, `terraform/environments/dev/case-intake.tf`). Attachment reading is best effort during intake. The reader retries Bedrock outages through SQS and dead-letters after 5 receives (`terraform/modules/sqs/main.tf#aws_sqs_queue`). A reading that never returns is marked FAILED after 45 minutes (`DocumentReadingService.java#STALE`). If Client Management is down, Draft reply falls back to the standard template, and Complete fails without changing the case.
- **Security.** Gmail refresh tokens are stored AES-GCM encrypted, with the key in Secrets Manager (`infrastructure/gmail/AesGcmCredentialCipherAdapter.java`, `terraform/environments/dev/services.tf#CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY`). The OAuth callback needs the one-time state, an HttpOnly binding cookie and the server-held PKCE verifier (`MailboxController.java#callback`). Documents are encrypted with the main KMS key, expire after `document_retention_days`, and only this bucket may queue reads (`terraform/environments/dev/documents.tf#aws_s3_bucket_lifecycle_configuration`, `#document_reads`). The case service can put and get only under `cases/`. Every prompt treats client text as untrusted. Code checks each model answer, and a draft is never sent without the Agent. The Lambda and the case service log only failure types, never content. Attachments always download as files with `nosniff` (`CaseController.java#attachment`). Client Management calls carry the Agent's own token, so Client Management judges the real user.
- **Consistency.** The Gmail message id is unique, so a repeated Fetch, an overlapping sync or a second delivery of one queue message never creates a duplicate case (`MailIntakeWorker.java#process`, the `DataIntegrityViolationException` branch). Audit rows are written in the same transaction as their timeline event (`CaseService.java#record`). A reading is matched by the ids in its S3 key, not by the stored key, because S3 can queue the read before that key is committed (`DocumentReadingService.java#attachmentFor`). The profile write carries `recordVersion`, and the case completes only after the write succeeds (`ClientProfileUpdateService.java#complete`). A reply is recorded only after Gmail accepts it (`CaseMailService.java#reply`). A merge runs in one transaction.
- **Scalability.** A Fetch handles up to 50 messages (`crm.client-request.gmail.max-messages-per-fetch`). Fetch only queues the emails; the intake worker on every case service task sorts them from the `case-intake` queue, so a large Fetch returns at once and the model's speed limits only how soon the cases appear (`terraform/environments/dev/case-intake.tf`). Document reading is asynchronous and capped at 5 concurrent Lambda calls, which keeps Bedrock calls inside quota (`terraform/environments/dev/documents.tf#aws_lambda_event_source_mapping`). Every case service task polls the readings queue, and SQS hands each result to one task (`ReadingsPoller.java#poll`).
