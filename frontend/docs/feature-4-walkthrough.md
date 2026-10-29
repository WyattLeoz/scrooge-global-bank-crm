# Feature 4 — Client Requests

The workspace has two distinct sections: Request handling for existing-client
work and Client onboarding for prospective-client applications. Both offer a
manual form and Fetch from Gmail using clearly labelled fictional messages.

## Intake and preparation

A manual submission or email import creates a browser-local case in mock mode.
Email import copies fixture-extracted fields and an attachment-name inventory.
The original sample subject, sender, body and message reference remain visible.
Re-importing a message opens its existing case instead of duplicating it.

The demo immediately prepares a summary, category, completeness checks, evidence
inventory and response draft. Staff sees Checks & findings, Prepared reply and
Decision & exceptions in the case. There are no separate assistant/review tabs.
Sample attachment names do not represent downloaded or analysed files.

## Where humans add value

- Routine public-information fixture: the configured sample response rule resolves
  the case locally without a staff approval. No email is sent.
- Missing information: preparation identifies gaps and drafts a clarification.
  Staff can use the prepared reason instead of re-entering application details.
- Consequential decision: staff assesses identity evidence or the requested
  personal/account change. The preparation is ready before the decision.
- Ambiguity or exception: staff clarifies conflicting evidence or escalates with a
  reason. Reasons and decisions remain on the local timeline.

Approval and completion are one user action in the demo. Missing application
fields or required sample evidence block approval until the intake is corrected.
No local case decision creates, verifies or changes a real client/account record.

## Walkthrough examples

1. Open Request handling, click Fetch from Gmail and choose the address-change
   message. Open its prepared case and inspect the sample address discrepancy,
   original source and drafted clarification.
2. Choose the branch-hours email to inspect the narrow routine-resolution fixture.
   It is already completed locally with an automation event and no outgoing email.
3. Open Client onboarding and import Morgan Tan's sample email. The captured
   fields and attachment inventory are populated, and the application is ready
   for one staff decision. Approve onboarding & complete records that decision
   and completion locally.
4. Open Jordan Lee's sample application to see missing-address/evidence handling.
   Edit the intake when information arrives; the checks and draft are refreshed.
5. Try Manually create case or Manually onboard. Manual onboarding accepts an
   incomplete application and assigns an applicant reference when no client ID
   exists. Sample evidence filenames record an inventory, not a file upload.

## Current implementation and future integration

In default mock mode, case storage, filtering, preparation, email import, edits,
flags, decisions and history are browser-local. Records persist under the signed-in
agent's local-storage key. The existing gateway adapter is retained only for the
explicit gateway mode; sample Gmail import is disabled there.

No real Gmail access, AI model, sandbox, outgoing email, document download or
profile/account execution is connected to the case mockup. Existing NRIC analysis
retains its configured mock/dev/tester/CRM modes and remains a supporting tool.

A future sandbox could execute model-written analysis code on approved documents
or spreadsheets. A data lake could hold historical records/files. Both are
supporting infrastructure choices, not separate staff-facing product features.
