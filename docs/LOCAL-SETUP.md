# Local CRM setup and testing guide

Updated 2026-10-15. This records this chat's fixes and gives a repeatable Windows PowerShell setup for the current staff frontend, User Management, and consolidated Client Management.

## 1. What changed, and what is still pending

| Item | Status and purpose |
|---|---|
| `services/user-management/pom.xml` | Added `software.amazon.awssdk:signin`. The existing AWS BOM supplies version `2.54.17`. This enables profiles created by `aws login`. Maven compilation and dependency resolution passed. |
| `services/user-management/src/main/resources/application.yml` | Added `server.port: ${SERVER_PORT:8081}` so User Management defaults to 8081 and resolves `SERVER_PORT` imported from its `.env`. Client Management stays on 8080. |
| `services/client-management/compose.yml` | Changed the PostgreSQL volume destination from `/var/lib/postgresql/data` to `/var/lib/postgresql`, as required by its PostgreSQL 18 image. The inspected directories were empty. Recreated only the database container and verified it healthy and accepting connections on port 5432. |
| `frontend/public/runtime-config.json` | Locally modified during setup. Actual identifiers are environment-specific; use the template below and verify all fields. No secrets belong here. |
| Backend `.env` files | You reported adding them. Their actual values have not been validated by this guide. Both paths are Git-ignored. |
| AWS profile | Use your own named AWS profile. Login-based profiles use `login_session`; no AWS keys belong in this repository. |
| User Management PostgreSQL | A separate `scrooge-user-postgres` container was observed running on host port 5433. |
| Frontend 404 | The process was launched as `vite 5173`, which interpreted `5173` as the web root directory. Restarting with the correct options returned HTTP 200 for home, sign-in, and callback. The server started by the assistant was then stopped at your request. No source change was needed. |
| Cognito `invalid_scope` | Read-only inspection of the configured SPA client showed `openid`, `email`, and the four CRM scopes were allowed, but `profile` was not. Updated frontend runtime configuration to remove `profile` and request all four CRM scopes. JSON validation and comparison against the inspected allowed scopes passed; successful real sign-in still needs verification. |
| Pending-account sign-in | The frontend previously failed when `/me` rejected a pending account before it could show onboarding. A 403 after successful provider sign-in now offers a restricted setup check without assigning a role or granting app access. Clicking Complete setup calls the existing backend, which validates account state and provider password/TOTP before activation. TypeScript and two mocked browser regression checks passed; real onboarding still needs verification. |
| Authenticator recovery link | The setup page now offers Continue authenticator setup. It creates a fresh PKCE transaction and requests `prompt=login`, returning to `/onboarding`. This forces reauthentication with Cognito managed login rather than relying on an existing provider session cookie. It does not enroll a factor by itself or override the backend's provider-state check. |
| Verified TOTP not active | CloudTrail showed successful managed-login `mfa_totp_POST` events and subsequent token issuance, but `AdminGetUser` omitted the user's active MFA list. Activated the existing factor using `AdminSetUserMFAPreference` with software-token Enabled/PreferredMfa true. Read-back then returned `SOFTWARE_TOKEN_MFA` as active and preferred. No authenticator reset or direct CRM activation was performed. |
| Automatic TOTP finalization | User Management's Complete setup operation now checks the linked subject, enabled provider account, and permanent password; if active TOTP is missing, it attempts activation of an already registered factor and reads back the profile before CRM activation. It does not create/reset a factor or bypass missing enrollment. Restart User Management after this code change. Runtime AWS access needs `cognito-idp:AdminSetUserMFAPreference` on the test pool. |
| Client Management AWS login support | Still pending: its POM currently uses AWS SDK `2.30.36` and lacks `signin`. See section 3 before using real SES/EventBridge with the `<your-aws-profile>` login profile. |
| Root onboarding and complete test pass | Not proven complete by the changes above. Successful compilation and HTTP 200 pages do not prove real sign-in or the manual scenarios. |

No direct `ROOT_BOOTSTRAP_EMAIL` setting was implemented. Root bootstrap still reads an email from Secrets Manager.

## 2. Components and prerequisites

| Component | Address / role |
|---|---|
| React/Vite frontend | `http://localhost:5173` |
| User Management | `http://localhost:8081`; users, sessions, authorization, shared audit |
| Client Management | `http://localhost:8080`; clients, accounts, imported transactions |
| Client PostgreSQL | `localhost:5432`, database `client_management` |
| User PostgreSQL | `localhost:5433`, database `user_management` |
| Optional core-banking simulator | `http://127.0.0.1:8089` |
| AWS | Cognito; Secrets Manager for bootstrap; DynamoDB/SES/EventBridge for complete delivery tests |

Install Java 25, Maven 3.9+, Node.js 22+, Docker Desktop, and AWS CLI v2. The `aws login` workflow requires CLI 2.32.0+. Python is needed only for the optional simulator.

```powershell
java -version
mvn -version
node --version
docker info
aws --version
```

Maven must report Java 25. These commands assume the existing project dependencies are available and ports 5173, 8080, 8081, 5432, and 5433 are free.

The commands below start from the repository root unless stated otherwise. Do not put deployment infrastructure under `services/`. This guide documents the console setup explicitly requested in this chat; the repository's normal infrastructure workflow remains Terraform. It does not authorize applying the wider dev stack or changing its state boundaries.

## 3. Code/build configuration fixes

### Already done: User Management login-profile support

Under `<dependencies>` in `services/user-management/pom.xml`:

```xml
<dependency>
  <groupId>software.amazon.awssdk</groupId>
  <artifactId>signin</artifactId>
</dependency>
```

Do not give this dependency an independent version: the service's AWS BOM already manages it at `2.54.17`.

### Already done: PostgreSQL 18 volume mount

The PostgreSQL service in `services/client-management/compose.yml` now uses:

```yaml
volumes:
  - client-management-postgres:/var/lib/postgresql
```

This correction was made for an empty, failed local initialization. On another machine with existing PostgreSQL data, inspect and preserve that data before changing mount paths or major versions. Do not delete volumes as a routine troubleshooting step.

### Pending: Client Management login-profile support

For Client Management to use the same `aws login` profile for AWS SDK calls, update its `pom.xml`:

1. Change `<aws.sdk.version>2.30.36</aws.sdk.version>` to `<aws.sdk.version>2.54.17</aws.sdk.version>`.
2. Add the same `software.amazon.awssdk:signin` dependency above under `<dependencies>`.
3. Keep all SDK modules managed by the one BOM.
4. Verify before treating this additional change as complete:

```powershell
cd services/client-management
mvn --batch-mode --no-transfer-progress compile dependency:tree '-Dincludes=software.amazon.awssdk:signin'
mvn test
```

The SDK upgrade and tests have NOT been performed as part of writing this guide. User Management's dependency addition was compiled; live credential resolution and bootstrap must still be checked in your session.

AWS documents why each Java project needs `signin`: https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/credentials-temporary.html

No Java business-logic change is needed for local `.env` loading: Client Management's `local` profile imports it, and User Management can load it using the environment variable shown below.

## 4. Cognito console setup

Use the region containing your actual pool. The test guide specifies Singapore, `ap-southeast-1`; all examples below use it. If your pool was created in `us-east-1`, replace the pool region, issuer, domain, and associated settings consistently. A console sign-in region does not make CLI credentials region-specific.

### 4.1 Create the pool and public client

In Cognito, create a user pool/application with:

| Setting | Value |
|---|---|
| Application type | Single-page application (SPA) |
| Suggested application name | `scrooge-crm-local` |
| Sign-in identifiers | Username AND Email, giving username with email alias |
| Required attributes | Email only |
| Self-registration | Disabled; staff creation belongs to CRM |
| Return/callback URL | `http://localhost:5173/sign-in/callback` |
| Public client secret | None |

The backend supplies the CRM user UUID as Cognito username and verified email as an alias. Email-only username mode does not match that adapter. Sign-in identifier configuration is fixed at pool creation; do not delete an existing populated pool to change it without a migration decision.

After creation:

1. Under Authentication / Sign-in, require MFA and enable authenticator-app TOTP. This is the recommended fresh-test configuration: CRM activation requires active TOTP, and optional MFA does not enroll users automatically through managed login.
2. Use a password policy of at least 12 characters, uppercase, lowercase, number, and symbol, with seven-day temporary passwords.
3. Ensure email delivery for invitations is configured and can reach controlled test mailboxes. Keep email auto-verification enabled.
4. Under Branding / Domain, configure an available Cognito domain prefix. Ensure a working hosted/managed login experience is configured for the SPA client.
5. Under Applications / App clients, open the SPA client and edit Login pages. Enable Cognito user pool as provider and authorization-code grant. The frontend already supplies S256 PKCE.
6. Register callback `http://localhost:5173/sign-in/callback` and sign-out `http://localhost:5173/signed-out` exactly. `127.0.0.1` is a different callback origin.
7. Enable token revocation in the app client settings: the backends expect the resulting `origin_jti` access-token claim.

Do not use Cognito groups to assign CRM roles. Root/Agent/Admin roles and current account state come from User Management.

AWS references:
- Sign-in identifiers and aliases: https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-settings-attributes.html
- MFA enrollment behavior: https://docs.aws.amazon.com/cognito/latest/developerguide/user-pool-settings-mfa.html
- Token revocation: https://docs.aws.amazon.com/cognito/latest/developerguide/token-revocation.html

### 4.2 Create resource servers and custom scopes

In the pool, find Resource servers (AWS currently documents this under Branding / Domain), then Create a resource server. Console grouping may vary; these are separate from IAM permissions.

| Resource server name | Identifier | Scope names to add |
|---|---|---|
| Client Management | `client-management` | `clients.read`, `clients.write`, `accounts.read`, `accounts.write` |
| User Management | `user-management` | `authorization.check`, `audit-events.write`, `audit-events.read` |

Enter only the scope name in each scope field. Cognito prefixes it with the resource-server identifier.

Open the SPA app client, locate Login pages, select Edit, and allow:

```text
openid
email
client-management/clients.read
client-management/clients.write
client-management/accounts.read
client-management/accounts.write
```

The app gets staff details and roles from User Management's `/api/v1/me`; it does not need the OpenID `profile` scope for this setup. Leave `profile` out of the frontend request unless you explicitly enable it on the SPA client too. An allowed but unrequested `phone` scope does not need to be added to the frontend request.

Do not grant the human client User Management's internal machine scopes.

### 4.3 Create three distinct machine app clients

Under Applications / App clients, create each as a Machine-to-machine application with a generated secret. Open its Login pages settings and enable ONLY client-credentials grant, with these custom scopes:

| Name | Allowed scopes |
|---|---|
| `scrooge-client-service` | `user-management/authorization.check`, `user-management/audit-events.write`, `user-management/audit-events.read` |
| `scrooge-account-service` | `user-management/authorization.check`, `user-management/audit-events.write` |
| `scrooge-transaction-service` | `user-management/authorization.check` |

Remove generated example scopes such as `default-m2m-resource-server-.../read` from these clients. No callback/logout URLs or human OpenID scopes are needed for M2M. The account/transaction IDs are required by current User Management configuration even though those capabilities run inside consolidated Client Management; no separate retired services need to be implemented.

Securely retain the client-service secret. Its ID/secret are what Client Management uses to call User Management. They are NOT your AWS CLI credentials. The browser client has no secret.

AWS scope/client instructions: https://docs.aws.amazon.com/cognito/latest/developerguide/cognito-user-pools-define-resource-servers.html

## 5. AWS profile and supporting resources

Replace `<your-aws-profile>` with the name of your configured AWS profile. In EACH backend terminal, select it and verify the current session:

```powershell
$env:AWS_PROFILE = "<your-aws-profile>"
aws sts get-caller-identity --region ap-southeast-1
```

The command must succeed and identify the intended account. If the login has expired, complete the established browser-based AWS login workflow before proceeding. `default` contained access-key credentials, so the CLI refused to overwrite it with a console login. A separate named login profile avoids that conflict. Environment access keys, if set, can override profile credentials; do not retain stale session variables in the backend terminal.

`AWS_PROFILE` must be an actual terminal environment variable. Putting it only in Spring's `.env` file does not select a profile for the AWS SDK. Signing into the AWS website alone does not authenticate CLI/SDK calls.

For full testing, prepare these resources in the configured region:

| Resource | Setup / use |
|---|---|
| Root email secret | Secrets Manager, Other type of secret, Plaintext containing ONLY the Root test email. Suggested name `scrooge/local/root-email`. No JSON or quotes. |
| Verification secret | Secrets Manager plaintext random secret string, stable across restarts. Used for email-change code generation/verification. Suggested name `scrooge/local/verification`. |
| Shared audit table | DynamoDB table with schema below. |
| SES email identity | Verify the test sender and ensure allowed delivery to test recipients. Cognito invitation delivery is a separate configuration. |
| EventBridge bus | A dedicated test event bus; supply its name to Client Management. Successful bus submission alone does not prove downstream consumption. |

For Secrets Manager, the `.env` contains the secret NAME or ARN; the actual value stays in Secrets Manager. Neither secret is a CRM password.

Email-change testing requires the AWS principal running User Management to have `secretsmanager:GetSecretValue` on the verification secret configured by `VERIFICATION_SECRET_ID`. Reading the Root bootstrap email secret alone does not grant access to this separate secret. An unreadable or empty verification secret returns `503 VERIFICATION_SERVICE_UNAVAILABLE`; fix resource access before retrying.

Audit table specification, matching current Terraform and application conventions:

| Object | Partition key (String) | Sort key (String) | Projection |
|---|---|---|---|
| Table | `event_id` | None | N/A |
| GSI `audit-list-by-occurred-at` | `audit_list_partition` | `audit_list_sort` | ALL |
| GSI `audit-by-source-resource` | `source_resource_partition` | `source_resource_sort` | ALL |

Use on-demand capacity for this test setup, encryption at rest, and PITR consistent with the existing definition. The detailed reference is `terraform/environments/dev/main.tf`; do not apply that entire root merely to obtain these dependencies.

Your local AWS identity also needs scoped access for the operations being exercised: reading the two secrets; Cognito administrative account lifecycle and onboarding checks; audit table/item/index access; SES sends; and EventBridge event submission. SDK authentication and authorization are separate: a successful STS check does not prove these permissions. Local Java processes do not inherit ECS task-role permissions. Have the environment owner provision the appropriate test permissions; no IAM policy was changed in this chat.

## 6. Backend configuration

Replace every `<...>` placeholder. Both files are ignored by Git. They are imported as Java properties: use plain `KEY=value`, without surrounding quotes or shell `export`. Java-properties escaping applies to backslashes and multiline values; use suitable single-line local values.

### 6.1 `services/user-management/.env`

```dotenv
SERVER_PORT=8081
DB_URL=jdbc:postgresql://localhost:5433/user_management
DB_USERNAME=user_management
DB_PASSWORD=<user-db-password>

AWS_REGION=ap-southeast-1
COGNITO_USER_POOL_ID=<pool-id>
COGNITO_ISSUER_URI=https://cognito-idp.ap-southeast-1.amazonaws.com/<pool-id>
COGNITO_HUMAN_CLIENT_ID=<SPA-client-id>
COGNITO_CLIENT_SERVICE_CLIENT_ID=<scrooge-client-service-id>
COGNITO_ACCOUNT_SERVICE_CLIENT_ID=<scrooge-account-service-id>
COGNITO_TRANSACTION_SERVICE_CLIENT_ID=<scrooge-transaction-service-id>
LEGAL_ENTITY_ID=SG-TEST-BANK

AUDIT_TABLE_NAME=<actual-audit-table-name>
VERIFICATION_SECRET_ID=scrooge/local/verification
ROOT_BOOTSTRAP_EMAIL_SECRET_ID=scrooge/local/root-email
NOTIFICATION_SENDER_ADDRESS=<verified-test-sender-email>

IDENTITY_DISPATCHER_ENABLED=true
AUDIT_DISPATCHER_ENABLED=true
NOTIFICATION_DISPATCHER_ENABLED=true
```

The pool issuer is the `cognito-idp` URL, NOT the hosted sign-in domain. All three machine IDs must be distinct and different from the human client ID. Database credentials are local PostgreSQL credentials, not Cognito credentials.

### 6.2 `services/client-management/.env`

```dotenv
SERVER_PORT=8080
DB_NAME=client_management
DB_HOST_PORT=5432
DB_USERNAME=client_management
DB_PASSWORD=<client-db-password>
DB_URL=jdbc:postgresql://localhost:5432/client_management

AWS_REGION=ap-southeast-1
CRM_LEGAL_ENTITY_ID=SG-TEST-BANK
CRM_COGNITO_ISSUER_URI=https://cognito-idp.ap-southeast-1.amazonaws.com/<pool-id>
CRM_COGNITO_JWK_SET_URI=https://cognito-idp.ap-southeast-1.amazonaws.com/<pool-id>/.well-known/jwks.json
CRM_COGNITO_ALLOWED_CLIENT_IDS=<SPA-client-id>
CRM_COGNITO_SCOPE_CLIENTS_READ=client-management/clients.read
CRM_COGNITO_SCOPE_CLIENTS_WRITE=client-management/clients.write
CRM_COGNITO_SCOPE_ACCOUNTS_READ=client-management/accounts.read
CRM_COGNITO_SCOPE_ACCOUNTS_WRITE=client-management/accounts.write

CRM_USER_MANAGEMENT_BASE_URL=http://localhost:8081
CRM_USER_MANAGEMENT_TOKEN_URI=https://<domain-prefix>.auth.ap-southeast-1.amazoncognito.com/oauth2/token
CRM_USER_MANAGEMENT_CLIENT_ID=<scrooge-client-service-id>
CRM_USER_MANAGEMENT_CLIENT_SECRET=<that-same-client-secret>

CRM_CRYPTO_KEY_ID=local-test-key-v1
CRM_CRYPTO_SECRET_KEY=<Base64-encoded-32-byte-key>
CRM_EVENTBRIDGE_BUS_NAME=<actual-test-bus-name>
CRM_SES_REGION=ap-southeast-1
CRM_SES_FROM_ADDRESS=<verified-test-sender-email>
CRM_EMAIL_DISPATCHER_ENABLED=true

# Local simulator identity, separate from the User Management machine identity
CRM_CORE_BANKING_BASE_URL=http://127.0.0.1:8089
CRM_CORE_BANKING_TOKEN_URI=http://127.0.0.1:8089/oauth/token
CRM_CORE_BANKING_CLIENT_ID=demo-client
CRM_CORE_BANKING_CLIENT_SECRET=<chosen-local-simulator-secret>
CRM_CORE_BANKING_PAGE_SIZE=1
CRM_IMPORT_TRIGGER_ENABLED=false
```

The core-banking properties are required configuration even if the first client/account journey does not run imports. Optional settings retain source defaults, including Singapore region/calendar behavior. Do not reuse the User Management machine secret as the simulator secret.

Generate a random encryption key once, locally, then preserve it for this database:

```powershell
$keyBytes = New-Object byte[] 32
$keyGenerator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$keyGenerator.GetBytes($keyBytes)
[Convert]::ToBase64String($keyBytes)
$keyGenerator.Dispose()
```

Copy the result into `CRM_CRYPTO_SECRET_KEY`. Do not regenerate it at every startup: existing encrypted outbox records need their original key.

### 6.3 Reduced setup when deferring delivery tests

To defer actual audit/email resources for initial client/account testing, User Management can use:

```dotenv
AUDIT_TABLE_NAME=not-configured-yet
VERIFICATION_SECRET_ID=not-configured-yet
NOTIFICATION_SENDER_ADDRESS=no-reply@example.invalid
AUDIT_DISPATCHER_ENABLED=false
NOTIFICATION_DISPATCHER_ENABLED=false
IDENTITY_DISPATCHER_ENABLED=true
```

These are configuration placeholders, not working resources. Audit/history and email-change scenarios remain blocked. A REAL Root email secret is still required to bootstrap the first Root. Cognito invitations still need working provider email delivery.

In Client Management, defer email and EventBridge delivery with:

```dotenv
CRM_EMAIL_DISPATCHER_ENABLED=false
CRM_EVENTBRIDGE_BUS_NAME=not-configured-yet
crm.client.business-events.dispatcher-enabled=false
```

The last line is an exact Spring property name; the file is imported as properties. This disables that scheduler even though no corresponding environment placeholder is listed in `application.yml`. Local outboxes can accumulate. User Management audit dispatch can stay off while Client Management submits its audit intents to User Management. Do not mark delivery scenarios passed on that basis.

## 7. Frontend configuration

Set `frontend/public/runtime-config.json`:

```json
{
  "environment": "local-test",
  "apiBaseUrl": "/api",
  "awsRegion": "ap-southeast-1",
  "cognitoUserPoolId": "<pool-id>",
  "cognitoClientId": "<SPA-client-id>",
  "cognitoDomain": "https://<domain-prefix>.auth.ap-southeast-1.amazoncognito.com",
  "cognitoScopes": "openid email client-management/clients.read client-management/clients.write client-management/accounts.read client-management/accounts.write"
}
```

Use the full domain with `https://` and no `/oauth2/token` suffix. Keep all client secrets out of this public file. No frontend `.env` is needed with default routing. If ports differ, use frontend environment settings `USER_MANAGEMENT_URL` and `CLIENT_MANAGEMENT_URL` and align callbacks with the actual browser origin.

### If Cognito returns `invalid_scope`

Receiving a temporary-password invitation proves Cognito user creation and invitation delivery. It does not prove the SPA client's OAuth configuration is correct: user creation and browser authorization are separate operations.

1. Open the SPA client identified by `cognitoClientId`, not a machine client: Cognito / your pool / Applications / App clients / the SPA client / Login pages / Edit.
2. Confirm authorization-code grant and the exact callback URL are configured.
3. Compare every space-separated value in `cognitoScopes` against the SPA client's allowed scopes. Use the six scopes above. Resource-server identifiers and scope names must match exactly.
4. Save any changes. Refresh `http://localhost:5173/sign-in` so the frontend reloads runtime configuration, then begin a NEW sign-in attempt. Retrying the old callback URL does not restart authentication.
5. Complete the temporary-password change, TOTP enrollment, and CRM onboarding when authentication succeeds. Do not bootstrap Root again merely to fix OAuth scopes.

In this session, `profile` was requested but absent from the client's allowed list. The local fix removed it and added the four already-allowed CRM scopes. No Cognito configuration was changed by that fix. Frontend and provider scope comparison passed, but a completed browser login has not yet been verified.

## 8. Start dedicated PostgreSQL databases

Start Docker Desktop. Client Management already has Compose:

```powershell
cd services/client-management
docker compose up -d postgres
docker compose ps postgres
```

Wait for healthy. This starts only the database, not the application container. The Java apps in this guide run on the host, so their JDBC URLs use localhost. Compose automatically reads this directory's `.env`.

User Management now also has a database-only Compose file. From the repository root:

```powershell
cd services/user-management
docker compose up -d postgres
docker compose ps postgres
```

It reads the existing service `.env` and maps only the database variables into PostgreSQL. Keep these values aligned:

```dotenv
DB_NAME=user_management
DB_HOST_PORT=5433
DB_URL=jdbc:postgresql://localhost:5433/user_management
DB_USERNAME=user_management
DB_PASSWORD=<local-user-db-password>
```

The container is named `scrooge-user-postgres`. It stores PostgreSQL 18 data at `/var/lib/postgresql` in the named volume `scrooge-user-postgres-data`. No custom Dockerfile or separate `.env.postgres` is needed. Existing `POSTGRES_*` entries in the service `.env` are not used by this Compose file; use the shared `DB_*` settings instead.

If recovering an existing compatible database volume, set `USER_MANAGEMENT_POSTGRES_VOLUME` to its actual name before creating the container. Do not guess a volume or initialize over an old database. The default named volume was not present when this Compose file was added; creating a new volume does not restore earlier CRM account records. Inspect surviving anonymous volumes separately if data recovery is needed.

Initialization values apply only to a fresh database. Editing the env file does not change an existing database password. Avoid `docker compose down -v` or deleting a data volume when trying to restart.

## 9. Bootstrap Root once

This is a private maintenance command in `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/maintenance/RootBootstrapCommand.java`. It creates the singleton CRM Root, reserves its email, and queues provider identity creation. It is idempotent for an existing Root; it is not a seed/reset command and does not immediately prove Cognito delivery.

Ensure the database, actual Root email secret, AWS session, and configuration are ready. In a NEW PowerShell terminal, from the repository root:

```powershell
cd services/user-management
$env:AWS_PROFILE = "<your-aws-profile>"
$env:SPRING_CONFIG_IMPORT = "optional:file:.env[.properties]"
$env:SPRING_MAIN_WEB_APPLICATION_TYPE = "none"
$env:CRM_MAINTENANCE_COMMAND = "bootstrap-root"
$env:IDENTITY_DISPATCHER_ENABLED = "false"
$env:AUDIT_DISPATCHER_ENABLED = "false"
$env:NOTIFICATION_DISPATCHER_ENABLED = "false"
mvn spring-boot:run
```

Expect `Root bootstrap completed for user ...` and successful process exit. Do not proceed as if this succeeded when Maven reports failure.

Close this terminal after the command. Its temporary non-web and maintenance settings must not be present in the normal API terminal. Do not place them permanently in `.env`. Import configuration through the environment as shown: the bootstrap runner deliberately rejects application command-line arguments.

Root's email cannot currently be supplied directly as `ROOT_BOOTSTRAP_EMAIL=...`; that code change was discussed but never implemented. Putting an email into `ROOT_BOOTSTRAP_EMAIL_SECRET_ID` would make the app look for a secret with that name.

## 10. Run the app in your own terminals

Start the databases first. Each terminal below starts from the repository root. Normal startup applies Flyway migrations automatically to its configured database; confirm these are dedicated test targets.

### Terminal A: User Management

```powershell
cd services/user-management
$env:AWS_PROFILE = "<your-aws-profile>"
$env:SPRING_CONFIG_IMPORT = "optional:file:.env[.properties]"
mvn spring-boot:run
```

Ensure `IDENTITY_DISPATCHER_ENABLED=true` in its `.env`. Without that worker, bootstrap/invitations can queue indefinitely without creating linked Cognito users.

### Terminal B: Client Management

```powershell
cd services/client-management
$env:AWS_PROFILE = "<your-aws-profile>"
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
```

Use `local`, not `local-console`, for real-Cognito acceptance. The normal local profile imports `.env` and preserves actual authentication.

### Terminal C: frontend

On first install, or after lockfile changes:

```powershell
cd frontend
npm ci
npm ci --prefix tools/openapi
npm run dev
```

On subsequent starts, just `cd frontend` and `npm run dev`. Port 5173 is already configured. Do not append a bare positional `5173`: it becomes Vite's root folder. If Vite reports a different port, free 5173 rather than silently using an origin Cognito has not allowed.

Open http://localhost:5173.

### Optional Terminal D: core-banking simulator

Required only when running import/history fixtures, not for the first empty-history client/account journey:

```powershell
cd services/client-management
$env:DEMO_CORE_BANKING_CLIENT_ID = "demo-client"
$env:DEMO_CORE_BANKING_CLIENT_SECRET = "<same-local-simulator-secret-as-client-env>"
python simulator/server.py
```

The simulator does not automatically read Client Management's `.env`. Its fixture UUIDs in `simulator/pages.json` must correspond to actual test clients/accounts before valid transactions can import. Use the approved importer workflow in `docs/TEST-SCENARIOS.md`; the UI does not create transactions. Starting this server alone does not trigger an import or prove imported-history acceptance.

## 11. Finish onboarding and verify the first journey

1. Check User Management at http://localhost:8081/actuator/health/readiness and Client Management at http://localhost:8080/actuator/health/readiness. Health does not prove Cognito/IAM/delivery readiness.
2. Confirm the Root CREATE_USER command settles and its Cognito subject linkage is persisted. Receive the actual invitation email.
3. Use the frontend Sign in flow. Replace the temporary password and enroll authenticator TOTP in the provider flow.
4. After provider sign-in, the CRM automatically checks the linked account, permanent password and active TOTP. The welcome page shows Checking your account while this runs, then opens the permitted workspace. Only a backend-confirmed incomplete setup offers Continue account setup; finish the provider steps and return, or use Check again after correcting the setup. Dependency failures offer Try again. A denied profile alone does not establish pending status, and disabled/unknown accounts remain blocked. Do not mark the database account ACTIVE manually. Recovery uses a fresh PKCE sign-in with prompt=login and requires Cognito managed login.
5. Root should land on Team. Invite Agent A with a controlled test mailbox. Complete the same real onboarding for that Agent.
6. Sign in as Agent A; create a client, record an actual controlled manual review with its non-sensitive reference/findings, approve through that review, and open an account.
7. Sign out and back in to confirm persistence. Tokens are memory-only, so reloading can require sign-in again.
8. Add Agent B, Admin, pending/disposable staff and owned datasets as specified in `services/client-management/docs/TEST-SCENARIOS.md`. No generic seed/reset CLI was implemented in this chat.
9. Run the scenario checklist. Mark unsupported prerequisites BLOCKED rather than claiming a pass. Audit delivery, SES delivery, EventBridge downstream behavior, and imported transaction history require their actual prepared dependencies/evidence.

## 12. Stop and restart

Use Ctrl+C in each Java/Vite/simulator terminal. To stop databases without deleting their data:

```powershell
docker stop scrooge-user-postgres
```

From `services/client-management`:

```powershell
docker compose stop postgres
```

Next session: restore a valid AWS login session, start both database containers, then start the three app terminals. Bootstrap is only for establishing Root, not a required daily startup step.

## 13. Errors encountered in this setup

| Symptom | Cause / resolution |
|---|---|
| Profile `<your-aws-profile>` could not be found | Setting `AWS_PROFILE` only selects a profile; it does not create it. Establish the profile first. |
| `InvalidClientTokenId` | Selected credentials were invalid; changing regions does not repair credentials. |
| `default` already configured with access-key credentials | `aws login` would not overwrite it; use the separate login profile. |
| `signin service module must be on the class path` | Add the Java SDK `signin` module with a supporting BOM; fixed in User Management, pending in Client Management. |
| `localhost:5432 connection refused` | Client database container was stopped after a PostgreSQL 18 mount error; fixed the mount and started it. |
| Password authentication failed | Check actual initialized database credentials, JDBC port/database, and overrides from terminal environment variables. Editing `.env` does not rotate an existing DB password. |
| Frontend HTTP 404 | `vite 5173` served a nonexistent directory; use `npm run dev`. |
| User Management tries port 8080 | Its configuration now explicitly maps `server.port` to `${SERVER_PORT:8081}`. A `.env` imported as Java properties does not apply the special environment-variable name mapping that actual OS environment variables receive. Keep `SERVER_PORT=8081` in User Management's file and restart it. |
| Cognito `invalid_scope` | The observed mismatch was frontend `profile` requested without SPA permission. Use `openid email` plus the four CRM scopes, refresh `/sign-in`, and start a new attempt. Invitation delivery does not prove OAuth configuration. Bare `accounts.read` is not the custom scope configured here. |
| Root/Agent remains pending | Check provider CREATE_USER dispatch, invitation, permanent password, TOTP, subject linkage, and CRM Complete setup. |
| Forbidden after password/MFA setup | A PENDING CRM account is expected until Complete setup succeeds. The updated frontend routes a denied post-login profile to the restricted setup check; begin a fresh sign-in attempt after updating. Other account denials are not evidence of pending status, and a denied completion must remain blocked. |
| Missing secret / access denied | Use a real secret identifier and valid local permissions; the error occurs before bootstrap can finish. |

### If verified TOTP still fails the CRM completion check

The backend requires `AdminGetUser.UserMFASettingList` to contain `SOFTWARE_TOKEN_MFA`. During this test session, successful managed-login TOTP submissions and token issuance were present in CloudTrail, but the admin response omitted that list. Repeating QR enrollment was not the fix: the existing factor needed explicit activation. The exact reason managed login did not persist the active preference was not established.

The permanent application fix is now implemented: Complete setup finalizes the existing factor automatically when needed, then requires a fresh provider read to pass all onboarding checks. Already active factors are left alone. Missing registration remains incomplete; provider/permission errors fail closed. No extra browser scope or machine app client is needed. The existing provider-neutral port has a read-only default for adapters that do not have a separate activation step.

Restart User Management to load the fix, keeping its normal AWS profile and `.env` import settings. The local AWS identity needs `cognito-idp:AdminSetUserMFAPreference` in addition to its existing onboarding read access. Future deployment roles need the same scoped permission; no Terraform or IAM policy was modified by this fix. Do not modify the wider infrastructure without the repository's required review.

For an environment owner using an older application build, after confirming successful enrollment for the correct user, the manual recovery operation is:

```powershell
aws cognito-idp admin-set-user-mfa-preference --profile "<your-aws-profile>" --region ap-southeast-1 `
  --user-pool-id <actual-pool-id> --username <actual-CRM-user-UUID> `
  --software-token-mfa-settings Enabled=true,PreferredMfa=true

aws cognito-idp admin-get-user --profile "<your-aws-profile>" --region ap-southeast-1 `
  --user-pool-id <actual-pool-id> --username <actual-CRM-user-UUID> `
  --query '{Status:UserStatus,Mfa:UserMFASettingList,Preferred:PreferredMfaSetting}'
```

Expect `CONFIRMED`, an MFA list containing `SOFTWARE_TOKEN_MFA`, and that preferred method. The operation activates a registered factor; it is not a substitute for associating/verifying a new authenticator. It does not reset the user's TOTP or mark the CRM database account ACTIVE. Once read-back confirms activation, the user can click Complete setup again; the backend reads provider state on each attempt. No server restart is needed.

Signing in with email is supported: it is an alias of the same stable CRM UUID username. In this session, the pool contained only that Root identity, so email sign-in was not a different-user problem.

This guide does not certify all prerequisites or test scenarios as passed. It distinguishes completed fixes from manual configuration and the remaining Client Management SDK change.
