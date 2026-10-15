# Scrooge CRM frontend

React/TypeScript frontend with a minimal shared layout and separate API clients. Branch `frontend/complete-crm-ui` starts from `main` and carries forward the existing client/account frontend.

## Run the frontend preview

```sh
cd frontend
npm ci
npm run dev
```

Local development defaults to mock mode: choose a sample user, continue, and enter any six-digit authenticator code. Mock people and records are fictional. Core mock records persist locally; case/outreach previews reset on refresh. Uploaded NRIC images and analysis results remain in memory and are cleared when leaving the workspace. Use the built-in sample image or a sample upload when reviewing the mock. To connect to local services, explicitly run `VITE_API_MODE=gateway npm run dev` and configure the Cognito client and service URLs below.

## Screens

- Agent: overview, client registry/search/forms/detail, manual verification, client activity, account creation/detail/deletion, NRIC analysis, meeting prep/chats/sources/documents/connectors, profile and security.
- Admin/Root Admin: team directory/invitations/detail/actions, audit list/detail, profile and security. Promotion is demonstrated in mock mode and disabled against real services until handover integration exists.
- Client requests: NRIC analysis is the primary workspace. The request inbox, case decisions and specialist handover are explicitly marked previews.
- Outreach: queue, client directory/detail, interaction recording, campaigns and campaign dashboard are explicitly marked previews.
- Transaction screens are deferred. Copilot transaction data is unavailable.

See [FEATURE_STATUS.md](FEATURE_STATUS.md) for integration limits.

## Connect existing services

Copy `.env.example` to ignored `.env.local`, set `VITE_API_MODE=gateway`, and configure the service URLs and Cognito client values for your environment. The Vite proxy targets default to User Management 8081, Client Management 8082, Account Management 8083, Meeting Copilot 8084, and Document Verification 8080; set each service's local port to match or update its URL here. Runtime API/Cognito settings are read from `/runtime-config.json` before the app starts; deployments can replace that file without rebuilding. Environment values are fallback settings for local development. Cognito must use a public app client with password authentication and no client secret.

```sh
VITE_API_MODE=gateway npm run build
```

The frontend has no infrastructure provisioning code. A successful build does not verify deployed authentication, service permissions or external providers.

## NRIC analysis

`/app/cases` accepts JPEG/PNG images under the backend's byte/dimension limits. Select a client, upload an image, then review progress, optional OCR fields/raw text, partial/failure states and a tampering mask. Personal text starts masked. Real analysis jobs can be reopened using their reference without uploading again. The image preview remains visible for review. Scores are evidence rather than authenticity probabilities. Analysis never automatically verifies the client.

Set `VITE_DOCUMENT_ANALYSIS_MODE` in `.env.local`:

| Mode | Behavior |
| --- | --- |
| `mock` | Frontend fixtures; success, partial and failure scenarios. No upload leaves the browser. |
| `dev` | Existing document service dev profile; simulated OCR/model results; enter local-reviewer password on the page. |
| `tester` | Existing document service tester profile; real AWS processing for one configured client; enter document-tester password on the page. |
| `crm` | Normal CRM bearer token; blocked until the teammate-owned client access check exists. |

`DOCUMENT_ANALYSIS_URL` configures the Vite proxy (default `http://localhost:8080`). Set `VITE_DOCUMENT_TEST_CLIENT_ID` for tester mode to the service's configured client UUID. Passwords are entered at runtime, not compiled in or stored. Switching frontend mode does not start the matching backend profile. Use `services/document-verification/TESTER.md` for backend prerequisites. Real service responses use `QUEUED`, `RUNNING`, `COMPLETED`, `PARTIAL`, `FAILED`.

## Checks

```sh
npm run typecheck
npm run lint
npm test
VITE_ALLOW_MOCK_BUILD=true npm run build
```

Mock builds require an explicit opt-in and must not be published as a live CRM. Existing browser tests reflect the original prototype and some labels/routes have changed; update those assertions before using the full suite as a release gate. Never treat mock test results as evidence of live backend behavior.
