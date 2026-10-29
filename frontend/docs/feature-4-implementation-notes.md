# Feature 4 implementation notes

- Request handling and onboarding have separate lists and manual intake routes.
- `useCasesApi` selects the browser-local adapter in mock mode and the existing
  HTTP service adapter in explicit gateway mode.
- `src/mock/requestCases.ts` contains fictional Gmail messages, local preparation,
  status rules and per-agent local persistence. It imports no network client.
- `GmailIntake` filters sample messages by workflow. Import is idempotent by the
  sample message ID and retains the source provenance. It contacts no mailbox.
- `AgentCaseWorkspace` shows checks/findings, the human decision reason and an editable
  response draft. Preparation is deterministic simulation, not model execution.
- Only the explicitly configured routine-information fixture auto-completes.
  Ordinary manually entered enquiries remain available for staff judgement.
- Missing onboarding fields or expected sample identity/address inventory block
  approval until corrected. These checks do not establish document authenticity.
- A staff approval completes the mock case in one UI action, recording both status
  events. No client/account mutation or outgoing message follows that action.
- The old assistant and intelligence routes redirect to Request handling. Document
  and cross-file previews remain available as contextual tools from a case.
- Future sandbox and data-lake choices remain open; no infrastructure is provisioned.
