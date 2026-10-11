# Local stand-in for the services the Copilot depends on

Feature 5 (Meeting Context AI Copilot) needs a login service and three CRM services that other
teammates own and that are not deployed yet. This folder is a **local stand-in for those, and only
those**. It is never built into the image (the `Dockerfile` copies `pom.xml` and `src` only) and
refuses to start if it detects an AWS runtime.

The Copilot itself has no dev mode: there is no `@Profile` or dev flag anywhere in `src/main`
(`ArchitectureTest` fails the build if one appears). Local and production run the same code and
differ only by environment values.

## What is real, simulated, unavailable, unverified

| Thing | Status locally | Notes |
| --- | --- | --- |
| Copilot business logic, API, ArchUnit rules | **Real** | Same jar as production. |
| PostgreSQL + Flyway migrations | **Real** | `docker-compose.yml`, host port 5434. |
| Claude (Anthropic API) | **Real** | Needs `CRM_COPILOT_AI_API_KEY` in `.env`. No canned replies exist. |
| Per-agent Google OAuth (Gmail, Calendar - the only two sources) | **Real** | Needs a Google OAuth *Web* client in `.env` and one consent click per agent, for read-only `gmail.readonly` and `calendar.readonly` and nothing else. Without it the connector reads "Not available here". |
| Gmail / Calendar search window | **Real** | Both search `relevance-lookback` (90 days) before to `relevance-lookahead` (14 days) after the anchor: the meeting's start, or *now* for a prep workspace. Calendar content carries date, time and zone. |
| Credential encryption, one-time OAuth `state`, PKCE, binding cookie | **Real** | Proven against real Postgres (`ConnectorStateIT`). |
| JWT verification in the Copilot | **Real** | Verifies against the issuer/JWKS in env; only the issuer differs. |
| Cognito (token issuing, JWKS) | **Simulated** | `server.mjs` :9099, RS256, Cognito-shaped claims. |
| user-management `/api/v1/me` | **Simulated** | :8081, frontend only; the Copilot does not call it. |
| client-management | **Simulated** | :8082, own-clients-only, RFC 9457 `code`s as the real service. |
| account-management | **Simulated** | :8083. |
| transaction service | **Simulated** | :8085, machine token only. Rows are the owner's own three dev-sample rows. |
| Seed clients | **Marked** | Names carry `[DEV SEED]`. Nothing here is presented as real client data. |
| Client notes, goals, document checklist, upcoming CRM meetings | **Unavailable** | No source exists. The Copilot says "not found"; the stand-in invents nothing. |
| Real-service behaviour (audit side effects, timeouts, session rules) | **Unverified** | Needs an integration run once the owners deploy. |

## Run it

From `services/meeting-copilot/`:

```powershell
node dev/server.mjs                 # five listeners: 9099, 8081, 8082, 8083, 8085
.\run-local.ps1                     # Postgres via compose, then the Copilot on :8084
node dev/token.mjs maya             # prints a curl token + a browser sessionStorage line
```

`token.mjs` personas: `maya` and `ben` (AGENT), `nadia` (ADMIN), `root` (ROOT_ADMIN), `dora`
(DISABLED). Maya owns three clients and Ben one, so cross-agent access is testable. Options:
`--raw`, `--ttl <seconds>`, `--scopes <list>`.

Frontend, from `frontend/`, with the services passed as environment (no `frontend/.env` needed):

```
VITE_API_MODE=gateway USER_MANAGEMENT_URL=http://127.0.0.1:8081 CLIENT_MANAGEMENT_URL=http://127.0.0.1:8082
ACCOUNT_MANAGEMENT_URL=http://127.0.0.1:8083 MEETING_COPILOT_URL=http://127.0.0.1:8084 npm run dev
```

Paste the `sessionStorage.setItem(...)` line from `token.mjs` into the browser console on
`http://localhost:5173`, then reload.

## Failure injection

Used by the failure-handling journeys. Loopback only, served on the identity port (9099).

```
POST /dev/faults             {"service":"client","mode":"unavailable"}   # user|client|account|transaction; ok|unavailable|slow
POST /dev/sessions/terminate {"persona":"maya"}                          # or {"sub":"<agent uuid>"}; next call 401
GET  /dev/status
```

## Contract checks

`StandInContractTest` (Maven) starts this stand-in and validates every response against the repo's
real OpenAPI files, so a teammate changing a contract fails the build instead of the demo. Known
gap in what it can check: the real client-management spec declares no enum for `lifecycle`, so only
its type is checked.

## Known differences to settle with the owners

- Transaction service DTO has **no `currency` and no `description`**; the Copilot renders amount,
  type and status only. Ask the owner to add `currency`.
- The transaction service pins **one** machine client id; the Copilot's must be that one (or the
  service must accept a list).
- Forwarded user tokens must carry the scopes the CRM services check, plus
  `custom:legal_entity_id` (Cognito pre-token Lambda).
- The OAuth callback `GET /api/v1/connectors/google/callback` is the only unauthenticated
  route; the load balancer must route it to the Copilot and the provider's redirect URI must be
  registered per environment.

Secrets: the stand-in's signing key is generated into `dev/.keys/` (gitignored). Nothing in this
folder holds a real credential.
