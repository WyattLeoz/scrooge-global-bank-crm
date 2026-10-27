# Code conventions

## Component boundaries

Keep service-owned business rules, persistence and APIs in their service. Integrate through explicit contracts; avoid shared application code that couples independent releases. Client, Account and Transaction behaviour belongs to Client Management. Infrastructure belongs exclusively under `terraform/`.

Backend services live under `services/`, Lambda workers under `lambdas/`, and the UI under `frontend/`. Each Lambda directory owns its source, tests and evaluation scripts; Terraform owns its deployment configuration.

Preserve authentication, current-state authorization, ownership and legal-entity isolation. Agents work their clients; administrators have the read-only client visibility described in the [product overview](../../README.md). Enforce authorization on the backend, including deny cases in tests.

## Java services

Use the Java/Spring versions declared by each POM; Java services currently target Java 25. Follow the existing `api`, `domain` and `infrastructure` boundaries and cohesive workflow packages. Keep policies deterministic and free of I/O. Use constructor injection, typed configuration and records for DTOs/value data where appropriate. Do not add Lombok.

Expose DTOs rather than persistence entities. Validate inputs at API boundaries; use the component's existing problem-details error contract. Inject `Clock` for time-dependent logic; use UTC instants for moments in time and `TIMESTAMPTZ` in PostgreSQL. Apply the [migration rules](database-migrations.md) for schema changes.

Keep unit tests focused on behaviour, API tests on validation/authorization and integration tests on real persistence/wiring. Use PostgreSQL rather than H2 for PostgreSQL-specific behaviour. Do not silently skip required integration coverage.

## Frontend and Python

Follow existing TypeScript/React patterns, Biome configuration and package scripts. Keep generated API types generated from their canonical contracts. UI visibility does not replace backend authorization. Preview data must remain clearly distinguished from service-backed workflows.

For Python components, follow their existing module/test structure and pinned runtime/dependencies. Keep extraction, validation and business decisions separate; validate model output before using it. Run the affected component's tests.

## Logging and audit

Operational logs diagnose failures; audit records capture business actions durably through the existing audit integration. Never log tokens, passwords, verification codes, document content or unnecessary personal data. Preserve audit intent when a business transaction succeeds.
