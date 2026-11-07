# Try the CRM as an Agent

Use this as a product walkthrough, not a claim that every service is connected or every feature has
passed real-world acceptance. Pick a setup below: the sample-data demo for learning, or the real local
services.

## The story

You are Maya, a relationship manager. You look after clients, review their accounts and requests,
record conversations, and follow up when someone has not been contacted for a while.

Start with the ordinary client journey, then work your follow-ups. You do not need AI to browse
clients or record a conversation.

| Step | What you do | What you are checking | Why it helps |
| --- | --- | --- | --- |
| 1 | Sign in as an Agent and open Clients | You can find the clients available to your role | Gives you a starting point for your daily work |
| 2 | Open a sample client, such as Amelia Tan in demo mode | Read the profile and available account/transaction history | Brings the relationship context together before contact |
| 3 | Open Smart Case Desk | Open a case, read its checklist, document checks and client context, and draft a reply | Helps keep a client's request from being lost between staff |
| 4 | Open Follow-ups and pick a client | See every reason to get back to them, and their pinned facts | Helps you choose a useful next action instead of repeating contact |
| 5 | Record how you reached them and how it went | The client leaves the board, or stays with no answer, and the contact shows in the Contact history tab on their client page, where **Record a contact** also records one with no follow-up due | Gives the next Agent an accurate record of the conversation |
| 6 | Use **Debrief** (or press ⌥D) after a conversation | Say or type what the client shared, then keep the suggestions you want | Brings birthdays, plans and promises back at the right time |

Press ⌘K to search for any action or page, and `?` to see every keyboard shortcut.

Use synthetic records when learning. On dev, Gmail intake needs `enable_case_gmail` and Ask the Lake
needs `enable_lake`; a page that says it is not configured is not evidence that you used the product
incorrectly.

The **AI notetaker** is a preview. Dev deploys it by default, but no one has yet let its bot into a
real Google Meet call, so treat a real call as a test, not a feature. In the sample-data demo you can
see how sending the bot and reading its transcript work.

## As an Admin

Admins and Root have a different job: staff administration and audit, with read-only access to client
business areas. Do not expect one role to perform every action.

| Step | What you do | What you are checking |
| --- | --- | --- |
| 1 | Open Team and invite an Agent | The invitation goes out and the new user must set a password and an authenticator app |
| 2 | Open the Audit log | Sign-ins, changes and reads are listed; a client change shows each field before and after |
| 3 | Open Import runs | Each bank file's run shows its counts and any rejected records |
| 4 | Ask the Lake a question, such as "disputes per week" | The answer shows the SQL it ran, and the question appears in the Audit log without its text |
| 5 | Erase a test client whose accounts are closed | Their personal data is gone from client records, cases and outreach, and the audit keeps the client ID only |

## Campaigns and check-in workflows

Campaigns and AI-assisted check-in workflows have been removed. Agents work from Client Memory's
follow-ups, and [Engagement & Outreach](services/engagement-outreach/README.md) keeps only contact
history and callbacks.

## Choose the right testing setup

- **Full CRM sample-data demo:** best for learning the navigation and client/account/transaction story.
  Its normal command is `VITE_API_MODE=mock npm run dev -- --port 5173 --strictPort` from `frontend/`.
  The demo URL is http://localhost:5173/login. Use demo Agent `maya.lim@precisionledger.sg`, any nonempty
  password and demo authenticator code `123456`. This does not connect every feature to a backend.
- **Real local services:** real sign-in and service-backed data require the wider environment described
  in [local startup](local-start.md) and [the frontend guide](frontend/setup.md). Configuration and
  readiness must be checked before treating the entire CRM as connected. Do not reuse the Bedrock-only
  account approval as permission to create or modify unrelated shared AWS resources.
