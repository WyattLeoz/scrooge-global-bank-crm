# Architecture overview — Scrooge Global Bank CRM

Working notes for AI sessions and new contributors. Authoritative scope lives in
the team project doc; this file is the engineering shape of it.

## Context

A banking CRM for "Scrooge Global Bank", built for CS301 by a team of five over
one term. Cloud is **AWS, free tier only** — spend is minimised deliberately, so
prefer managed-free or self-hosted-cheap over anything metered.

Singapore region is the live deployment. A Hong Kong entity is stood up **on
demand only**, to prove the entity-isolation design rather than to run
continuously. Code is written so other regions can be added later.

## Roles and access

Three fixed roles, set by the module brief. No new roles.

| Role | Can |
| --- | --- |
| **Root Admin** | Created at bootstrap. The only role that can create Admins. Privilege is never transferable. |
| **Admin** | Manages agents; reassigns clients when an agent leaves. **No access to client information or client transactions.** |
| **Agent** | Works with their assigned clients. |

Cross-cutting rules: soft delete everywhere; clients are emailed on any change
to their information (one-way notification); NRIC handling and document
upload/OCR are out of scope — client verification is a manual agent action.

## Scale targets

~100 concurrent users, ~100 req/s, ~1000 agents per month, 20–40 clients per
agent, 5 s API latency budget, 30-day log retention. These are modest on
purpose — do not over-engineer for throughput the brief does not ask for.

## Services

Each service is a Spring Boot 4.1 application with the same internal shape
(`api → domain ← infrastructure`). See `AGENTS.md` for the layering contract.

| Service | Responsibility |
| --- | --- |
| `services/client-management/` | Consolidated **Client, Account, and Transaction** service — client profiles, bank accounts, and read-only imported transaction history. See `services/client-management/docs/README.md`. |
| `services/user-management/` | Identity, roles, sessions, agent→client authorization checks. OAuth2 **resource server** only — validates tokens, never issues them. Identity provider behind `IdentityProviderPort` (Cognito today, Keycloak permitted) — no AWS SDK type escapes `infrastructure/cognito/`. |
| `services/meeting-copilot/` | **Feature 5** — Meeting Context AI Copilot, now a chat interface over the same context pipeline. See its spec doc. |

Branches in flight: `microservice/account-mgmt`, `microservice/client-mgmt`,
`microservice/transactions`. `microservice/user-mgmt` is merged to `main`.

There is **no root aggregator POM** — each service is a standalone Maven project
with its own `pom.xml`, `Dockerfile`, Flyway migrations and
`openapi/<name>-v1.yaml`. Build from inside the service directory.

Layering is enforced by **ArchUnit** in each service's
`src/test/java/.../architecture/ArchitectureTest.java`, not by code review.

Other feature modules are owned by teammates and are added as they land.

## Innovation features

Three, chosen to be distinct from each other:

- **A** — fraud / anomaly detection (AI)
- **B** — RM copilot with agent orchestration and MCP tools
- **C** — portfolio health and data quality (deliberately no AI)

Feature 5 as scoped in `docs/features/feature-05-meeting-context-copilot.md` is
the meeting-preparation slice of the copilot line of work.

## Shared platform decisions

- **PostgreSQL** (Aurora Serverless v2) with **Flyway** migrations per service.
  Never test against H2 — partial indexes and `TIMESTAMPTZ` behaviour both matter.
- **Instants in UTC**, stored `TIMESTAMPTZ`, formatted only in the frontend.
- **Audit is a domain concern**, written through a port, and must survive any
  successful business change. Operational logging is separate and may be lossy.
- **MCP is an integration layer, not the innovation.** External sources (Gmail,
  Calendar, Zoom) sit behind a connector gateway so the core workflow never
  depends on a provider's details.

## Where to look

| You want | Read |
| --- | --- |
| Coding rules | `AGENTS.md` |
| Feature 5 scope, API, tests | `docs/features/feature-05-meeting-context-copilot.md` |
| client-management specifics | `services/client-management/docs/README.md` |
| user-management specifics | `services/user-management/CONVENTIONS.md` |
| Commit format | `AGENTS.md` § Commits and branches |
