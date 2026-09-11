# User Management — consolidated code conventions

This is the single canonical conventions file for everything under `services/user-management/`. Do not maintain a second copied `CONVENTIONS.md` inside the service; update this file instead so the rules cannot drift. If a rule here conflicts with a habit from another project, this file wins. If you need to break a rule, write the reason in a comment at the break.

Stack: **Java 21**, **Spring Boot 4.1.1**, Maven, PostgreSQL (Aurora Serverless v2), Flyway, Testcontainers. Spring Boot 3.x is at end of OSS support — do not downgrade without agreeing it with the team first.

---

## 1. Folder structure

Create exactly these directories. Do not invent siblings without updating this file.

```
services/user-management/
├── pom.xml
├── Dockerfile
├── src/main/java/com/scrooge/crm/usermanagement/
│   ├── UserManagementApplication.java     ← ONLY file in the root package
│   ├── api/                               ← presentation. HTTP in, HTTP out.
│   │   ├── dto/
│   │   └── error/
│   ├── domain/                            ← business rules. The valuable half.
│   └── infrastructure/
│       ├── cognito/                       ← identity-provider adapter
│       ├── dynamodb/                      ← final audit-store adapter
│       ├── ses/                           ← email-delivery adapter
│       ├── secretsmanager/                ← runtime secret retrieval
│       ├── security/                      ← filter chain, JWT → principal
│       └── config/                        ← @ConfigurationProperties records
├── src/main/resources/
│   ├── application.yml
│   ├── application-local.yml
│   └── db/migration/
└── src/test/java/com/scrooge/crm/usermanagement/
    ├── domain/
    ├── api/
    └── integration/
```

### Which file goes where

| You are writing                       | Put it in                          | Named                                    |
| ------------------------------------- | ---------------------------------- | ---------------------------------------- |
| The `@SpringBootApplication` class    | root package, nothing else there   | `UserManagementApplication.java`         |
| An HTTP endpoint                      | `api/`                             | `<Resource>Controller.java`              |
| A request or response body            | `api/dto/`                         | `<Verb><Noun>Request` / `<Noun>Response` |
| Exception → HTTP mapping              | `api/error/`                       | `GlobalExceptionHandler.java`            |
| A JPA entity                          | `domain/`                          | `<Noun>.java`                            |
| An enum of domain states              | `domain/`                          | `<Noun>.java`                            |
| A pure decision rule                  | `domain/`                          | `<Noun>Policy.java`                      |
| Orchestration across entities         | `domain/`                          | `<Noun>Service.java`                     |
| A Spring Data repository interface    | `domain/`                          | `<Entity>Repository.java`                |
| A port to an external system          | `domain/`                          | `<Capability>Port.java`                  |
| The implementation of such a port     | `infrastructure/<tech>/`           | `<Tech><Capability>Adapter.java`         |
| `SecurityFilterChain`, JWT conversion | `infrastructure/security/`         | `<Purpose>Config` / `<Purpose>Converter` |
| Typed config                          | `infrastructure/config/`           | `<Area>Properties.java`                  |
| A schema change                       | `src/main/resources/db/migration/` | `V<n>__<snake_case>.sql`                 |

**Why repositories live in `domain/` and adapters do not.** Spring Data interfaces _are_ the domain's data-access contract and wrapping them in a second hand-written interface buys nothing. Anything crossing a **process** boundary — Cognito, email, the audit sink — gets a port in `domain/` and an adapter in `infrastructure/`, because those genuinely get swapped. The identity provider is the live example: Keycloak is a permitted alternative, so no Cognito type may ever appear outside `infrastructure/cognito/`.

### Layering rules

```
api  →  domain  ←  infrastructure
```

- `api` may import `domain`. It must **never** touch a repository directly, and never import `infrastructure`.
- `domain` must **never** import `api` or `infrastructure`. Its only framework imports are Spring Data, Jakarta Persistence, Jakarta Validation and Spring's `@Service`/`@Transactional`.
- `infrastructure` may import `domain` — that is how an adapter implements a port.
- AWS SDK types may appear only inside the corresponding `infrastructure/<aws-service>/` package: Cognito types in `infrastructure/cognito/`, DynamoDB types in `infrastructure/dynamodb/`, SES types in `infrastructure/ses/`, S3 types in `infrastructure/s3/` and Secrets Manager types in `infrastructure/secretsmanager/`. They must never appear in `api/`, `domain/`, another provider's adapter, or public port signatures. No `jakarta.servlet` import inside `domain`.

Worth adding ArchUnit later to enforce this in CI rather than by review.

---

## 2. Naming

### Packages

Lowercase, no underscores, no camelCase, **singular** (`domain`, not `domains`).

### Types

| Kind          | Pattern                                                                       | Example                            |
| ------------- | ----------------------------------------------------------------------------- | ---------------------------------- |
| Entity        | singular noun, `Crm` prefix where the bare name clashes with a framework type | `CrmUser`, `CrmSession`            |
| Enum          | singular noun                                                                 | `Role`, `AccountStatus`            |
| Pure rule     | `<Noun>Policy`                                                                | `SessionPolicy`                    |
| Orchestration | `<Noun>Service`                                                               | `AuthorizationCheckService`        |
| Repository    | `<Entity>Repository`                                                          | `CrmSessionRepository`             |
| Port          | `<Capability>Port`                                                            | `IdentityProviderPort`             |
| Adapter       | `<Tech><Capability>Adapter`                                                   | `CognitoIdentityProviderAdapter`   |
| Controller    | `<Resource>Controller`, singular class / plural URL                           | `UserController` → `/api/v1/users` |
| Request DTO   | `<Verb><Noun>Request`                                                         | `CreateUserRequest`                |
| Response DTO  | `<Noun>Response`                                                              | `UserResponse`                     |
| Config        | `<Area>Properties`                                                            | `SessionProperties`                |
| Exception     | `<Problem>Exception`                                                          | `SessionNotFoundException`         |

`Crm` prefix only where it earns its place — `CrmUser` avoids colliding with Spring Security's `User`. Do not prefix everything.

Never use `Util`, `Helper`, `Manager`, `Handler` (except `GlobalExceptionHandler`), `Data`, `Info`, or `Impl`. A class named `Impl` means the interface was unnecessary.

### Methods

- **Booleans** read as assertions: `isTerminal()`, `permitsProtectedAccess()`, `qualifiesAsActivity()`. Never `checkX()` or `getIsX()`.
- **Commands** are imperative: `terminate()`, `reserveEmail()`.
- **Queries** are named for what they return: `absoluteDeadline()`, not `getAbsoluteDeadline()`. Reserve `get` for plain accessors; records give those for free.
- **Repositories** use Spring Data derived-query naming: `findByEmailNormalized`, `existsByCognitoSub`.
- Avoid boolean parameters at call sites. `evaluate(status, authAt, lastActivityAt, now)` is fine; `terminate(user, true, false)` is not — use an enum.

### Tests

Method names are camelCase sentences describing behaviour, matching Spring's own style. **No** `test` prefix, **no** `should`, **no** `given_when_then` underscores.

```java
@Test
void sessionIsExpiredExactlyAtTheInactivityDeadline() { ... }

@Test
void refreshDoesNotAdvanceTheInactivityDeadline() { ... }
```

Class names: `<ClassUnderTest>Test` for unit and slice tests, `<Feature>IT` for anything needing Docker.

---

## 3. Java style

**Records for anything that is data.** All DTOs, all `@ConfigurationProperties`, all value objects. Records are the default; a class needs a reason.

**No Lombok.** Java 21 records plus explicit code cover it, and Lombok does not compose with records. Do not add the dependency.

**Constructor injection only.** Single constructor, no `@Autowired`, fields `private final`. No field or setter injection, ever.

```java
@Service
public class AuthorizationCheckService {
    private final CrmSessionRepository sessions;
    private final SessionPolicy policy;
    private final Clock clock;

    public AuthorizationCheckService(CrmSessionRepository sessions, SessionPolicy policy, Clock clock) { ... }
}
```

**Always inject `Clock`; never call `Instant.now()` directly.** Session deadlines are the core of this service and must be testable at their exact boundaries. A hardcoded `now()` makes that impossible. Provide a `Clock` bean (`Clock.systemUTC()`) and use `Clock.fixed(...)` in tests.

**Time is `Instant`, stored as `TIMESTAMPTZ`.** Never `Date`, never `LocalDateTime` for a moment in time. UTC everywhere; format for display in the frontend only.

**Nulls:** `Optional` for repository lookups that may miss. Never return `null` from a domain method, never accept `null` as a meaningful argument. Nullable database columns need a comment saying why.

**Immutability:** prefer `final` fields and returning new instances. JPA entities need mutable fields and a protected no-arg constructor — that is the exception, keep it contained.

**Pure where possible.** A `*Policy` class must have no Spring annotations, no I/O, no clock access, and must be deterministic — every input arrives as a parameter. That is what makes the session deadline tests fast and exact.

---

## 4. Spring Boot 4.1 specifics

Verified against current Spring Boot 4.1 documentation.

**Main class in the root package**, above everything else — `@SpringBootApplication` uses its package as the component-scan and entity-scan base. Add `@ConfigurationPropertiesScan` there.

**Typed config as records with constructor binding**, which is the 4.1 idiom:

```java
@ConfigurationProperties("crm.session")
public record SessionProperties(Duration inactivityTimeout, Duration absoluteTimeout) {}
```

Bind config to these, never `@Value` on a field.

**Security config** as a `SecurityFilterChain` bean using the lambda DSL, in `infrastructure/security/`. This service is an OAuth2 **resource server** only — it validates tokens and never issues them.

**Configuration keys** are kebab-case under a `crm.` prefix: `crm.session.inactivity-timeout`. Non-secret deployment settings may come from environment variables. An environment variable may contain a secret name or ARN, but never the secret value.

**Production secrets** are fetched at runtime from AWS Secrets Manager by code isolated in `infrastructure/secretsmanager/`. ECS tasks authenticate to AWS through narrowly scoped task roles; never configure static AWS access keys in application files, container environment variables or images. Each task role may read only the secret ARNs required by that service. Keep retrieved values only in memory, never expose them through configuration endpoints or logs, and define how clients such as the database connection pool refresh after rotation. Local and automated tests use synthetic values or credentials supplied directly by their test fixtures and containers; they must never read production secrets. Nothing sensitive is committed, including in `application-local.yml`.

---

## 5. API conventions

- Public endpoints: `/api/v1/...`. Service-to-service: `/internal/v1/...`. Version in the path, always.
- Resource paths are plural nouns, lowercase, hyphenated: `/api/v1/users`, `/internal/v1/authorization-checks`.
- Request and response bodies are records in `api/dto/`. **Never expose an entity over HTTP** — it leaks schema and risks leaking fields that must never travel (password state, MFA secrets, Cognito internals).
- Validate with Jakarta Validation annotations on the request record plus `@Valid` on the parameter.
- Errors use RFC 9457 `ProblemDetail`, produced centrally in `api/error/`. Controllers throw; they do not build error bodies.
- JSON is camelCase. Lists are paginated. Never return a bare array as a top-level body.
- No endpoint returns a different shape based on caller role — filter the _set_, not the schema.

---

## 6. Database and migrations

- One migration per change: `V<n>__<snake_case_description>.sql`, sequential `n`, e.g. `V2__add_invitation_table.sql`.
- **Never edit an applied migration.** Flyway checksums them; a change breaks every environment. Write `V<n+1>` instead.
- Migrations must be backward-compatible across one release, because a container rollback does not reverse a migration. Add columns nullable, backfill, then tighten in a later release.
- Table and column names: `snake_case`, singular table names (`crm_user`).
- Constraint naming: `pk_`, `uq_`, `fk_`, `ck_`, `ix_` prefix then table then column(s).
- **Put invariants in the database when it can hold them.** The single-root rule and email reservation are unique indexes, not application checks, so concurrent requests cannot both win.
- Comment non-obvious constraints in the SQL. The migration is read far more often than it is written.

---

## 7. Tests

Three tiers, three locations, three speeds.

| Tier        | Location                | Annotation        | Docker | Use for                                    |
| ----------- | ----------------------- | ----------------- | ------ | ------------------------------------------ |
| Unit        | `test/.../domain/`      | none              | no     | Policies, entities, pure rules             |
| Slice       | `test/.../api/`         | `@WebMvcTest`     | no     | Controller routing, validation, auth rules |
| Integration | `test/.../integration/` | `@SpringBootTest` | yes    | Real schema, real queries, wiring          |

- Unit tests must not start a Spring context. If a domain class needs one, it is in the wrong package.
- Slice tests use `MockMvcTester` (the 4.x idiom) and `@WithMockUser` for role cases.
- Integration tests use Testcontainers with `@ServiceConnection` and `@Testcontainers(disabledWithoutDocker = true)`, against the same PostgreSQL major as Aurora. **Never** test against H2 — it will not reproduce partial indexes or `TIMESTAMPTZ` behaviour, and both matter here.
- Name the mocked boundary explicitly. A test using a fake Cognito must not be reported as evidence of real Cognito behaviour.
- Every permission rule gets both an allow case and a deny case. A deny case that only checks the UI is not a test.

---

## 8. Logging and audit

**These are two different things and must not share a code path.**

- **Operational logs**: SLF4J, `private static final Logger log = LoggerFactory.getLogger(X.class)`. For diagnosing the service. Free to be lossy.
- **Audit records**: a domain concern, written through the audit port, carrying actor, affected user, action, time, outcome and correlation ID. Must not be lost when a business change succeeds.

Operational logs use an independently configured 30-day lifecycle. Final audit records, minimal deleted-user references and required email reservations do not automatically expire during the project. Failed audit-outbox records remain until successful redrive; delivered outbox rows may be cleaned only after durable final-store acceptance. Do not reuse an operational-log retention setting for audit or business records.

Never log a password, token, MFA secret, verification code, or session identifier. Never log a full email at INFO. When in doubt, log the stable user ID — that is what it is for.

---

## 9. Commits and branches

- Branch: `microservice/user-mgmt`. Feature work branches off it.
- One logical change per commit. A commit that both moves files and changes behaviour is two commits. The initial scaffold is the one fair exception — there is no prior state to bisect against.
- Do not commit anything that fails `mvn verify`.

### Commit messages — Conventional Commits

```
<type>(<scope>): <description>

<body>

<footers>
```

- **Subject**: imperative, lowercase after the colon, no trailing period, ideally ≤72 characters.
- **Scope**: the service or area — `user-management`, `deps`, `ci`. Omit only when genuinely repo-wide.
- **Type**: pick the dominant change when a commit spans several.

| Type       | Use for                                               |
| ---------- | ----------------------------------------------------- |
| `feat`     | New capability                                        |
| `fix`      | Bug fix                                               |
| `docs`     | Documentation only, including `plan.md` and this file |
| `refactor` | Behaviour-preserving restructuring                    |
| `test`     | Adding or correcting tests only                       |
| `build`    | Maven, Docker, dependencies                           |
| `ci`       | Pipeline configuration                                |
| `chore`    | Housekeeping that fits nothing above                  |

- **Body**: explain _why_, not what — the diff already says what. Wrap at 72 columns.
- **Breaking API changes**: `!` after the scope and a `BREAKING CHANGE:` footer. This matters here: consuming services deploy independently, so the authorisation-check contract cannot change silently.
- **State what was verified** in the body when a commit claims working code, and say plainly what was not run. A skipped test is not a passing test.
