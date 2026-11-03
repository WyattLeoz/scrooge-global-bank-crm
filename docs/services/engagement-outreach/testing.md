# Outreach testing

Record results against the exact revision. Local tests, stubs and disposable databases do not
establish deployed acceptance.

## Backend verification

Use Java 25 and a running Docker engine. From `services/engagement-outreach/`:

```sh
env -u AWS_PROFILE -u AWS_ACCESS_KEY_ID -u AWS_SECRET_ACCESS_KEY -u AWS_SESSION_TOKEN \
  AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null AWS_EC2_METADATA_DISABLED=true \
  ./mvnw verify
```

The run uses disposable PostgreSQL 17.7 containers, never the Compose database or AWS. Unit tests
(`*Test`) run first, then the integration tests (`*IT`), then the coverage gate: every branch of
the contact rules (`ContactRules`) and of attempt validation (`AttemptValidator`) must be covered.

What the suites cover:

| Area | Tests |
| --- | --- |
| Contact rules, attempt validation, the outcome and channel policy | `ContactRulesTest`, `AttemptValidatorTest`, `OutcomeChannelPolicyTest` |
| Recording an attempt: rules, overrides, callbacks, closures, idempotency, races, Client Management's decision | `LogAttemptIT`, `AttemptRateLimitIT` |
| The queue and the home page counts | `QueueIT` |
| A client's history, its filters and Client Management's decision | `ClientHistoryIT` |
| Integrated mode against stub User and Client Management | `IntegratedModeIT` |
| Demo mode on the seed, checked against the OpenAPI contract | `DemoScenarioIT` |
| The OpenAPI contract against the code's enums, bodies and limits | `OpenApiContractTest` |
| Migrations, the schema Hibernate expects, PostgreSQL 17 and Aurora settings | `SchemaMigrationIT`, `RepositoryRoundTripIT`, `Postgres17UpgradeIT`, `AuroraSchemaIT` |
| The outbox and audit delivery | `EventOutboxIT`, `DurableAuditDeliveryIT`, the audit subscriber tests |
| Client erasure: the queue message, polling and deletion, the legal entity check, and erasing twice on the real schema | `ClientErasedMessageTest`, `ClientErasureConsumerTest`, `ClientErasureServiceTest`, `ClientErasureIT` |
| Tokens and scopes, configuration checks, the User and Client Management adapters, package boundaries | `SecurityTest`, `OutreachPropertiesTest`, `IntegrationPropertiesTest`, the adapter tests, `ArchitectureTest` |
| The service against real Client Management over HTTP | `RealClientManagementHttpIT` |

`RealClientManagementHttpIT` builds and starts Client Management's HTTP fixture from its POM, so
Maven must be on `PATH`, and the checked-out Client Management must answer both
`RECORD_OUTREACH` and `READ_OUTREACH_HISTORY`. It checks that an Agent can record and read their
own client's outreach, another Agent and an unknown client get `404`, and nothing is copied.

## Demo seed

```sh
python3 seed-tools/generate_seed.py --check
```

It fails if `src/main/resources/seed/outreach-demo.json` does not match the generator; see
[demo data](setup.md#demo-data).

## Frontend

The [frontend setup guide](../../frontend/setup.md) owns the frontend's unit, browser, typecheck,
lint and build commands, including the mocked Outreach responses.
