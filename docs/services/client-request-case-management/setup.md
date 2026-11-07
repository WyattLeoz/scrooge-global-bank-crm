# Client Request Case Management: setup

Working directory for component commands and source paths: `services/client-request-case-management/`, unless stated otherwise.

## Run locally

With Docker (Postgres and the API, one command):

```bash
CRM_CLIENT_MANAGEMENT_BASE_URL=http://host.docker.internal:8080 docker compose up --build
```

The example targets Client Management on host port 8080; adjust it to match your running service. Compose otherwise defaults to host port 8082. On Linux, ensure `host.docker.internal` resolves to the host or use your configured host address.

Stop with `docker compose down`; preserve the database volume unless a destructive reset is intentionally approved. The API is on port 8085, Postgres on 5433. Swagger UI is at `/swagger-ui.html`. The load balancer's HTTPS port (`CRM_ALB_TLS_PORT`, 8443 on dev, with a self-signed certificate the image makes at start) stays off locally.

Without Docker for the API itself (needs Java 25 and the database above running):

```sh
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```

## Sign-in and staff access

Deployed profiles accept only this app's staff access tokens, and ask User Management about the caller on every request with Case Desk's own machine token. Without these settings the service does not start outside the `local` profile. Dev sets them from Terraform ([services.tf](../../../terraform/environments/dev/services.tf)); the client secret is the `case-machine` runtime secret, which Terraform writes.

| Setting | Meaning |
| --- | --- |
| `CRM_COGNITO_ISSUER_URI` | The user pool issuer |
| `CRM_COGNITO_JWK_SET_URI` | Optional; defaults to the issuer's `/.well-known/jwks.json` |
| `CRM_COGNITO_ALLOWED_CLIENT_IDS` | The staff app client, comma-separated if more than one |
| `USER_MANAGEMENT_URL` | User Management's base URL |
| `CRM_USER_MANAGEMENT_CLIENT_ID`, `CRM_USER_MANAGEMENT_CLIENT_SECRET` | The `case-service` machine client |
| `CRM_COGNITO_TOKEN_URI` | Cognito's `/oauth2/token` endpoint |
| `CRM_USER_MANAGEMENT_SCOPE` | Defaults to `user-management/authorization.check` |

Under `local`, the `X-Agent-Id` header still signs you in as a fake Agent. A real Cognito bearer under `local` is checked the same way as on dev, so it needs all of the settings above; without them it gets 503.

### Startup warm-up

After the port opens and before the service reports ready, `AuthorizationWarmUp` takes the staff-access check through its first-use setup: it fetches Cognito's signing keys, sends User Management 20 checks for a subject no user has (which also fetches and caches the machine token; User Management refuses them and writes nothing), and sends itself 20 requests that are refused with 401. Failures only log, and the User Management breaker is reset afterwards. It is the same warm-up as [Client Management's](../client-management/setup.md#startup-warm-up), where a burst of first sign-ins on a new task otherwise made one machine-token fetch per request. `CRM_STAFF_ACCESS_WARM_UP=false` turns it off; tests do.

## Gmail intake

Gmail's own settings are in [API and integrations](api.md#gmail-intake). Background intake ([how it works](README.md#gmail-intake)) adds:

| Variable | Purpose |
|---|---|
| `CRM_GMAIL_INTAKE_QUEUE_URL` | The `case-intake` SQS queue. Set by Terraform (`terraform/environments/dev/case-intake.tf`) when `enable_case_gmail` is on, with send and receive on the task role. Empty locally: emails are sorted on a thread in the service. |
| `CRM_GMAIL_SYNC_INTERVAL` | How often every agent's Gmail is synced; `5m` by default |
| `CRM_GMAIL_CLIENT_LIST_MAX_AGE_HOURS` | An agent whose client contacts Fetch has not refreshed for this long is not synced; `24` by default |

The queue's region is `AWS_REGION`. Its dead-letter queue and an age alarm (emails waiting over 15 minutes) notify the alarms topic.

## Client erasure

[How it works](README.md#client-erasure).

| Variable | Purpose |
|---|---|
| `CRM_CLIENT_ERASURE_QUEUE_URL` | The SQS queue an EventBridge rule fills with Client Management's `client.erased` events (`crm.client-request.client-erasure.queue-url`). Empty by default, locally and in tests: nothing is read. Its region is `AWS_REGION`. |
| `CRM_AUDIT_LEGAL_ENTITY_ID` | This service's legal entity (`sg` by default). An event for another legal entity's client is removed with a warning. |

The task role needs `sqs:ReceiveMessage`, `sqs:DeleteMessage`, `sqs:ChangeMessageVisibility` and `sqs:GetQueueAttributes` on that queue, and, to delete the client's files from the versioned documents bucket, `s3:ListBucketVersions` on the bucket with `s3:DeleteObject` and `s3:DeleteObjectVersion` on `cases/*`. The queue's visibility timeout should be 300 s (as the consumer asks), with a dead-letter queue after 5 receives and an alarm on it.

## Meeting notes

**Team, once.** In the Google Cloud project used for Gmail intake, enable the **Google Calendar API**, add the scope `https://www.googleapis.com/auth/calendar.events.readonly` to the OAuth consent screen, and add `<redirect base URL>/api/v1/mailbox/meeting-sources/calendar/callback` to the OAuth client's authorised redirect URIs (Calendar is connected with its own consent, beside the existing Gmail callback). No new secret is needed: the Calendar refresh token is sealed with `CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY`, and the model is the same one as classification (`CRM_CLASSIFICATION_PROVIDER=bedrock`, `CRM_CLASSIFICATION_MODEL_ID`). Outbound HTTPS to `www.googleapis.com` goes through the existing NAT. The transcripts come from the [notetaker](#notetaker), so adding a meeting to a case needs it on.

**Each Agent.** Under **My Account → Connected apps** (also linked from the Request inbox): connect Google Calendar (its own consent, and it may be a different Google account from Gmail). An older Gmail connection that already holds the Calendar permission keeps working until Calendar is connected here.

| Setting | Default | Meaning |
| --- | --- | --- |
| `CRM_MEETINGS_PROVIDER` | `google` | `google`, or `seed` for a bundled synthetic calendar with no network. The service no longer starts with `fireflies`, the old default: change it to `google`. |
| `CRM_GOOGLE_CALENDAR_API_BASE_URL` | `https://www.googleapis.com` | |

**Local and demos.** Run with `CRM_MEETINGS_PROVIDER=seed`. Calendar meetings from `src/main/resources/meetings/seed-meetings.json` then appear for the clients `jane.tan@example.com`, `bala.kumar@example.com` and `chen.wei@example.com` that Client Management's local seed creates, and **Find meetings** on a case for one of them lists them as Calendar only. Adding a meeting also needs a notetaker that heard it and a model (`CRM_CLASSIFICATION_PROVIDER=bedrock` with AWS credentials).

## Notetaker

Off by default. Dev sets the settings below while Infrastructure Operations' `enable_notetaker` is on ([notetaker.tf](../../../terraform/environments/dev/notetaker.tf)); the key comes from the `notetaker-vexa-key` runtime secret, which a key task beside Vexa mints on Vexa's first start. With `CRM_NOTETAKER_PROVIDER=vexa` the service reaches a self-hosted Vexa inside the VPC with the CRM's own Vexa key, minted with Vexa's admin API (`POST /admin/users/{id}/tokens?scopes=bot,tx`). Vexa must be set up to send audio to the [notetaker transcription service](../notetaker-transcription/README.md), never to its hosted transcription.

| Setting | Default | Meaning |
| --- | --- | --- |
| `CRM_NOTETAKER_PROVIDER` | `off` | `off`, or `vexa` |
| `CRM_NOTETAKER_BASE_URL` | | Vexa's API gateway, for example `http://vexa.internal:8056`; required for `vexa` |
| `CRM_NOTETAKER_API_KEY` | | The CRM's Vexa key, from Secrets Manager; required for `vexa` |
| `CRM_NOTETAKER_BOT_NAME` | `Scrooge notetaker` | The bot's name in the call |
| `CRM_NOTETAKER_LANGUAGE` | `en` | The two-letter language the bot asks for; the transcription service maps it to a Transcribe language |

The lobby wait (15 minutes), the time a bot stays alone (2 minutes) and the sweep interval (10 minutes) are `crm.client-request.notetaker.*` in `application.yml`.
