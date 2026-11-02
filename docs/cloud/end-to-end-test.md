# End-to-end test on dev

A manual pass through every feature on the shared dev environment, as an Agent and then as an Admin.
Run it after a large change or before a demo. Passing it does not establish production acceptance.

## Run a round

GitHub can tick checkboxes in issues, pull requests and comments, not in a file in the repository.
For each round, open an issue titled `End-to-end test round <date>`, paste this page's checklist
(sections A to L, from the raw Markdown) into it, and tick the boxes there. Report each failure as a
comment on that issue with:

- the step ID, such as `D7`;
- what you expected and what happened;
- the time (SGT), and the client name or case number;
- a screenshot.

## Before you start

- **Website:** the dev URL that the last deploy printed after **Ready:** (see
  [Cloud operations](operations.md)). Use desktop Chrome.
- **Accounts:** one Agent account, one Admin account, and a second Agent for the handover step (J4).
  You need an authenticator app for each sign-in.
- **Google test account** (sections G, H and I only): a Google account added as a test user on the OAuth
  consent screen of the Google Cloud project that owns dev's Gmail OAuth client. Without that, Google
  refuses the connection. Calendar also needs the setup in
  [Meeting notes](../services/client-request-case-management/setup.md#meeting-notes).
- **AI actions are paid Bedrock calls.** Run each one only as often as the step says: Add to memory and
  Debrief suggestions, Add to case, Draft reply, document checks, AI-drafted priority rules, email
  sorting and Ask the Lake.
- **Synthetic data only.** Start everything you type with `E2E:` so it can be found and cleaned up. Use
  `@example.com` emails, except where a step needs your Google test account.

## A. Sign-in and session (Agent)

- [ ] **A1** Sign in with your email and password, then your authenticator code. **Expect:** Overview
  greets you by name and says "Agent workspace · Singapore legal entity".
- [ ] **A2** Sign out, then sign in with a wrong password. **Expect:** a clear error that does not say
  whether the email exists.
- [ ] **A3** Profile: change your display name. **Expect:** saved, and the new name shows at the bottom
  of the sidebar.
- [ ] **A4** Open Security. **Expect:** your password and authenticator settings.
- [ ] **A5** Leave the tab idle past the inactivity limit, then click something. **Expect:** the sign-in
  page, saying your session ended after inactivity.
- [ ] **A6** Sign out, then press Back. **Expect:** no client data; you stay on sign-in.

## B. Getting around

- [ ] **B1** Check the sidebar. **Expect:** Overview, Calendar, Smart Case Desk, Clients (with a count)
  and Client Memory; then Profile, Security and Connected apps.
- [ ] **B2** Collapse the sidebar, drag a tab to a new position, then reload. **Expect:** icons only
  when collapsed; your tab order survives the reload.
- [ ] **B3** Hold ⌥ (Alt), then press ⌥2. **Expect:** a number beside each tab; ⌥2 opens the second tab.

## C. Clients

- [ ] **C1** Open Clients and search for a demo client by name. **Expect:** about 25 demo clients; the
  list filters as you type.
- [ ] **C2** Open a demo client. **Expect:** personal details, accounts, record details, and the tabs
  Accounts, Notes, Contact history, Profile, Documents, Transactions and Activity.
- [ ] **C3** Create a client "E2E <your name>" with email `<your name>+e2e@example.com`, a valid
  Singapore phone and an address. **Expect:** it appears in the list. Use this client for every step
  below that changes or closes something.
- [ ] **C4** Change the E2E client's phone. **Expect:** saved; the Activity tab lists the change (reload
  if it is not there yet).
- [ ] **C5** Pin "E2E: prefers calls after 6pm". On a client with 8 pinned facts, try a 9th.
  **Expect:** the pin shows above the tabs; the 9th is refused.
- [ ] **C6** Notes tab: add "E2E: send FD rates" with a remind-me date of tomorrow. **Expect:** saved;
  tomorrow it shows on Follow-ups and Calendar.
- [ ] **C7** Open a savings account for the E2E client. **Expect:** it appears in Accounts, and Manage
  shows its status.
- [ ] **C8** Transactions tab on a demo client. **Expect:** a read-only list of imported transactions.

## D. Follow-ups and contact history

- [ ] **D1** Overview, Follow-ups card. **Expect:** Overdue, Today and This week tabs with counts, and
  at most five clients shown.
- [ ] **D2** Open the full follow-ups board. **Expect:** each client once, with every reason
  (birthday, note, promise, callback) and an "Open case" badge where one is open.
- [ ] **D3** Click a client's row, then the row of a client with the "Open case" badge. **Expect:** a
  side panel with why now and their pinned facts. For the client with the badge, the panel starts with
  "This client has an open case" and "hold off on new products until it's fixed", then each open case's
  number, category, status and due date; the number opens the case.
- [ ] **D4** Record a contact: call, connected, note "E2E: called, all good". **Expect:** the client
  leaves the board; their Contact history tab shows it; Overview's "Contacted this week" goes up by one.
- [ ] **D5** Record another client as no answer. **Expect:** saved, and the client stays on the board.
- [ ] **D6** Record that a client asked to be called back tomorrow. **Expect:** the callback shows on
  Calendar tomorrow and on the board under This week.
- [ ] **D7** Record a second outbound contact for the D4 client on the same day. **Expect:** a
  contact-rule warning about the daily limit. Note whether you can acknowledge it and save.
- [ ] **D8** Snooze one reason. **Expect:** it disappears until the snooze date.
- [ ] **D9** E2E client only: record the outcome "do not contact". **Expect:** "Outreach closes contact
  with this client."; a later contact for that client is refused.
- [ ] **D10** Open Calendar. **Expect:** birthdays, milestones, callbacks and note reminders on their
  days.

## E. Client Memory

- [ ] **E1** On a demo client's page, **Add to memory**, and type "E2E: Her daughter's wedding is on 14
  March. I promised to send the fixed deposit rates by Friday." **Expect:** two suggestions, the
  wedding with its date and your promise due Friday, each quoting your words.
- [ ] **E2** Tick both, change one remind-me day, and keep them. **Expect:** two new notes in the Notes
  tab, later shown on Follow-ups. The text you typed is not stored.
- [ ] **E3** Top bar, **Debrief**: pick a client and speak one sentence. **Expect:** the words appear as
  you speak and can be corrected. No audio is kept.
- [ ] **E4** Debrief text including "E2E: he says he was charged twice for $45.90 at NTUC on 28 Oct".
  **Expect:** a proposed dispute case quoting his words; opening it creates the case, and its timeline
  says AI proposed it.

## F. Smart Case Desk

- [ ] **F1** Open the inbox, then **Due soon**; filter and sort by priority. **Expect:** each case's
  status and due date.
- [ ] **F2** Enter a case by hand: the E2E client, change of details, "E2E: moved to 5 Holland Road".
  **Expect:** status New, due in 5 working days, and a checklist of 3 items.
- [ ] **F3** Type a note on one requirement without saving it, then save a note on another.
  **Expect:** the unsaved note stays. Undo clears it.
- [ ] **F4** Move the status from New to In review to Needs information. **Expect:** a reason is asked
  for where needed; only allowed moves are offered; Approved stays disabled until every item is
  received or not applicable.
- [ ] **F5** Flag the case, then change its due date as agreed with the client. **Expect:** a private
  flag; both changes on the timeline.
- [ ] **F6** Attach a synthetic PDF or image of a utility bill. **Expect:** background checks shown as
  ✓, ✗ or "can't tell" with evidence, and a note that they do not prove a document is genuine.
- [ ] **F7** **Draft reply**, once. **Expect:** a reply from the case's facts, with no promised refund,
  invented amount or internal number. Edit it and copy it.
- [ ] **F8** Mark every item done, approve the case, then **Complete**. **Expect:** "Complete this
  request" shows the E2E client's details with the address from F2 already filled in (read with the F6
  document), and "Now:" with the old value under each field that changes. Correct the address if it
  needs it, then **Complete and update profile**. **Expect:** the timeline says "Client profile updated
  in Client Management: address", and the client's profile shows the new address without anyone editing
  the client.
- [ ] **F9** Priority rules: add "disputes first" and "due within 24 hours", ranked 1 and 2. Then have
  AI draft a rule from a sentence, and do not save it. **Expect:** the inbox shows each case's rule and
  why; the unsaved AI rule changes nothing.
- [ ] **F10** Open a dispute case. **Expect:** how your similar closed cases ended, and findings such as
  a double charge.
- [ ] **F11** Back on Follow-ups. **Expect:** a client with an open case shows the "Open case" badge,
  and its panel lists the case as in D3. If the E2E client is still on the board, they have no badge,
  since F8 completed their case.

## G. Gmail (Google test account)

- [ ] **G1** Connected apps: connect Gmail and allow access. **Expect:** Gmail shows as connected.
- [ ] **G2** Create a client whose email is a second address you control. From that address, email the
  connected Gmail "E2E: I was charged twice". **Expect:** within a few minutes, a case sorted as a
  dispute.
- [ ] **G3** From the same address, email a change of address with a PDF attached. **Expect:** sorted as
  a change of details, with the attachment on the case and its document checks.
- [ ] **G4** Draft reply, edit it, and send it. **Expect:** the reply arrives in that email thread.
- [ ] **G5** Send a new email about the same charge. **Expect:** the case page suggests merging it into
  the earlier case and says why; confirming moves the email and items over and closes the repeat.
- [ ] **G6** Disconnect Gmail. **Expect:** it shows as not connected.

## H. Google Calendar and meeting briefs

- [ ] **H1** Connected apps: connect Google Calendar. **Expect:** it shows as connected.
- [ ] **H2** Add a calendar event in the next 7 days with a client's email as a guest. **Expect:**
  Overview, "Coming up with clients", lists it with a brief (pinned facts, notes due, open cases, last
  contact); the client's page shows the same brief.
- [ ] **H3** Add an event with a client as a guest that ended an hour ago. **Expect:** Overview asks you
  to debrief it; **Debrief** opens Add to memory for that client and day; **Nothing to add** puts it
  away, and it is not asked again.
- [ ] **H4** On a case for a client from H2, **Find meetings**. **Expect:** that client's past Calendar
  meetings, marked "Calendar only"; none can be added without the notetaker (section I).

## I. AI notetaker (preview)

It has never been tried in a real call. For anything that goes wrong, note the times (SGT) you sent,
admitted and ended, and the text in the AI notetaker box. Report within a week: its logs are kept 7 days.

**Set up first**

- Google Calendar connected (H1).
- In that calendar: an event starting in about 10 minutes and lasting **15 minutes**, with **Google Meet**
  added and exactly **one** of your clients as a guest, with their email as on their record.
- A second person plays the client. They use another device, in another room or with headphones, join
  the Meet link under the client's first name on their record (such as "Jane" for Jane Tan), and speak
  English.
- If that meeting's brief on Overview has no **AI notetaker** box, the notetaker is off in dev: skip
  section I and say so in a comment.

- [ ] **I1** Overview, Coming up with clients: open the meeting's brief. **Expect:** an AI notetaker box.
  More than 15 minutes before the start, it says when you can send it. If you have an event with two of
  your clients, its box says the notetaker joins calls with one client.
- [ ] **I2** From 15 minutes before the start: try **Send notetaker** before ticking "Jane agreed to the
  AI notetaker joining this call" (with your client's first name), then tick it and send. **Expect:**
  sending is disabled until ticked. Within a minute, "Scrooge notetaker" asks to join and the box says it
  is waiting to be let in. Admit it from your own account. **Expect:** "The notetaker is in the call."
- [ ] **I3** As the client, say "E2E: I was charged twice for $45.90 at NTUC and my card is still with
  me"; as the agent, reply in a sentence. Everyone leaves, then wait 3 minutes (the bot leaves 2 minutes
  after it is alone). **Expect:** "The notetaker has left. Its transcript is offered when you debrief."
- [ ] **I4** Before you debrief: open a dispute case for that client, **Find meetings**, then **Add to
  case** on the meeting marked "Transcript", once. **Expect:** facts in the client's exact words with the
  time in the call, and $45.90 among the amounts; the timeline says the meeting was added. The transcript
  is not stored on the case.
- [ ] **I5** After the event's **scheduled end** (the prompt waits for the calendar, not the call),
  Overview asks you to debrief it. **Read the transcript** once. **Expect:** Add to memory opens with the
  transcript and you chosen as the agent's speaker. Once the debrief is saved, Find meetings lists the
  meeting as "Calendar only": the transcript is deleted.
- [ ] **I6** On a second Google Meet event with the same client: send the notetaker, admit it, then
  **Take it out**. **Expect:** it leaves the call; "You took the notetaker out of the call."; no
  transcript is offered for that meeting.

## J. Admin

Sign in as the Admin.

- [ ] **J1** Check the workspace. **Expect:** Team, Audit, read-only Clients and Ask the Lake.
- [ ] **J2** Open any client and any case. **Expect:** read-only, with no edit, new or status controls.
- [ ] **J3** Team: invite `<your name>+invite@example.com`, resend the invitation, disable, enable,
  reset the password, then delete the account. **Expect:** each action works and shows in the audit log.
  Invite a real inbox you control if you want to check the invitation email.
- [ ] **J4** Hand the E2E client over from one Agent to the other. **Expect:** its open cases move too,
  each with a timeline entry; only the new Agent sees the client.
- [ ] **J5** Audit log: search for your `E2E` changes. **Expect:** who, what and when, with no email or
  message text. The notetaker from I2 and I6 shows as `CASE_CLIENT_MEMORY_NOTETAKER_SENT` and
  `CASE_CLIENT_MEMORY_NOTETAKER_STOPPED`, with you and the time, and nothing said in the call.
- [ ] **J6** Ask the Lake, at most two questions, such as "How many cases were opened per week this
  month?". **Expect:** an answer, every query it ran, and numbers that match those queries.

## K. Access

- [ ] **K1** As the Admin, copy the address of a client owned by the second Agent; open it as the first
  Agent. **Expect:** refused or not found.
- [ ] **K2** As an Agent, go to `/app/team` and `/app/lake`. **Expect:** not available.
- [ ] **K3** In two tabs, sign out in one, then click in the other. **Expect:** the second tab goes to
  sign-in.

## L. Clean-up

- [ ] **L1** Reject or close the `E2E` cases, with "E2E test" as the reason.
- [ ] **L2** Delete the `E2E` clients that can be deleted (active clients with no accounts).
- [ ] **L3** Disconnect Gmail and Google Calendar.
- [ ] **L4** Delete any staff you invited.

## Not testable in one day

Check these on a later date and note it in the round's issue:

- a check-in on Follow-ups three days after a case is completed;
- reminders and callbacks dated tomorrow (C6, D6).

## Known issues (2026-11-02)

Do not report these as failures:

- For a few seconds after a deploy, some requests fail with 503 while new tasks warm up their
  authorization check.
- The Activity tab can need a reload to show your newest change.
- Ask the Lake's data can be up to 15 minutes old.
- Overview can ask for the microphone when it loads.
