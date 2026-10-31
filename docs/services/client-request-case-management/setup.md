# Client Request Case Management: setup

Working directory for component commands and source paths: `services/client-request-case-management/`, unless stated otherwise.

## Run locally

With Docker (Postgres and the API, one command):

```bash
CRM_CLIENT_MANAGEMENT_BASE_URL=http://host.docker.internal:8080 docker compose up --build
```

The example targets Client Management on host port 8080; adjust it to match your running service. Compose otherwise defaults to host port 8082. On Linux, ensure `host.docker.internal` resolves to the host or use your configured host address.

Stop with `docker compose down`; preserve the database volume unless a destructive reset is intentionally approved. The API is on port 8085, Postgres on 5433. Swagger UI is at `/swagger-ui.html`.

Without Docker for the API itself (needs Java 25 and the database above running):

```sh
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

## Meeting notes

**Team, once.** In the Google Cloud project used for Gmail intake, enable the **Google Calendar API**, add the scope `https://www.googleapis.com/auth/calendar.events.readonly` to the OAuth consent screen, and add `<redirect base URL>/api/v1/mailbox/meeting-sources/calendar/callback` to the OAuth client's authorised redirect URIs (Calendar is connected with its own consent, beside the existing Gmail callback). No new secret is needed: the Fireflies key is sealed with `CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY`, and the model is the same one as classification (`CRM_CLASSIFICATION_PROVIDER=bedrock`, `CRM_CLASSIFICATION_MODEL_ID`). Outbound HTTPS to `api.fireflies.ai` and `www.googleapis.com` goes through the existing NAT.

**Each Agent.** Under **My Account → Connected apps** (also linked from the Request inbox): connect Google Calendar (its own consent, and it may be a different Google account from Gmail), and paste their own Fireflies API key (Fireflies, Integrations, Fireflies API). An older Gmail connection that already holds the Calendar permission keeps working until Calendar is connected here.

| Setting | Default | Meaning |
| --- | --- | --- |
| `CRM_MEETINGS_PROVIDER` | `fireflies` | `fireflies`, or `seed` for bundled synthetic meetings with no network and no keys |
| `CRM_FIREFLIES_API_BASE_URL` | `https://api.fireflies.ai` | |
| `CRM_GOOGLE_CALENDAR_API_BASE_URL` | `https://www.googleapis.com` | |

**Local and demos.** Run with `CRM_MEETINGS_PROVIDER=seed` and a model (`CRM_CLASSIFICATION_PROVIDER=bedrock` with AWS credentials). Meetings from `src/main/resources/meetings/seed-meetings.json` then appear for the clients `jane.tan@example.com`, `bala.kumar@example.com` and `chen.wei@example.com` that Client Management's local seed creates. Open a case for one of them, press **Find meetings**, then **Add to case**.
