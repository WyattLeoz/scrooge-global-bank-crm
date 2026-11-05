# Frontend setup

Use Node.js 24. Commands below use Bash and run from `frontend/`.

## Install

```bash
npm ci
npm ci --prefix tools/openapi
test -f .env.local || cp .env.example .env.local
```

## Demo mode

```bash
VITE_API_MODE=mock npm run dev -- --port 5173 --strictPort
```

Open `http://localhost:5173/login`. Use `maya.lim@precisionledger.sg`, any nonempty password and a six-digit code such as `123456`.

Clients, accounts and transactions use browser mock data. Case requests still need the case service.

## Cognito and real-service mode

Start [User Management](../services/user-management/setup.md) and [Client Management](../services/client-management/setup.md). Start the [case service](../services/client-request-case-management/setup.md) if using client requests.

Set the public Cognito settings in `public/runtime-config.json` for the intended environment: `awsRegion`, `cognitoUserPoolId`, `cognitoClientId`, `cognitoDomain` and `cognitoScopes`. Keep `apiBaseUrl` as `/api` for the local proxy.

For hosted sign-in, the public app client must allow these local URLs:

- Callback: `http://localhost:5173/sign-in/callback`
- Sign-out: `http://localhost:5173/signed-out`

```bash
VITE_API_MODE=gateway \
USER_MANAGEMENT_URL=http://localhost:8081 \
CLIENT_MANAGEMENT_URL=http://localhost:8080 \
npm run dev -- --port 5173 --strictPort
```

Open `http://localhost:5173/sign-in` and use a CRM account.

After sign-in, in either mode, the app reopens the page that sent you to sign in if your role can open that page, and the overview otherwise. Signing out leaves no page to return to, so the next person to sign in in that browser starts at the overview. `src/lib/routeAccess.ts` lists which roles can open each page. The router and the sign-in redirect both read it.

To keep gateway mode between runs, save those environment settings in `.env.local`. Adjust the URLs to your service ports; Vite otherwise defaults Client Management to port 8082. Optional service targets are `CLIENT_REQUEST_URL` (8085), `LAKE_AGENT_URL` (8090) and `OUTREACH_MANAGEMENT_URL` (8086), which also serves the Follow-ups board at `/api/v1/follow-ups`. Without it the board falls back to reading each source from the browser.

## Cloud deployment

The frontend is a static build hosted through S3 and CloudFront. Use the existing [CD workflow](../../.github/workflows/cd.yml) and [shared environment procedure](../cloud/operations.md#environment-controls) to deploy it:

1. Ensure the persistent [foundation resources](../cloud/setup.md#persistent-resources) and the intended backend environment are configured.
2. Merge the reviewed revision to `main`. CD builds the frontend in gateway mode and publishes its artifact. It deploys to shared dev when that environment is running.
3. For first startup or infrastructure changes, use **Infrastructure Operations**, target **dev**: review **plan**, then run **apply** with approval. See the [deployment guide](../cloud/operations.md#deploy-updates) for release handling.
4. Open the deployed CloudFront URL. The deployment supplies `/runtime-config.json` with that environment's public Cognito settings.

For a local build of the cloud artifact:

```bash
VITE_API_MODE=gateway npm run build
```

The output is `dist/`. Hosting must serve the runtime configuration, forward API requests to the backend and fall back to `index.html` for application routes. A local mock build requires `VITE_ALLOW_MOCK_BUILD=true` instead.

## Tests

On a client's **Documents** tab, each active document shows **Automated verification checks** with Pass, Fail or
Unknown and the evidence for that outcome. This includes live service results supplied as a `checkResultsJson`
object containing `checks`, as well as mock check arrays. Any failed or unknown check prevents automatic approval;
these results explain the review requirement and do not prove document authenticity.

| Command | Checks |
| --- | --- |
| `VITE_API_MODE=gateway npm run validate` | Generated types, lint, unit tests and build |
| `npm run test:e2e` | Mock-backed desktop/mobile browser tests |
| `npm run test:review-ui` | Isolated UI browser checks |
| `PLAYWRIGHT_STATIC_HOST=true npm run test:e2e` | Built-app access checks; build `dist/` first |

Install browser binaries before the first browser run with `npx playwright install chromium`.

### Public document upload size regression

The public upload page uses decimal limits matching the document reader: PDF files up to 4,500,000 bytes (4.5 MB), images up to 3,750,000 bytes (3.75 MB). Oversized selections show an inline warning and prevent submission. Server 413 responses show a size warning and permit replacement and retry.

From `frontend/`, run `npx tsx --test tests/onboarding-upload.test.mjs tests/file-dropzone.test.mjs` and `npm run test:review-ui -- client-document-upload.spec.ts`. Browser checks use synthetic files and stubbed APIs; they do not establish live Bedrock or deployed acceptance.
