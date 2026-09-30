# Feature 5 — Meeting Context AI Copilot (source spec)

Verbatim team specification. **This file is the source of truth for scope.**
The engineering distillation is `feature-05-meeting-context-copilot.md`; if the
two disagree, this file wins and the other must be corrected.

Owner: Kai Zhe.

## Overview

This feature helps agents prepare for upcoming client interactions by gathering
relevant client information from the CRM and approved external sources, then
letting the agent converse with an AI meeting copilot grounded in that
context. The copilot answers questions, drafts talking points, and drafts
follow-up material in a chat; any reply the agent finds useful can be saved as
a reviewable draft document, the same way the earlier Smart Meeting Pack
worked - only produced conversationally, on request, instead of as a fixed
two-document batch generated up front.

The feature retrieves client profile data, relationship history, transactions,
previous notes, upcoming meetings, and relevant external context such as emails,
calendar events, and meeting notes. It then selects the information relevant to
the upcoming interaction and generates useful preparation material such as
meeting summaries, talking points, questions, missing-document reminders, and
follow-up drafts.

The CRM remains the system of record for client and relationship information.
MCP connectors are used as the integration layer for approved external sources
such as Gmail, Google Calendar, and Zoom. **MCP itself is not treated as the
innovation.**

The aim is to reduce manual preparation, prevent important client context from
being missed, and help agents conduct more consistent interactions while keeping
the agent in control of all AI-generated output.

## User flow

The main user is an Agent preparing for an upcoming client meeting.

1. **Open an upcoming client meeting.** The Agent opens a scheduled meeting from
   the client profile or Meeting Prep page. The meeting may come from the CRM or
   an approved connected calendar source.
2. **Check client access.** Before retrieving any client information, the system
   verifies that the Agent is authorized to access the selected client.
3. **Gather CRM information** from Scrooge Global Bank: client profile and goals;
   verification status; existing CRM notes; previous interactions and follow-ups;
   required or missing documents; relevant transaction information.
4. **Gather external information** where available, using MCP connectors or
   connector adapters: recent Gmail conversations; Google Calendar meeting
   information; Zoom meeting notes or transcripts; other approved communication
   records.
5. **Prepare the client context.** Combine retrieved information into a
   meeting-specific context snapshot. Before sending anything to the AI model the
   system removes duplicate information, excludes unnecessary records, limits the
   amount of context passed to the model, and keeps references to the original
   sources. The system does **not** send every available client record to the AI.
6. **Chat with the meeting copilot.** The Agent asks the copilot questions in
   natural language, grounded only in the prepared context snapshot. The
   copilot can surface: the meeting objective; important recent client
   changes; relevant transaction insights; previous commitments or unresolved
   issues; suggested talking points; questions the Agent may want to ask;
   missing-document reminders; recommended next steps; a proposal outline; a
   follow-up email or client recap draft - whichever the Agent asks for, in
   any order, over as many turns as needed.
7. **Show supporting sources.** The Agent can see which CRM records and external
   sources contributed. Source information can include source type, source
   record, timestamp, meeting reference, and the generated document associated
   with the source.
8. **Review the generated content.** A chat reply is conversational scratch
   space until the Agent chooses to save it as a document. Once saved, that
   draft can be edited, regenerated, or approved for further use, the same as
   before; the Agent can also keep chatting instead, or ignore a reply and
   handle the interaction manually. **AI-generated emails, documents, or
   recommendations are never automatically sent to the client.**
9. **Check document readiness.** The Meeting Prep page shows which outputs are
   Not generated / Ready for review / Needs review / Ready to share.
10. **Identify missing client information** such as payslips, CPF statements,
    bank statements, policy schedules, proof of address.
11. **Conduct the client interaction.** The AI remains an assistance tool; the
    Agent decides what is appropriate to use.
12. **Generate follow-up material.** After the meeting the Agent can provide
    notes or action items and generate a follow-up email draft, client recap,
    action-item summary, or recommended next steps.
13. **Save the outcome.** Generated documents, review status, meeting context,
    source references and selected follow-up information are saved back into the
    relationship record.
14. **Record important events**: meeting-pack generation, regeneration, agent
    review, document approval, export or sharing, connector retrieval used
    during generation, processing failures.

If AI generation or external-source retrieval fails, the Agent can continue
preparing for the meeting manually.

**Worked example.** An Agent has a meeting with a client tomorrow. The Agent
opens the Meeting Prep page and builds a context snapshot. The system
retrieves the client's profile, financial goals, previous CRM notes, recent
transaction summary, upcoming Google Calendar event, and recent Gmail context.
The Agent asks the copilot "what should I know before this meeting?" and the
reply highlights that the client recently made a large transfer and still has
an outstanding document from the previous interaction, with suggested
questions to raise. The Agent then asks for talking points, saves that reply
as a draft, and edits it before using it during the meeting.

## Responsibility breakdown

Four backend responsibilities, each implementable as a module in one application.

| Component | Responsibilities |
| --- | --- |
| **1. Meeting and Context Management** | Identify the selected meeting; verify Agent-to-client access; retrieve client profiles, goals, CRM notes, document status, relationship history and meeting information; select relevant context; normalize and deduplicate; maintain meeting-specific context snapshots. |
| **2. External Integration and Transaction Context** | Retrieve approved external information through MCP connectors or adapters (Gmail, Google Calendar, Zoom); retrieve transaction information from Scrooge Global Bank; convert raw transactions and external records into bounded context suitable for meeting preparation. |
| **3. AI Generation and Recommendations** | Hold a chat conversation with the Agent, grounded in approved context, that can produce meeting briefs, talking points, questions, missing-information reminders, proposal outlines, follow-up drafts and recommended next steps on request; preserve references to the information used when a reply is saved as a document. |
| **4. Agent Review, Documents and Outcomes** | Store generated documents and their status; allow Agents to review, edit, regenerate, approve or ignore; prevent automatic client-facing actions; save reviewed outcomes back into the relationship record; record generation, review, export and failure events. |

**Shared responsibility — access control and human review.** Every operation
involving client information must verify that the Agent is authorized to access
that client. AI-generated content must remain advisory and reviewable. A
generated result must never automatically become a client-facing action without
Agent review.

**Shared responsibility — traceability.** Generated documents should retain
references to the CRM records and external context used during generation so the
Agent can understand where the information came from.

## Supporting components

- **CRM Client/Profile Service** — authoritative client profile, goals,
  verification status, relationship information, CRM notes.
- **Scrooge Global Bank Transaction Service** — transaction data through a
  read-only interface; relevant transactions are summarized before inclusion in
  AI context.
- **MCP / Connector Gateway** — common interface to approved external sources,
  so the core AI workflow does not depend on each provider's implementation.
- **AI Model / Document Generation Service** — predefined prompts or templates
  plus approved client context.
- **PostgreSQL** — meeting context snapshots, generated-document information,
  source references, review status, workflow records.
- **Agent Interface** — view upcoming meetings, inspect gathered context, chat
  with the meeting copilot, see sources used, review generated documents,
  identify missing client information, approve or edit AI-generated content.

These support the feature rather than being separate innovation features.

## MVP scope

The MVP demonstrates the complete meeting-preparation flow using:

- One Agent opening an upcoming client meeting.
- Authorization checks before client information is retrieved.
- Client profile, goals, CRM notes, relationship history.
- One scheduled meeting from the CRM or connected calendar.
- Scrooge Global Bank transaction summaries with 1–2 simple relevant insights.
- At least two working or simulated external sources (Gmail + Calendar,
  Gmail + Zoom, or Calendar + Zoom).
- MCP connectors or stubbed connector adapters for external-source retrieval.
- Relevant-context selection instead of passing every available client record.
- Context normalization and duplicate removal before model processing.
- One complete chat-based meeting-preparation flow, grounded in the snapshot.
- A chat reply covering: client summary; important recent changes; talking
  points; suggested questions; missing information or documents; recommended
  next steps.
- Source references showing which CRM and external records contributed.
- Agent review and editing before any generated content can be used or shared.
- Saving a chat reply as a reviewable draft, and regenerating that draft.
- Generated-document status such as READY_FOR_REVIEW or NEEDS_REVIEW.
- Storage of generated documents linked to the client and meeting.
- Generation of at least one follow-up output (email draft or client recap).
- Recording of generation, review, export and failure events.
- Manual fallback when connector retrieval or AI generation fails.
- Permission tests ensuring Agents cannot access unauthorized clients.
- Context-selection tests ensuring only approved and relevant records are used.
- Source-traceability tests ensuring generated documents retain references.
- AI-boundary tests ensuring generated content remains a draft and is never sent.
- One end-to-end integration test using seeded CRM data, a real test database,
  and stubbed or working connectors.

### The MVP does NOT require

Integration with every external communication platform; building MCP itself;
autonomous financial advice or recommendations; automatic sending of AI-generated
emails or documents; advanced transaction anomaly or fraud-detection models;
complex product-recommendation logic; advanced RAG or vector-search
infrastructure if curated context is sufficient; every possible generated-document
type.

### Priority

One complete and well-governed meeting-preparation workflow:

```
Upcoming Meeting → Gather Context → Build Client Snapshot
→ Chat With Meeting Copilot → Save Reply as Draft → Agent Reviews → Save Outcome and Sources
```

This demonstrates the innovation more clearly than implementing many shallow AI
outputs or external integrations.
