# Frontend-first CRM review

Updated 16 October 2026. This change builds on the existing frontend and mock adapters. Service source, deployment infrastructure and live API contracts are unchanged.

## Review the experience

1. Run `npm run dev` in `frontend/` and open the local URL. Choose the fictional Maya Lim profile, continue, and use any six-digit mock authenticator code.
2. The overview brings active requests ahead of the client portfolio. Counts come from the current mock records rather than invented performance metrics.
3. Open **Client requests**. Search the current page, filter status, flag cases, create a request or import a fictional Gmail message. The inbox becomes request cards below the desktop-table breakpoint.
4. Open Amelia Tan's address request. The **Overview** shows the discrepancy and suggested next step. **Evidence** distinguishes available intake text from attachment names whose bytes are unavailable.
5. In **Suggested actions**, edit and save the draft. The current tab stays selected. Review the exact recipient, content and case revision before approving a local preview.
6. The approval dialog's **Preview a different outcome** control demonstrates completion, service unavailability or unconfirmed delivery. None sends a message. An unconfirmed response holds further response approvals for that case in this preview.
7. Create and review an internal evidence task. Its completed local receipt remains separate from any held client response.
8. Open **Assistant activity** to filter your history and inspect the review policy. Records persist per fictional staff identity in local storage, falling back to memory if storage is unavailable.
9. Review **Client onboarding**, **New application**, **Document analysis**, and **Compare evidence**. Preparation and source inspection remain separate from the human onboarding decision.
10. Existing client/account, outreach, team, audit and profile screens inherit the shared visual system. Admins retain their existing role restrictions and cannot open agent case or assistant-activity routes.

## Mock boundaries

- No new backend, model invocation, Gmail connection, email delivery or account operation is introduced.
- Related-case candidates are exact same-client matches within the first 100 available cases, not model-based semantic deduplication.
- Attachment inventory is not document extraction. Existing standalone document-analysis modes remain separately configured.
- Action receipts describe local previews. Approval checks demonstrate the intended interaction; production permission checks and atomic execution must be implemented server-side later.
- Existing gateway adapters are retained. Assistant activity intentionally shows no mock history in gateway mode.
- Existing completed routine-information fixtures remain examples of a narrow local rule, not proof of qualified banking autonomy.

## Validation

TypeScript, Biome, the mock build and 17 local tests cover the frontend and action-state contracts. Browser checks cover request search, draft editing/persistence, exact-action review, unconfirmed delivery, local task completion, activity history and responsive layout. These checks do not establish live backend integration or model reliability. The pre-existing full Playwright suite has not been used as a release gate for this refresh.
