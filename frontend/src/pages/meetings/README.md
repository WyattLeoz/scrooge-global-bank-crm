# Meeting Copilot UI

Feature 5 uses the shared Precision Ledger React shell. The only sidebar addition is the Agent-only Meeting Prep link. Case Inbox and all upstream routes remain intact.

## Run the browser prototype

From the frontend directory, set VITE_API_MODE=mock and run npm run dev. Sign in as the seeded Maya Lim agent (maya.lim@precisionledger.sg), use demo-password and demo code 123456. Do not use real credentials in mock mode. Use the existing Reset demo data control on the login page to return to the seeded data.

Meeting Prep -> pick a client's meeting (or Start prep for any client) -> chat, or Prepare meeting brief -> inspect sources -> save draft -> edit / regenerate / approve -> Download PDF or Save to Google Docs. Regeneration creates a new document ID and version; the previous edit remains accessible from Saved documents. Follow-up drafts require the agent to add confirmed meeting outcomes. Nothing sends email or documents to the client.

Mock data is persisted in browser localStorage and is not a security boundary or production persistence. The mock API checks Agent role and current client ownership on meeting, chat and document operations; backend authorization remains required for deployment.

## What the prototype shows, and what is real

Mock mode presents the intended Feature 5 experience so it can be walked through end to end. It is **not evidence that any integration works**:

- **Connectors**: Gmail, Calendar, Zoom and Drive show Connect / Connected with a consent dialog. No OAuth happens; state is stored in the browser.
- **Per-client prep**: every client can be prepped, with seeded CRM notes, document status, calendar and email context per client. Replies are fixed text drawn from that context, not generated.
- **Chat history**: each client has many chats (new, search, rename, archive) and a chat can grow without limit, rendering its latest messages and loading earlier ones on request. The context estimate is derived from loaded text; no automatic summarisation is claimed. Transaction data is unavailable.
- **Export**: Download PDF opens the brief in the browser's print dialog. Save to Google Docs returns a link to Google Docs while Drive is "connected"; nothing is uploaded.

**Gateway mode stays honest.** Connectors show the service's configuration (Enabled / Not configured, no connect flow), the service's single conversation per meeting is shown as one chat, Download PDF uses the backend renderer, and Save to Google Docs calls the service, which answers 501 until its Google Docs connector is enabled (see `.env.example`). The connector endpoint reports enabled configuration, not verified provider health.

Not implemented in the backend yet: several chats per meeting, creating a prep workspace for a client with no meeting (`POST /api/v1/meetings`), a per-source connect flow, automatic summarising of long chats, and Zoom / Drive retrieval.

## Validation

- Prototype build: set VITE_ALLOW_MOCK_BUILD=true, then npm run build.
- Lint: npm run lint. Windows checkouts must use the repository's LF line endings.
- Browser tests: npm run test:e2e -- --workers=4.
- Copilot-only tests: npm run test:e2e -- e2e/meetings.spec.ts --workers=3.
- Set SCREENSHOT_DIR to an absolute directory when running the copilot tests to save page screenshots.

The tests explicitly use the in-browser mock API. Forced chat/connector/source failures are simulated at the meetingCopilot client boundary. They are not evidence of real external connector operation.
