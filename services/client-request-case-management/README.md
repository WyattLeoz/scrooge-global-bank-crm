# Client Request & Case Management Service

Spring Boot service that owns agent case requests and their lifecycle. For the current MVP, cases are created manually by an agent.

## Case lifecycle

| From | Allowed next status |
|---|---|
| NEW | IN_REVIEW, ESCALATED, REJECTED |
| IN_REVIEW | NEEDS_INFORMATION, ESCALATED, APPROVED, REJECTED |
| NEEDS_INFORMATION | IN_REVIEW, REJECTED |
| ESCALATED | IN_REVIEW, APPROVED, REJECTED |
| APPROVED | COMPLETED |
| REJECTED, COMPLETED | none (closed, no further edits) |

ESCALATED, REJECTED and NEEDS_INFORMATION require a written reason. A flag is private to the agent who set it. Every change is recorded in the case timeline. A case is visible only to its assigned agent; anyone else gets 404.

## API (`/api/v1/cases`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/` | Create a case |
| GET | `/` | List my cases (`status`, `category`, `flagged`, `page`, `size` up to 100) |
| GET | `/{caseNumber}` | Case plus timeline |
| PATCH | `/{caseNumber}` | Edit details (not when closed) |
| POST | `/{caseNumber}/status` | `{targetStatus, reason}` |
| PUT / DELETE | `/{caseNumber}/flag` | Flag / unflag for me |

Errors use RFC 9457 problem details.

## Authentication

* Deployed profiles: a Cognito access token is required; its `sub` is the agent id (`CRM_COGNITO_ISSUER_URI`).
* `local` profile only: the agent id is read from the `X-Agent-Id` header. Never enable this profile in a deployed environment.

Agent-to-client assignment is not checked yet (`StubAgentClientAccessAdapter` allows everything) until Client Management provides it.

## Run locally

With Docker (Postgres and the API, one command):

```
cd services\client-request-case-management
docker compose up --build
```

Stop with `docker compose down` (add `-v` to also wipe the data). The API is on port 8085, Postgres on 5433. Swagger UI is at `/swagger-ui.html`.

Without Docker for the API itself (needs Java 25 and the database above running):

```
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

## Tests

```
mvn test      # unit and slice tests, no Docker
mvn verify    # adds *IT tests that use Testcontainers (Docker required)
```
