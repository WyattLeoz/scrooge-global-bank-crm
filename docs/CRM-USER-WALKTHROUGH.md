# Try the CRM as an Agent

Use this as a product walkthrough, not a claim that every service is connected or every feature has
passed real-world acceptance. The dedicated Outreach sandbox has been stopped. The full application
setup will be selected separately: a sample-data demo for learning, or the real local services.

## The story

You are Maya, a relationship manager. You look after clients, review their accounts and requests,
record conversations, and follow up when someone has not been contacted for a while.

Start with the ordinary client journey. Once that is familiar, try the AI workflow builder as one
part of that journey. You do not need AI to browse clients or record a conversation.

| Step | What you do | What you are checking | Why it helps |
| --- | --- | --- | --- |
| 1 | Sign in as an Agent and open Clients | You can find the clients available to your role | Gives you a starting point for your daily work |
| 2 | Open a sample client, such as Amelia Tan in demo mode | Read the profile and available account/transaction history | Brings the relationship context together before contact |
| 3 | Explore Client requests if its backend is available | Open a request and understand its current state and next action | Helps keep a client's request from being lost between staff |
| 4 | Open the Outreach queue and a client's contact history | Understand the reason for contact and previous attempts | Helps you choose a useful next action instead of repeating contact |
| 5 | Record a controlled test interaction through the available client contact flow | The history reflects what you actually recorded | Gives the next Agent an accurate record of the conversation |
| 6 | Open Campaigns and inspect a lifecycle campaign | Understand the campaign and audience conditions | Makes the reason for contacting a group explicit |
| 7 | Try Check-in workflows using the separate story below | Review a strategy before allowing it to run | Makes a repeatable follow-up process easier to configure |

Use synthetic records when learning. The sample-data frontend does not make every feature offline:
Client requests still needs its service, and the real workflow runner needs its backend. An unavailable
page is not evidence that you used the product incorrectly.

Admins and Root have a different job: staff administration and audit, with read-only access to client
business areas. Do not expect one role to perform every action. Test those roles separately when their
services and approved test accounts are available.

## A concrete AI workflow example

**Problem:** Maya has clients who have not had successful contact for six months. She wants to send a
check-in, wait, and make herself a call task if no response has been recorded.

Describe this strategy:

> Check in with clients who have had no successful contact for six months. Send one template email,
> wait four business days, then create a call task if no response is recorded. No second email.

The intended journey is:

1. **Generate proposal.** AI suggests eligibility → email → wait four business days → call task → End.
   This is a proposal. It has not saved your draft, published a workflow or contacted anyone.
2. **Inspect it.** Read the email and check the wait. If the suggestion is wrong, Discard it. AI output
   needs review; it does not become correct just because it fits the allowed structure.
3. **Apply.** Copy the proposal into the editable draft. Change the subject, wording or wait yourself.
   Applying still does not publish or execute it.
4. **Preview the audience.** See which clients qualify and why others are excluded. Read sample
   rendered emails before authorising any execution.
5. **Save draft.** Store the editable workflow so you can return to it. Saving is not permission to run.
6. **Publish saved version.** Freeze the reviewed definition. Existing client runs keep the version
   they started with; later edits do not rewrite those runs.
7. **Run due work** in the captured-email sandbox. Ada and Ben each get a local captured email.
   Both enter the wait. No real email leaves the machine.
8. **Record Ada's response.** Her future work is cancelled because the relationship no longer needs
   that follow-up. Replies are recorded manually; automatic inbox reply detection is not implemented.
9. **Advance the demo clock eight days and run due work.** Ben, who has no recorded response, gets
   an open call task. Maya still has to make the call and record what happened. The task is not a call.
10. **Run again.** No duplicate email or call task should appear.

Business-day timing uses the configured Singapore business calendar. Clock advancement is a demo
convenience; the normal passage of time does not require a user to edit a calendar.

## Why this feature is useful

Without a workflow, Maya has to remember whom to revisit, how long to wait and what to do next.
A reviewed workflow records that plan and applies the same rules to each eligible client.

- The AI proposal can reduce the effort of assembling an initial workflow from a written strategy.
- Manual editing and Apply/Discard keep the Agent in control of the proposed configuration.
- Audience preview makes exclusions and message content visible before publication.
- Saved drafts let you prepare work before authorising execution.
- Immutable published versions make a client's execution understandable even after later edits.
- Response cancellation avoids unnecessary follow-up after a recorded reply.
- A call task brings the next step back to a human instead of pretending an automatic call happened.
- Contact checks and duplicate protection help prevent inappropriate or repeated local actions.

These are the intended practical advantages. This implementation does not establish a measured increase
in sales or response rates.

## What is real and what remains incomplete

The workflow editor, validation, draft storage, publication and capture runner use the actual code when
connected to the workflow backend. The dedicated sandbox uses a disposable database, synthetic clients
and sign-in, manual clock controls and local email captures. A full-CRM sample-data preview uses browser
fixtures for supported areas; it is not full backend acceptance.

Bedrock is only used when explicitly enabled and Generate is clicked. The earlier live pass accepted
simple email-only and email/wait/call proposals, but two-email generation and a one-setting modification
failed. Those failures have not been proven fixed. Sanitised diagnostics were added for future investigation.

Real SES delivery remains incomplete and disabled. Sender/recipient/Reply-To ownership contracts,
verified test addresses and allowlists, external dispatch reservation/receipt/reconciliation handling,
duplicate protection and account readiness must be completed before workflow-to-SES acceptance.
No real email is needed to understand or test the captured workflow story.

## Choose the right testing setup

- **Full CRM sample-data demo:** best for learning the navigation and client/account/transaction story.
  Its normal command is `VITE_API_MODE=mock npm run dev -- --port 5173 --strictPort` from `frontend/`.
  The demo URL is http://localhost:5173/login. Use demo Agent `maya.lim@precisionledger.sg`, any nonempty
  password and demo authenticator code `123456`. This does not connect every feature to a backend.
- **Real local services:** real sign-in and service-backed data require the wider environment described
  in [local startup](local-start.md) and [the frontend guide](frontend/setup.md). Configuration and
  readiness must be checked before treating the entire CRM as connected. Do not reuse the Bedrock-only
  account approval as permission to create or modify unrelated shared AWS resources.
- **Dedicated workflow capture sandbox:** useful for the exact Ada/Ben story, but it does not prove the
  whole CRM is connected. See [its guide](services/engagement-outreach/workflow-testing.md).
