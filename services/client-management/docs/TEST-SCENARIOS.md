# CRM UI testing scenarios

Updated: 2026-10-15. Scope: the current staff frontend, User Management, and consolidated Client
Management. This is an execution guide, not a record that the manual scenarios have passed.

Use individual staff sign-in and the ordinary product pages. Provisioning, import, reset, fault
injection and infrastructure operations belong to the environment owner or automated suites.

## 1. Start here: fresh real-Cognito UI testing

This run uses a **fresh AWS Cognito test setup in ap-southeast-1**, with the frontend, both backend
services and dedicated PostgreSQL databases running locally. Use real provider sign-in and real
CRM user records throughout the main walkthrough. The isolated/mock UI runner is only a supporting
regression tool in Appendix B; it is not the path for this test session.

Current readiness: the checked-in frontend has empty Cognito pool/client/domain fields. No fresh
AWS resources, linked staff accounts or local service secrets have been provisioned by editing this
guide. Complete the setup gates below before expecting a working sign-in button or an Agent registry.

### 1.1 Fresh-setup sequence

| Step | Action                                                                                                     | Completion evidence                                                                                               |
| ---- | ---------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| 1    | Confirm the AWS account selected by the normal CLI credential chain; use ap-southeast-1.                   | Account identity reviewed; no AWS keys copied into this guide.                                                    |
| 2    | Review and approve the Terraform scope for Cognito and required supporting test dependencies.              | Concrete resource/plan review; existing root's wider infrastructure is understood.                                |
| 3    | Provision the approved plan only after explicit apply approval.                                            | Actual pool/domain/human and machine client IDs, scope mapping, dependency identifiers and securely held secrets. |
| 4    | Configure dedicated local databases and both services from those actual identifiers.                       | Successful startup/migrations; normal authentication and service-to-service authorization.                        |
| 5    | Bootstrap Root through the existing private maintenance command and finish real provider/onboarding setup. | Root resolves through the real `/me` API, then lands on Team.                                                     |
| 6    | As Root invite an Agent through Team; finish invitation, provider setup and CRM onboarding.                | A real active Agent linked to a Cognito subject.                                                                  |
| 7    | Configure/start the frontend and perform the first Agent journey in section 2.8.                           | Create → manual review → approve → open account persists through reauthentication.                                |
| 8    | Add the other test accounts/data needed for the broader scenarios.                                         | Agent B isolation, Admin/Root and delivery/history evidence.                                                      |

You can confirm the selected account without creating resources:

```sh
aws sts get-caller-identity --region ap-southeast-1
```

The region selects the AWS location; the current credentials select the account. There is no
requirement to invent a named profile. Use your normal configured credentials, and review the returned
account before provisioning. This command requires existing AWS CLI access; it does not establish it.

Read-only preflight during this guide revision returned **ExpiredToken** from the normal AWS CLI
credential chain. Renew the existing AWS sign-in/temporary session through its configured sign-in
method, then repeat the command. Keep ap-southeast-1; changing regions does not renew credentials.
Do not paste access keys or session tokens into chat/config examples. No account identity was
validated and no AWS resources were provisioned by that failed check.

### 1.2 Existing Terraform: what must be reviewed first

The current [dev root](../../../terraform/environments/dev/main.tf) already defines a Cognito pool,
a domain and human/machine app clients. It also manages networking, Aurora, ECS and other resources;
applying that whole root is not a Cognito-only setup command.

Read-only inspection found these gaps for the current frontend:

- The human app client sets `allowed_oauth_flows_user_pool_client = false` and only lists direct
  SRP/refresh auth flows. It does not configure the frontend's hosted authorization-code login,
  callback/logout URLs or human API scopes.
- The declared resource server covers User Management machine scopes. The staff Client/Account
  scopes needed by the new frontend require an explicit provider/environment mapping.
- The current outputs include the pool ID and token endpoint, but a complete local configuration
  manifest also needs the public client ID, machine client IDs, domain, scope mapping and separately
  supplied dependency/secret identifiers. Never dump machine client secrets into public outputs.
- A pool does not create CRM Root/Agent records or complete their onboarding. Root bootstrap,
  provider identity command dispatch and test invitations remain required steps.

Explain these existing resources and approve the intended changes before extending/reusing them.
The Terraform root/state boundary for a local-app test setup must be agreed explicitly; this document
does not choose a new root or silently relocate existing resources. Do not use ad-hoc targeted apply
as a substitute for that decision. No Terraform file has been changed by this guide revision.

### 1.3 Provisioning boundaries

- If a suitable test Cognito pool/app client already exists, use its approved configuration. Terraform
  is not run each time someone starts the frontend or tests a workflow.
- If AWS resources must be created or changed, this repository requires Terraform. Agree that work
  separately; this guide does not specify new resources or state boundaries.
- Keep Terraform under `terraform/`. The environment roots are `terraform/environments/dev/` and
  `terraform/environments/prod/`; reusable modules are under `terraform/modules/`.
- Existing infrastructure may be obsolete. Explain and obtain approval before extending or replacing
  it. Do not modify `terraform/bootstrap/` for ordinary test setup.
- `terraform apply` and `terraform destroy` require explicit approval. No infrastructure command is
  needed merely to execute an already configured test session.

## 2. Prepare the real-account environment

The environment owner completes this section before a tester attempts authenticated UI scenarios.
Use a dedicated test environment and test recipients; do not use everyday staff/customer accounts.

### 2.1 Required dependencies

| Component              | Local example                                          | Required readiness                                                                                                                  |
| ---------------------- | ------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------- |
| Frontend               | `http://localhost:5173`                                | Current source/build and runtime configuration.                                                                                     |
| User Management        | `http://localhost:8081`                                | Dedicated PostgreSQL target; valid provider/service configuration; persistent test users and sessions.                              |
| Client Management      | `http://localhost:8080`                                | Dedicated PostgreSQL target; normal `local` service profile; same trusted legal entity and working User Management authorization.   |
| Cognito                | Approved AWS test user pool                            | Public app client, hosted sign-in domain, permitted scopes and registered local callback/logout URLs.                               |
| Machine authentication | Environment-owned configuration                        | Client Management can obtain its own User Management authorization/audit tokens. A human token does not replace a machine identity. |
| Review evidence        | Approved test check/case records                       | Non-sensitive references to actual controlled review exercises, with predetermined matching/failing findings.                       |
| Transactions           | Approved imported fixture manifest                     | Ownership mapped to real Agent records and account/source references. Required only for populated history tests.                    |
| Audit/delivery         | Configured shared audit and test delivery destinations | Required for end-to-end activity, audit visibility and delivery assertions. Outbox persistence alone does not prove delivery.       |

Node.js 22+, Java 25 and Maven are needed for local source startup. Docker is needed when the
approved databases or automated integration dependencies run in containers. Check `mvn -version`
before starting services; it must use Java 25.

Starting a service runs its Flyway migrations, including Client Management V15 for manual reviews.
Confirm the dedicated database targets before startup. User Management and Client Management own
separate schemas/configuration; do not invent a shared password/user database to make login work.

The existing Client Management [local configuration example](../.env.example) is a template, not a
working environment. Its placeholders must be replaced through approved local configuration. User
Management also needs its required environment variables; it does not automatically load Client
Management's `.env`. See both services' `src/main/resources/application.yml` and Client Management's
[local profile](../src/main/resources/application-local.yml) for their actual keys.

### 2.2 Configure the fresh Cognito pool and app clients

Use the approved Terraform implementation for these settings; the table is a review checklist, not
an instruction to create unmanaged console resources.

| Setting                | Required for this test                                                                                                       |
| ---------------------- | ---------------------------------------------------------------------------------------------------------------------------- |
| Region                 | ap-southeast-1, matching both services and frontend runtime configuration.                                                   |
| Pool/domain            | Actual test user pool plus hosted sign-in domain/working hosted login configuration.                                         |
| Human app client       | Public client without a secret; authorization-code grant enabled. The browser already implements S256 PKCE.                  |
| Human callback         | `http://localhost:5173/sign-in/callback` exactly.                                                                            |
| Human sign-out         | `http://localhost:5173/signed-out` exactly.                                                                                  |
| Human scopes           | `openid email profile` plus the approved Client/Account custom scopes below.                                                 |
| Human token revocation | Enabled; both services require the `origin_jti` claim, plus subject/auth_time and the correct access-token client ID.        |
| Machine clients        | Separate confidential client-credentials clients recognized by User Management; no human callback or public frontend secret. |
| Account creation       | Supported CRM bootstrap/invitation plus identity dispatch; no standalone provider-only Agent created to bypass CRM linkage.  |

AWS documents [authorization code with PKCE](https://docs.aws.amazon.com/cognito/latest/developerguide/using-pkce-in-authorization-code.html)
and permits HTTP localhost callbacks in its [authorization endpoint requirements](https://docs.aws.amazon.com/cognito/latest/developerguide/authorization-endpoint.html).
Enable token revocation because it adds the session-family claims the backend expects; see
[AWS token revocation](https://docs.aws.amazon.com/cognito/latest/developerguide/token-revocation.html).
Human code grants and machine client-credentials grants must use distinct clients; see
[AWS OAuth grant settings](https://docs.aws.amazon.com/cognito/latest/developerguide/federation-endpoints-oauth-grants.html).

#### Custom scope mapping: resolve this before requesting tokens

Cognito issues custom scopes as `resource-server-identifier/scope-name`, rather than arbitrary bare
strings. See [AWS resource-server scopes](https://docs.aws.amazon.com/cognito-user-identity-pools/latest/APIReference/API_ResourceServerScopeType.html).
The service's frozen defaults `accounts.read` and `accounts.write` are not that provider format.
Requesting those bare values without reconciling the mapping is not a valid fresh setup.

A concrete Cognito-compatible mapping to review for this test is:

| Authority                | Cognito scope                      | Client Management configuration                                          |
| ------------------------ | ---------------------------------- | ------------------------------------------------------------------------ |
| Client/transaction reads | `client-management/clients.read`   | Existing `CRM_COGNITO_SCOPE_CLIENTS_READ` default.                       |
| Client/review writes     | `client-management/clients.write`  | Existing `CRM_COGNITO_SCOPE_CLIENTS_WRITE` default.                      |
| Account reads            | `client-management/accounts.read`  | Set `CRM_COGNITO_SCOPE_ACCOUNTS_READ=client-management/accounts.read`.   |
| Account writes           | `client-management/accounts.write` | Set `CRM_COGNITO_SCOPE_ACCOUNTS_WRITE=client-management/accounts.write`. |

Under this mapping the `client-management` resource server has scope names `clients.read`,
`clients.write`, `accounts.read` and `accounts.write`. Grant all four to the human test client and
request the same strings from the frontend. The two Account values are explicit environment
mappings supported by existing configuration; they do not rewrite the canonical contract's default
scope names. Record the approved mapping with the run evidence. If a different existing naming
scheme is chosen, keep provider issuance, frontend requests and backend configuration consistent.

The human client must not receive User Management's internal machine permissions. Client Management's
machine client needs `user-management/authorization.check` and the audit read/write scopes required
by its configured adapters. The current User Management config also requires distinct recognized
IDs for its legacy account-service and transaction-service callers. Supply valid distinct IDs for
those configuration slots; do not alias them to the human/client-service client or invent retired
application implementations.

### 2.3 Staff accounts and data manifest

| Account alias      | Role/status                            | Purpose                                                            |
| ------------------ | -------------------------------------- | ------------------------------------------------------------------ |
| Agent A            | Active AGENT                           | Creates and owns the main test clients/accounts.                   |
| Agent B            | Active AGENT                           | Owns separate records and checks isolation from Agent A.           |
| Admin A            | Active ADMIN                           | Invites/manages Agents and reads permitted audit events.           |
| Root A             | Active ROOT_ADMIN                      | Invites Admins and exercises permitted promotion/admin management. |
| Pending Agent      | PENDING                                | Password/authenticator setup and CRM onboarding.                   |
| Disposable Agent   | ACTIVE initially                       | Disable/re-enable, reset, recovery and deletion exercises.         |
| Other-entity Agent | Active, separate approved entity setup | Cross-entity checks when that environment is available.            |

Each alias must map to an actual CRM user and a linked Cognito identity. A provider-only account or
an inserted CRM database row is insufficient. Root must come from the supported bootstrap path.
Keep login credentials, invitation links, MFA material and identity mappings in the approved external
secret/test-data location, not this file or Git.

Operator seed/reset commands under repository `scripts/` have not been implemented. Do not assume
that sample accounts or deterministic business IDs exist, and do not reference imaginary commands.
The environment owner must supply supported provisioning evidence and a sanitized manifest. Record
which clients/accounts belong to each real Agent; use links from those records during isolation
checks rather than hard-coded preset UUIDs.

An Agent can create ordinary new clients/accounts through the UI after sign-in. Transaction records
come from the configured source/import process; the UI cannot manufacture them. No automated reset
or provisioning is authorized by running this checklist.

### 2.4 Frontend/provider configuration

Update the approved local [runtime configuration](../../../frontend/public/runtime-config.json):

| Field               | Set to                                                                             |
| ------------------- | ---------------------------------------------------------------------------------- |
| `environment`       | Test environment label.                                                            |
| `apiBaseUrl`        | `/api` for the local same-origin proxy.                                            |
| `awsRegion`         | Region of the test Cognito pool.                                                   |
| `cognitoUserPoolId` | Actual test pool ID.                                                               |
| `cognitoClientId`   | Public frontend app-client ID; no client secret.                                   |
| `cognitoDomain`     | Actual hosted sign-in domain.                                                      |
| `cognitoScopes`     | Approved provider scopes, including the API authorities the test journeys require. |

For the default frontend origin, the provider app client must allow callback
`http://localhost:5173/sign-in/callback` and logout `http://localhost:5173/signed-out`. Register the
exact chosen origin; `localhost` and `127.0.0.1` are different origins. The frontend uses authorization
code plus PKCE. Both backends must recognize the same intended human app client/issuer.

After Terraform provisioning, replace the angle-bracket identifiers in this example with the
actual non-secret output values. It is a configuration example, not an already provisioned pool:

```json
{
  "environment": "cognito-local-test",
  "apiBaseUrl": "/api",
  "awsRegion": "ap-southeast-1",
  "cognitoUserPoolId": "<actual-pool-id>",
  "cognitoClientId": "<actual-public-human-client-id>",
  "cognitoDomain": "https://<actual-test-domain>.auth.ap-southeast-1.amazoncognito.com",
  "cognitoScopes": "openid email profile client-management/clients.read client-management/clients.write client-management/accounts.read client-management/accounts.write"
}
```

This example uses the reviewed mapping from section 2.2. If it is not provisioned and permitted on
the real app client, stop and resolve the configuration rather than dropping scopes to make login
appear successful. A client-list page also fetches account counts, so missing Account read scope
can surface before you explicitly open an account.

The frontend proxy defaults to User Management on port 8081 and Client Management on port 8080.
If those addresses differ, put `USER_MANAGEMENT_URL` and `CLIENT_MANAGEMENT_URL` in the approved
frontend local environment configuration. Keep secrets out of the public runtime file. See
[frontend setup and routing](../../../frontend/README.md).

#### Backend settings: use the same actual provisioned identities

| Purpose                          | User Management                                                                                  | Client Management                                                                                                           |
| -------------------------------- | ------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------- |
| AWS region                       | `AWS_REGION=ap-southeast-1`                                                                      | `AWS_REGION=ap-southeast-1` where an AWS adapter requires it.                                                               |
| Pool issuer                      | `COGNITO_ISSUER_URI=https://cognito-idp.ap-southeast-1.amazonaws.com/<actual-pool-id>`           | Same value in `CRM_COGNITO_ISSUER_URI`.                                                                                     |
| Pool/JWKS                        | `COGNITO_USER_POOL_ID=<actual-pool-id>`; JWKS is derived by the service.                         | `CRM_COGNITO_JWK_SET_URI=<issuer>/.well-known/jwks.json`.                                                                   |
| Public human client              | `COGNITO_HUMAN_CLIENT_ID=<actual-human-client-id>`                                               | Same client in `CRM_COGNITO_ALLOWED_CLIENT_IDS`.                                                                            |
| Client Management machine caller | `COGNITO_CLIENT_SERVICE_CLIENT_ID=<actual-client-service-machine-id>`                            | Same ID in `CRM_USER_MANAGEMENT_CLIENT_ID`; secret from the approved external store in `CRM_USER_MANAGEMENT_CLIENT_SECRET`. |
| Other recognized callers         | Distinct actual `COGNITO_ACCOUNT_SERVICE_CLIENT_ID` and `COGNITO_TRANSACTION_SERVICE_CLIENT_ID`. | Do not substitute one of these for the client-service identity.                                                             |
| Machine token endpoint           | Issuer validates all recognized callers.                                                         | `CRM_USER_MANAGEMENT_TOKEN_URI=https://<actual-domain>.auth.ap-southeast-1.amazoncognito.com/oauth2/token`.                 |
| Local User Management origin     | Service listens on 8081.                                                                         | `CRM_USER_MANAGEMENT_BASE_URL=http://localhost:8081`.                                                                       |
| Trusted entity                   | `LEGAL_ENTITY_ID=<approved-test-entity>`                                                         | Same value in `CRM_LEGAL_ENTITY_ID`.                                                                                        |
| PostgreSQL                       | Dedicated target via `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`.                                     | Its approved target via the same key names in this service's separate environment.                                          |
| Account scopes                   | No human Account scope override in this service.                                                 | The Account read/write mappings from section 2.2.                                                                           |

Pool IDs/client IDs are configuration; client secrets/passwords/crypto keys are not public runtime
configuration. Use separate service terminals/environments so one service's DB credentials or
`SERVER_PORT` do not accidentally override the other's.

Additional required configuration is still present in both services. In particular, User Management
needs its audit table, verification secret ID, notification sender and bootstrap email secret ID,
plus AWS SDK access for the operations actually exercised. The bootstrap email secret contains the
approved Root test recipient; it is not an application password. Client Management requires its
payload-encryption key and complete core-banking/OAuth property values even if import is not part of
the first journey. Use the service configuration sources and approved test dependency settings;
blank placeholders are not a working backend.

For this fresh setup, the Terraform/dependency review must account for the existing DynamoDB shared
audit schema/indexes, required Secrets Manager records, provider identity permissions and approved
test notification destinations. Local Java services do not inherit ECS task-role permissions.
Give the local AWS credential chain only the reviewed test permissions it needs. Do not apply the
entire dev stack merely to obtain a pool ID.

### 2.5 Start the configured services and frontend

These commands assume the approved databases are already running and the environment owner has
supplied each service's required configuration. They do not create Cognito users, bootstrap Root or
provision infrastructure. Run each block in a separate terminal, starting from the repository root.

User Management:

```sh
cd services/user-management
SERVER_PORT=8081 mvn --batch-mode --no-transfer-progress spring-boot:run
```

Client Management:

```sh
cd services/client-management
mvn --batch-mode --no-transfer-progress spring-boot:run -Dspring-boot.run.profiles=local
```

Client Management's approved local configuration should set `SERVER_PORT=8080`. Do not use
`local-console` for real-account acceptance: it replaces real authentication/dependencies with
local support adapters.

Frontend:

```sh
cd frontend
npm ci
npm ci --prefix tools/openapi
npm run dev -- --port 5173 --strictPort
```

Open `http://localhost:5173`. If dependencies are already installed at the locked versions, the two
`npm ci` steps are only needed when installing/updating the checkout. Starting local services can
also start configured background workers; the environment owner must define which test deliveries
and importer schedules are enabled before the test session.

### 2.6 Fresh database: bootstrap Root, then invite the first Agent

No staff account exists in a fresh database. Use the existing
[Root bootstrap command](../../user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/maintenance/RootBootstrapCommand.java)
with the same approved User Management DB/provider/dependency configuration. The bootstrap requires
`ROOT_BOOTSTRAP_EMAIL_SECRET_ID` and access to that actual secret. It creates the singleton CRM Root,
reserves its email, queues provider creation and records audit intent; it does not immediately prove
that Cognito created the identity or delivered an invitation.

After confirming the dedicated target, run once from `services/user-management/`:

```sh
SPRING_MAIN_WEB_APPLICATION_TYPE=none CRM_MAINTENANCE_COMMAND=bootstrap-root IDENTITY_DISPATCHER_ENABLED=false mvn --batch-mode --no-transfer-progress spring-boot:run
```

This is an explicit operator operation that changes the configured test database. The command is
idempotent for an existing Root and exits after its maintenance operation. Do not supply the Root
email or a password as command arguments. Do not leave `CRM_MAINTENANCE_COMMAND` or the non-web
application setting in the regular API terminal.

Then start the normal User Management API with `IDENTITY_DISPATCHER_ENABLED=true` in its approved
test environment, so the queued CREATE_USER command can actually reach Cognito and persist the
provider subject linkage. Other notification/audit workers are enabled only for their prepared test
destinations. Keep the creation command's settlement, invitation receipt and subject linkage as
separate readiness checks. If identity dispatch is left off, Root/Agent invitations can remain queued
forever even when the HTTP/API step succeeded.

Use the actual Root invitation, finish the provider's temporary-password change and authenticator
setup, then return to the CRM. **Welcome to Scrooge CRM** automatically checks and activates the
account before opening its permitted workspace. Only a backend-confirmed incomplete setup offers
**Continue account setup**; outages offer **Try again**, and denied accounts remain blocked. The onboarding service
requires a permanent password and active TOTP. The current Terraform pool has OPTIONAL MFA; the
reviewed provisioning/setup must ensure the real hosted journey can establish TOTP before attempting
CRM activation. Do not mark Root ACTIVE by editing database rows.

Once Root reaches **Team**, choose **Invite staff**, invite an Agent using an approved test mailbox,
and complete the same actual provider/CRM onboarding for that Agent. Root cannot create clients or
perform Agent banking work. Sign out and sign in as the newly active Agent for the first product
journey. Add Admin/Agent B and disposable accounts afterward as needed.

### 2.7 Readiness check before business testing

- [ ] ENV-01: Both services start successfully against the approved dedicated databases and complete
      migrations. Record service/profile/version and database target labels without credentials.
- [ ] ENV-02: Sign-in reaches the real provider, returns to the callback, and loads the real `/me`
      profile. The account's CRM role/status is the expected one.
- [ ] ENV-03: Agent A can load the owned-client registry through the normal public API and live User
      Management authorization path. A successful `/me` alone does not prove Client Management access.
- [ ] ENV-04: Agent B has a separate identity/owned dataset. Admin and Root are ready for their own
      scenarios. Pending/disposable accounts have the prerequisites required by their specific cases.
- [ ] ENV-05: Review check references, transaction fixtures and delivery dependencies needed for this
      run have been identified. Mark only the dependent scenarios blocked if one is unavailable.

### 2.8 First real-Cognito UI walkthrough

Start with one active Agent created through section 2.6. A fully populated transaction fixture set
is not required to prove the first client/review/account journey.

1. Open `http://localhost:5173/app/clients` in a browser profile without an app session. Expect the
   sign-in page, then choose **Continue to sign in**. Complete the actual Cognito login/MFA flow.
2. Confirm the callback loads the Agent's real CRM profile and opens **Clients**. If it fails, use
   section 2.9; do not switch to a mock or preset to continue this real-account run.
3. Choose **Create Client** and use the valid synthetic client data from section 5, with the approved
   test mailbox and a unique phone. Choose **Create client**. Expect INACTIVE/UNVERIFIED state.
4. Confirm account opening is blocked. Choose **Review verification** and perform the controlled
   test identity check; enter its actual test check reference and the explicit matching findings.
   Select **Passed**, attest and choose **Submit review and approve**.
5. Confirm APPROVED/ACTIVE state and **View findings and history** shows the server-stored reviewer,
   time/reference and current reviewed profile. Cognito authenticated the reviewer; it did not verify
   the customer's identity. The manual attestation is the review evidence.
6. Choose **Open New Account**, complete the valid form from ACC-01 and choose **Open account**.
   Confirm the account appears under **Accounts & Depository**. Opening does not create a transaction.
7. Go to **Security → Sign out**, sign in again through Cognito and reopen the client/account from
   ordinary links. Confirm they persisted and still belong to this Agent.
8. Edit the client's address and save. Confirm approval is invalidated, old review findings become
   historical and another account opening requires a fresh review/check reference.

Record each observed result against AUTH-02, CLI-01, VER-01/03/04/09 and ACC-01. This is an execution
order, not pre-filled PASS evidence. Audit delivery/email arrival remain separately configured tests;
saved review/client state alone does not establish those effects.

### 2.9 Troubleshoot the first real sign-in

| Symptom                                  | Check before continuing                                                                                                                                                      |
| ---------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Sign-in is unavailable                   | Actual pool/client/domain values must replace the empty frontend runtime fields; reload after configuration.                                                                 |
| Cognito reports an invalid scope         | Resource-server scopes exist, are permitted on the human app client, use the full identifier/name format and exactly match the frontend request.                             |
| Redirect/callback mismatch               | Exact registered localhost origin, port and callback; no localhost/127.0.0.1 substitution.                                                                                   |
| Token exchange rejects the client/grant  | Public human client has no secret, hosted authorization-code grant is enabled and the app completes its own PKCE transaction. Do not replay an old callback.                 |
| `/me` is denied after provider login     | Both services accept the intended issuer/human client and session claims; the provider subject is linked to a CRM user with a permitted status.                              |
| Root/Agent stays pending                 | Provider CREATE_USER command actually settled, temporary password was replaced, TOTP is active and CRM Complete setup succeeded.                                             |
| `/me` works but client reads/writes fail | Signed-in role is AGENT; requested client scopes match the service; client-service machine authentication and live authorization work; trusted entity/ownership match.       |
| Registry account counts/opening fail     | Apply the approved Account scope mapping to both token request and Client Management config; do not rely on bare accounts.read/accounts.write values.                        |
| Audit/history delivery is unavailable    | Distinguish persisted local review history from shared audit; verify the actual DynamoDB/worker/machine-auth configuration for the relevant assertion.                       |
| Service fails before any sign-in         | Check Java version, every required environment property, dedicated DB access, migrations and AWS SDK/dependency configuration. A pool ID alone does not configure a service. |

When investigating a token, inspect only locally through the approved tools. Do not paste token
contents into chat, external decoder sites, screenshots or this guide. Record safe status/code and
correlation metadata instead.

## 3. Execute and record results

Use **PASS**, **FAIL**, **BLOCKED**, or **NOT RUN** per scenario. All checkboxes below start unexecuted.
A mock result cannot be substituted for real-account evidence. A UI toast alone cannot prove a
committed database/outbox record, delivered email or shared-audit event.

Record this run header before testing:

| Field                  | Record                                                                                |
| ---------------------- | ------------------------------------------------------------------------------------- |
| Run ID/date/tester     | Your run label, date/time and tester.                                                 |
| Source/build           | Commit plus dirty-worktree state; frontend artifact hash when testing a build.        |
| Environment            | Local-real-Cognito or deployed environment, origin and backend profile labels.        |
| Dependencies           | Provider pool/client aliases, service versions, database labels and dataset revision. |
| Account aliases        | Roles/statuses used; link to externally held mappings.                                |
| Delivery configuration | Which workers/test destinations are enabled and which assertions are blocked.         |

For each result, record scenario ID, account alias, product steps, expected/observed result and a
sanitized screenshot or evidence reference. Capture a safe correlation ID when investigating an
error. Keep tokens, passwords, MFA values, full OAuth callback URLs, private payloads and unsanitized
network exports out of screenshots/reports/Git.

Use separate browser profiles for different staff identities. To exercise concurrent sessions or
stale forms, use independently authenticated browser profiles: signing in/out in another tab of the
same browser profile may intentionally clear that tab's session state.

Current tokens are memory-only. A hard reload/new tab can require sign-in again; verify saved data
after reauthentication. Do not confuse session recovery with record persistence, or claim that this
meets any separate seamless-refresh acceptance requirement without demonstrating it.

## 4. Sign-in, roles and sessions

- [done] AUTH-01 — Anonymous access. Open a protected client/team URL while signed out. Expect sign-in
  without protected content. Sign-in has no account picker or role selector. There is no public
  Root creation or self-registration action.
- [done] AUTH-02 — Real Agent login. Choose **Continue to sign in**, complete the provider's
  password/MFA steps, and return to the app as Agent A. Expect **Clients**, **My profile**, **Security**.
  Direct protected links should return to an authorized destination after sign-in.
- [done] AUTH-03 — Administrator login. Sign in as Admin A, then Root A in a separate session. Each lands
  on **Team** and sees **Team**, **Audit log**, **My profile**, **Security**. Neither receives Agent
  banking permissions simply by being an administrator.
- [done] AUTH-04 — Role boundaries. As an Agent, try a previously saved Team/Audit link; as Admin/Root,
  try a saved Client link. Expect an access-denied/authorized redirect state and no protected data.
  Server authorization must also hold; hiding a navigation item is insufficient evidence.
- [done] AUTH-05 — Cancelled/failed provider login. Cancel provider sign-in or use invalid credentials.
  Expect recoverable sign-in failure, with no authenticated CRM content. Malformed/replayed callback
  and token-validation boundaries are covered separately in automation.
- [done] AUTH-06 — Pending onboarding. Sign in as Pending Agent after the configured invitation flow.
  Expect **Welcome to Scrooge CRM** with **Checking your account…** while the backend checks setup.
  Completed password/authenticator setup activates automatically and opens the permitted workspace.
  Only confirmed incomplete setup offers **Continue account setup** and **Check again**. Provider
  outages offer **Try again**; disabled/unknown accounts show an administrator message without setup
  recovery. Pending status must not grant business access before activation.
- [done] AUTH-07 — Sign-out. From **Security**, choose **Sign out**, then revisit a protected link/use
  browser Back. Expect sign-in and no cached protected content. Repeat with another tab open and
  confirm that previous identity data is cleared there too.
- [done] AUTH-08 — Session/account rejection. Using the environment owner's controlled session expiry or
  TEAM-03 disable exercise, make the next protected request. Expect denied access and recovery UI,
  without a successful mutation or an old role reappearing. Exact timeout boundaries use automation.
- [looks good] AUTH-09 — Reload and persistence. Save a record, hard reload, and sign in again if required by
  the memory-only session. The saved record must still exist. Do not expect unsaved forms to return.
- [done] AUTH-10 — Missing provider configuration. In the separate unconfigured frontend mode, expect
  an unavailable sign-in explanation, never a fallback identity. This is not a real-account pass.

## 5. Agent: create, browse and edit clients

Use synthetic client details and an approved test mailbox/domain. For every successful create,
choose a unique valid email AND phone number. Do not send client notifications to arbitrary people.

Example form values: First name `Ada`, Last name `Tester`, Date of birth `1990-01-15`, Gender
`Female`, Address `10 Marina Boulevard`, City `Singapore`, Postal code `018983`; State/Country remain
Singapore. The test-data owner supplies the email/phone and a matching controlled review record.

- [done] CLI-01 — Create. As Agent A, choose **Clients → Create Client**, fill valid fields and choose
  **Create client**. Expect the new detail page, INACTIVE/UNVERIFIED state and **Review verification**.
  Return to the registry and sign in again to confirm the saved client remains assigned to Agent A.
- [done] CLI-02 — Required/invalid fields. Change one field at a time: blank first name, one-letter name,
  malformed email, too-short phone, invalid postal code or disallowed age. Submit; expect a clear
  field error and no new client. Restore the valid value between cases. Backend rejection of values
  blocked by the form is an automated/API check, not a reason to add raw JSON controls to the UI.
- [done] CLI-03 — Duplicate contacts. Reuse an existing same-entity email while keeping phone unique;
  repeat with duplicate phone and a unique email. Expect a conflict/field explanation and no duplicate
  record. Contact normalization and concurrent uniqueness races are service checks.
- [done] CLI-04 — Registry. Use **Search clients** with known name/email/phone and a non-match; clear
  between searches. Exercise **All**, **Active**, **Inactive**, available pagination and empty states.
  Open rows through **Verify / View**, **View Detail**, or the client name.
- [done] CLI-05 — Export. Choose **Export Page** with populated results. Expect the visible page's rows,
  without another Agent's records. This action is not an export of every server page.
- [done] CLI-06 — Profile details. Open **Profile Details**. Confirm that saved values and verification
  state match the created client. Navigate back using ordinary links without typing a record ID.
- [done] CLI-07 — Ownership isolation. In a separate profile sign in as Agent B. Agent A's client must
  be absent from B's registry/search. Open A's saved client/account/transaction links; expect
  unavailable/denied data, including mutations, without revealing A's profile.
- [done] CLI-08 — Edit. Choose **Edit Details**, change Address, and choose **Save changes**. Expect the
  new value to persist. A real change to an approved profile clears approval and returns it to
  INACTIVE/UNVERIFIED; the next account opening requires a fresh review. See known copy gaps below.
- [done] CLI-09 — Stale edit. Independently sign in as the same owning Agent in two browser profiles and
  open the same edit form before either save. Save a different address in A, then submit B's old
  form. Expect a conflict instead of silent overwrite. Use **Discard mine, load latest** or explicitly
  **Keep my edits on v…**, review the values, and save again. If background refresh prevents the race,
  record that limitation and use the deterministic service test for the stale-version assertion.
- [done] CLI-10 — Unsaved work. Edit a value, cancel/navigate away, then reopen the profile. The unsaved
  value must not have been saved or restored from persistent browser storage.

## 6. Agent: manual identity review and evidence history

Use the [manual verification procedure](manual-verification.md). The Agent must actually perform the
controlled review exercise. A check reference points to that exercise/record; copying name/DOB out
of the CRM into another form is not evidence. There is no image upload or external verification
provider integration in this workflow.

- [done] VER-01 — Initially blocked account opening. Open a new unverified client. Expect **Review
  required** and no eligible account opening. A saved direct account-opening link must also explain
  that the client needs approval; it must not create an account.
- [done] VER-02 — Explicit form. Choose **Review verification**. Confirm client/DOB/profile version,
  initially unchecked findings/attestation, and disabled submission until the required inputs are
  valid. Select **In-person identity check** or **Existing completed review record** as applicable.
- [done] VER-03 — Passing review. Enter the real test check's non-sensitive **Evidence reference**.
  Confirm **I reviewed the identity evidence**, **The name matches this profile**, and **The date of
  birth matches this profile** only after performing the check. Choose **Passed** and confirm
  **I confirm these findings accurately reflect the review I performed.** Choose **Submit review and
  approve**. Expect persisted APPROVED/ACTIVE state and enabled **Open New Account**.
- [done] VER-04 — Read findings. Expand **View findings and history**. Confirm the persisted reference,
  method, reviewer, time, reviewed version, findings and the explicit Passed/Failed result. Approval
  itself increments the persistence version; the passing review should still show **Current profile**,
  not incorrectly become historical.
- [done] VER-05 — Failing review. Use a separate unapproved client with a failing controlled check.
  Leave the failed finding unchecked, select **Failed**, choose **Identity details do not match**,
  **Insufficient evidence**, or **Review incomplete**, and attest. Choose **Record failed review**.
  Expect the failed review in history, no approval/activation and blocked account opening.
- [done] VER-06 — Invalid/inconsistent input. Try missing method/reference, a reference containing a URL,
  a passing result with an unchecked finding, missing attestation, and a failed result without a
  failure reason. Submission must remain blocked or fail validation, without approval.
- [done] VER-07 — Corrected findings. Perform a corrected review for the same still-unapproved profile
  and check reference after VER-05. A valid passing review creates a new history item and approves
  the client; the previous failed review remains immutable.
- [done] VER-08 — Stale review. Open a review, then save a profile change in an independently signed-in
  browser profile before submitting. Expect a stale-version conflict. Choose **Reload latest
  profile**: all findings/attestation and the reference are cleared. Perform a fresh check with a new
  reference before submitting. If manual timing is not reproducible, use the concurrency tests.
- [done] VER-09 — Review invalidation. Edit an approved client's profile. Confirm approval/account
  eligibility is cleared and the previous review is labelled historical. Reusing that old check
  reference for the new profile version must conflict. A new check/reference can approve it again.
- [done] VER-10 — Reference binding. Attempt to use the same method/reference for another owned client
  in the same entity. Expect a conflict and no approval of the second client. Do not test this with
  genuine document identifiers or another person's real evidence.
- [done] VER-11 — Uncertain retry. Use the controlled browser/service fault harness to lose a successful
  response. The open dialog retains its findings and retries the same logical submission safely.
  Confirm one review/approval/audit/notification intent. Merely disabling network before sending is
  not proof of a lost committed response. Exact key/payload and rollback assertions are automated.
- [done] VER-12 — Old receipt after an edit. Use the controlled replay test: approval commits, response
  is lost, profile is edited, then the original request is retried. Expect the original receipt while
  current client state remains unapproved. The UI must refetch state, not restore approval from the
  historical receipt. The isolated browser test proves rendering only; use PostgreSQL for persistence.
- [done] VER-13 — Legacy approved record. If supplied, open a previously approved client without a manual
  receipt. The UI must not invent manual findings; it explains that no manual review receipt exists.
  Existing approval remains until a real profile edit invalidates it. Omit this case if no approved
  legacy fixture is supplied and record the prerequisite as BLOCKED.
- [done] VER-14 — Ownership and retirement. Agent B cannot view or submit Agent A's reviews. The ordinary
  UI contains no simulation marker/evidence-copy or separate approval action. Automation additionally
  verifies that the retired synthetic-evidence and standalone approval API routes cannot approve.

## 7. Agent: accounts and transactions

- [done] ACC-01 — Open an account. From an ACTIVE/APPROVED client choose **Open New Account**. Select
  **Account type** `Savings`, **Account status** `Active`, today's **Opening date**, **Initial deposit
  (SGD)** `100`, and **Branch ID** `SG-CBD-01`. Currency is SGD. Choose **Open account**; expect the
  saved account detail and its row under the client's **Accounts & Depository** tab.
- [done] ACC-02 — Opening semantics. Confirm opening records account information only. The initial
  deposit does not move funds, create a bank transaction or establish a live balance.
- [done] ACC-03 — Invalid opening. Try invalid deposit precision/value, branch characters, date and
  missing required choices one at a time. Expect a clear error and no account. Verify exact decimal,
  backend-only bounds and malformed wire input through the automated tests as well.
- [done] ACC-04 — Stale eligibility/retry. In the controlled setup, invalidate client approval after the
  opening form loads or lose the opening response. Expect no unauthorized opening; the UI offers
  **Reload client state** or **Retry opening** where applicable. The same logical retry must not
  produce a second account. Deterministic reservation/idempotency races are automated.
- [done] ACC-05 — Details. Open the account via its **Manage** action. Confirm type/status, opening date,
  initial deposit, branch, currency and client link. There is no account edit or money-movement action.
- [done] TXN-01 — Read imported history. Using an owner-mapped imported fixture, open **Transactions** on
  both client and account detail. Confirm account history is the account subset of the client's
  history and both navigate through **View** to consistent read-only transaction detail.
- [done] TXN-02 — Filter/page/sort. Exercise **Status**, **Type**, **From**, **To**, **Page size**,
  **Newest/Oldest**, pagination and empty results. The optional **Transaction ID** filter is available;
  an ordinary journey can open a row without manually entering an ID. Check date-boundary and exact
  sort tie-break behavior in service automation.
- [done] TXN-03 — Read-only/ownership. Confirm no transaction create/edit/delete actions. Agent B cannot
  read A's transaction through a saved direct link. Cross-client/account/entity mismatches must not
  reveal a transaction; exact API combinations are automated.
- [done] TXN-04 — Missing data. If no source-linked fixture/import exists, mark populated-history tests
  BLOCKED. An empty page is not proof that import, transaction relationships or ownership work.
- [done] ACC-06 — Cancel deletion. Choose **Delete account**, then **Keep account**. The account stays.
- [done] ACC-07 — Delete account and preserve history. Use a disposable fixture approved for deletion,
  including one with transaction history if supplied. Confirm **Delete account**, then re-open its
  old link/registry context: the active account record is unavailable. Soft deletion must preserve
  authorized transaction history under the client and underlying immutable references. The service
  supports historical transactions surviving deletion; do not treat contrary UI copy as the rule.
- [done] ACC-08 — Client governance. Before deleting a client, verify account/reservation blockers through
  the supported UI and service tests. On an eligible active client with no remaining account blockers,
  choose **Delete Client Record**. **Keep client** cancels; **Delete client** soft-deletes the record.
  It disappears from normal views and old links cannot read/edit it. Audit history is retained.

## 8. Admin and Root: staff management

Use only the designated disposable accounts. Select **Team → Manage** for a target; do not enter a
staff UUID or call a private endpoint as part of the ordinary journey. Commands may be accepted
asynchronously: an accepted command is not proof of email delivery, provider completion or activation.

- [done] TEAM-01 — Directory and invitation roles. Admin A can invite an Agent. Root A can invite an
  Agent or Admin. In **Invite staff**, fill name/email and permitted **Role**, then **Send invitation**.
  Root is never offered. **Filter this page** applies only to the loaded page, not the entire server
  directory; exercise pagination separately.
- [done] TEAM-02 — Invitation/onboarding. Confirm invitation acceptance and PENDING state. Use the test
  recipient's actual invitation/provider flow, finish setup and AUTH-06, then confirm the account
  becomes active. **Resend invitation** does not itself activate the account or prove delivery.
- [done] TEAM-03 — Disable and sessions. With Disposable Agent signed in separately, Admin A chooses
  **Disable account** and confirms. On the Agent's next protected request expect denied access and
  no business mutation. Re-open Team to confirm persisted disabled status.
- [done] TEAM-04 — Re-enable. Choose **Re-enable account** for that account. The same identity may sign
  in freshly, but previously invalidated sessions must not become valid again.
- [done] TEAM-05 — Permission boundaries. Admin cannot administer an Admin/Root or create an Admin.
  Root can administer permitted Agent/Admin targets but not itself/another Root through these
  management actions. Self-name changes use **My profile**. Check unauthorized direct links/actions
  and the corresponding backend policy, not just button visibility.
- [done] TEAM-06 — Staff name. Choose **Edit name**, update first/last name and **Save name**. Confirm
  persistence and permitted target rules; this does not edit role, status or email.
- [done] TEAM-07 — Password reset. On a permitted disposable target choose **Send password reset**,
  then confirm **Send reset code**. Share the reset-page link shown in the confirmation with the
  recipient. The recipient opens `/reset-password`, or chooses **Enter reset code** on the app sign-in
  page, enters their account email, actual emailed code and new password, and chooses **Set new password**.
  This needs neither the old password nor a signed-in session and does not request another code.
  After success, use **Go to sign in** and sign in with the new password and existing authenticator.
  Verify earlier sessions are rejected. Record provider/delivery failures separately from command acceptance.
- [done] TEAM-08 — MFA recovery. Choose **Start MFA recovery** on a permitted disposable account. Confirm
  **I have verified this person’s identity and authorize authenticator recovery**, then **Start recovery**.
  Save the automatically generated **Recovery reference** and match it to the audit event.
  The Agent should see **Confirming your authenticator** while the backend checks recovery automatically.
  After provider setup, verified recovery completes without a manual completion click. Sign in freshly
  once more and confirm access. If the backend requires a newer sign-in, choose **Continue to sign in**.
  Only confirmed unverified authenticator setup should offer **Continue authenticator setup**.
  A pending reset asks the Agent to wait; a provider outage offers **Check again**, not repeated setup.
  Pending provider resets or unverified authenticators must not complete recovery or grant client access.
  Missing real identity verification/provider prerequisites mean BLOCKED. The reference tracks recovery; it is not a sign-in code.
- [looks good] TEAM-09 — Email change. As Admin/Root, choose **Change email**, enter a new approved
  test email and **Send code**. Share the `/email-change` link shown in the confirmation with the Agent.
  The Agent signs in using their current account and opens that link or **My profile → Confirm new email**.
  Enter the actual 8-digit code delivered to the new inbox and choose **Verify new email**. The Agent
  never enters a user ID or request ID; the administrator must not redeem the Agent’s code.
  Verification ends the Agent’s sessions and queues provider activation. After processing, confirm the new
  Team/profile address, fresh sign-in, old-session invalidation and duplicate-email rejection.
  Email delivery and accepted verification are not proof that the provider finished the change.
- [done] TEAM-10 — Root promotion. As Root, open an eligible ACTIVE Agent, choose **Start promotion → Start
  transition**, and confirm the role stays Agent while the handover is open. Reloading the page must restore the
  same transition reference from the server, and Client Management must block new client assignments while
  reporting the remaining assignment count. A transition with remaining assignments stays BLOCKED; choose
  **Transfer remaining clients**, pick another ACTIVE Agent (the promoted Agent and non-active users must not be
  offered), and confirm that every remaining client moves in one go. The card must show READY with zero
  remaining, then **Complete handover**, verifying the role becomes Admin, administrator pages appear and
  Agent-only client access is denied. On a disposable Agent, **Cancel transition** must leave the role Agent and
  release the assignment block. A failed or unavailable handover service must preserve the saved progress for a
  retry, and a blocked handover must never grant Admin.
- [done] TEAM-11 — Staff deletion. For a disposable permitted target choose **Delete account** and
  confirm. Expect terminal deletion, ended sessions and no re-enable path. This staff operation is
  separate from deleting a customer's bank-account record. Provider effects require their own evidence.

## 9. All staff: profile, security and audit

- [done] SELF-01 — My profile. Open **My profile**, edit first/last name and **Save name**. Re-read after
  sign-in and confirm persistence. Email, role and status remain display fields, not self-assigned
  privileges. Invalid/blank names must fail clearly.
- [done] SELF-02 — Password change. Use the permitted **Security → Change password** flow with fresh
  provider authentication when required. Enter a provider-valid new test password. Confirm the
  required session termination/fresh sign-in and that earlier sessions cannot act. Do not infer
  success merely from closing the dialog.
- [done] SELF-03 — Interrupted password-change recovery. If an uncertain password change leaves a
  pending operation, sign in through the provider and expect the dedicated recovery page instead
  of protected content. Use **Sign in again first** if newer authentication is required, then
  **Finish credential transition**. Expect a return to sign-in and earlier CRM sessions to be
  rejected. The Security page must not offer a permanent **Complete transition** action.
- [done] SELF-04 — Forgotten password. From sign-in choose **Forgot your password?**, enter the test
  email and **Send reset code**. Follow **Enter reset code**, supply the actual code/new password
  and **Set new password**. Confirm fresh sign-in and session revocation. Unknown-user behavior
  must not disclose whether an account exists. Delivery prerequisites apply.
- [ ] AUD-01 — Client activity. As owning Agent, open a client → **Activity** after create, edit,
      review and deletion where accessible. Expect authorized sanitized events once shared-audit delivery
      completes. Observe action, actor, outcome, time and safe correlation references. An empty local
      outbox-driven view is not proof of shared delivery; mark that assertion blocked if unconfigured.
- [done] AUD-02 — Audit directory. As Admin/Root, open **Audit log**, page through available events and
  choose **Detail** for event detail. Confirm sanitized action/outcome, references, time and entity.
  There are no audit edit/delete controls. Agents cannot open this administrator directory.
- [ ] AUD-03 — Delivery/provenance. In the enabled test environment, connect a business action to its
      eventual shared-audit event and, where required, the test recipient's notification. Record timing
      and correlation evidence. Separate durable outbox intent, asynchronous delivery and UI display.

## 10. Usability and error scenarios

- [done] UX-01 — Keyboard/modal behavior. Reach navigation, fields and actions with the keyboard. Check
  visible focus, labels, error association, dialog focus containment, Escape/cancel and focus return.
  A long verification form must scroll while its action buttons remain reachable/visible.
- [looks good] UX-02 — Narrow screen. Test around 390px wide and a desktop viewport. Tables/cards, dialogs,
  validation and primary actions remain usable without losing content to horizontal overflow.
- [looks good (for root dashboard)] UX-03 — Pending/double action. Under controlled latency, repeated clicks cannot start duplicate
  submissions. A pending action is visible; failures retain useful user input where appropriate.
- [looks good] UX-04 — Dependency outage. In the approved fault environment, make User Management/service
  dependencies unavailable. Expect an honest unavailable/error state, no fallback identity and no
  false success. After restoration use the supported retry/sign-in flow. Do not alter shared services
  simply to manufacture an outage during ordinary UI testing.
- [looks good] UX-05 — Data/storage boundary. Sign out/change identity and verify previous private content is
  cleared. Tokens, private responses and unsaved review/client forms must not be restored from
  localStorage. Short-lived provider transaction state in sessionStorage is distinct from a session.
- [ ] UX-06 — Removed tools. No staff navigation or reachable product page exposes a validation
      workspace, identity-preset selector, browser seed/reset tools, raw operation explorer or HTTP
      inspector. Old saved test-page links must not reveal those tools. The invitation's permitted-role
      selector is legitimate staff administration, not a way to change the current user's identity.

### Known copy gaps to record as defects

Source inspection found wording that can contradict the current service contract:

| Screen                            | Current mismatch                                | Expected behavior to test                                                                            |
| --------------------------------- | ----------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| Client edit description           | Says edits keep verification status.            | A real profile change invalidates approval; a normalized no-op is handled separately by the service. |
| Account deletion description      | Says transaction references prevent deletion.   | Account soft deletion preserves historical transactions and their authorized references.             |
| Empty client activity description | Mentions simulated local shared-audit delivery. | Real-account acceptance needs actual configured shared-audit delivery.                               |

These are known UI-copy issues, not alternative acceptance rules. This documentation update does
not change application behavior. Record a failure for contradictory copy even if backend behavior is
correct, and do not mark related usability/release gates complete until the issue is resolved.

## 11. Backend-only scenarios and source evidence

Do not invent UI buttons for these checks. Run the automated suite or the separately approved
fault/integration environment. Exact wire requests use the published contracts and an authorized
API test harness outside the staff UI. Use only disposable data and appropriate human/machine auth.

| ID      | Boundary to verify                                                                                                                                                                   | Source evidence                                                                                                                                         |
| ------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| AUTO-01 | Missing/invalid/expired token, wrong issuer/client, ID-token rejection, missing scope, human versus machine routes, current role/status/entity and authorization dependency failure. | Security/controller and Cognito tests in Appendix A; User Management security/authorization tests.                                                      |
| AUTO-02 | Reauthorization immediately before mutations, current actor identity, session expiry/revocation and background reads not counting as user activity.                                  | ClientOperationAuthorizationServiceTest, ClientVerificationIT; User Management session/mutation tests.                                                  |
| AUTO-03 | Malformed JSON/UUID/date/enum, null/required fields, content type/method/path handling, stable problem details and safe correlation propagation.                                     | Controller/filter/error tests and canonical OpenAPI.                                                                                                    |
| AUTO-04 | Creation/profile validation: age/name/address boundaries, normalized contacts, uniqueness and same-entity isolation; no partial creation/outbox effects on failure.                  | ClientServiceTest, ClientCreationIT, ClientSearchIT and profile/value-policy tests.                                                                     |
| AUTO-05 | Versioned update, normalized no-op, approval invalidation, deleted-client rules, account/reservation deletion blockers and concurrent lifecycle mutations.                           | ClientUpdateIT, ClientDeletionIT, ClientPersistenceIT and ClientReservationIT.                                                                          |
| AUTO-06 | Review input consistency, missing header/version, server-derived reviewer/entity/time and reference binding.                                                                         | ClientVerificationIT and CompatibilityContractTest.                                                                                                     |
| AUTO-07 | Exact review retry after approval/edit, changed-payload/key conflict, same-client concurrency, cross-client key races and stale review after a concurrent edit.                      | ClientVerificationIT.                                                                                                                                   |
| AUTO-08 | Immutable review/reference rows, retained legacy synthetic history, retired public approval routes and atomic rollback on audit/notification-intent failure.                         | ClientVerificationIT, ClientControllerTest, V15 migration and OpenApiIT.                                                                                |
| AUTO-09 | Account exact decimal/validation, ownership decisions, open/delete idempotency, immutable opening data and historical transactions surviving soft deletion.                          | Account\* tests, AccountApiAuthorizationIT, AccountOwnershipPersistenceIT and AccountSoftDeletionPersistenceIT and shared account-contract tests.       |
| AUTO-10 | Transaction scoped list/detail, unauthorized/mismatched links, range/pagination/sort boundaries, throttling and fail-closed read auditing.                                           | TransactionController\* tests, TransactionHistoryQueryIT and TransactionApiAuthorizationIT, TransactionQueryServiceTest and transaction contract tests. |
| AUTO-11 | Internal access/eligibility decisions: bounded zero-PII denial, entity/actor binding, supported actions and machine-only scope enforcement.                                          | ClientAccessDecision*, ClientEligibility* and internal controller tests.                                                                                |
| AUTO-12 | Reservation acquire/commit/release: lease limits, expiry, repeated operations, changed key input, owning caller and lifecycle locking.                                               | ClientReservation\*, ClientLifecycleReservationTest and account coordination tests.                                                                     |
| AUTO-13 | Source authentication/envelope validation, bounded import pages, exact amounts/currencies/timestamps, ownership/references, duplicates and newer/older source changes.               | TransactionImportServiceTest, CoreBankingImportServiceTest and SyntheticSimulatorImportIT.                                                              |
| AUTO-14 | Transaction/checkpoint/rejection/outbox atomicity; source retry, restart and replay; concurrent lease fencing and import-run evidence.                                               | ImportPageAtomicityIT, ImportConcurrencyIT and TransactionImportPersistenceIT.                                                                          |
| AUTO-15 | Cursor reset validation, active-import conflicts, machine-only maintenance and retention without deleting immutable business/audit history.                                          | ImportMaintenanceController\* tests, ImportCursorResetServiceTest, ImportRetentionIT and ImportRunLifecycleAtomicityIT.                                 |
| AUTO-16 | Audit encryption, no private payload leakage, stable event mapping, asynchronous delivery, deduplication, retries/backoff and terminal delivery outcomes.                            | Audit* tests, ImportAudit* tests, TransactionReadAudit\* tests and dispatcher tests.                                                                    |
| AUTO-17 | Notification recipients/encryption, intent rollback, retry behavior, SES delivery mapping and account notification coordination.                                                     | Email* tests, AccountNotification* tests and AccountConsolidatedOutboxPersistenceIT.                                                                    |
| AUTO-18 | Business-event publication/claim/retry behavior and persisted outbox payloads; no claim of real EventBridge delivery from a mock.                                                    | BusinessEventOutbox\* tests and BusinessEventOutboxPersistenceIT.                                                                                       |
| AUTO-19 | Read-only account-migration source, refusal of wrong/identical targets, counts/digests/relationships, conflict reporting, restart and outbox-ledger preservation.                    | AccountMigratorTest and AccountMigration\* rehearsal/restart tests. No live cutover is authorized.                                                      |
| AUTO-20 | Guarded local-support profile: isolated database targets, concurrent seed/reset/import refusal and support routes absent from normal profiles.                                       | LocalValidationWorkspaceIT and localconsole tests. These are service regression checks, not a staff workflow.                                           |
| AUTO-21 | Published contract route/schema/scope compatibility, generated frontend types and route coverage; no browser calls to internal APIs.                                                 | CompatibilityContractTest, OpenApiIT, frontend operation/routing tests and schema generation.                                                           |
| AUTO-22 | Provider/CRM linkage, bootstrap uniqueness, invitations, onboarding, pending/disabled/deleted states, email/password/MFA transitions and shared audit isolation.                     | User Management test index in Appendix A and real-account evidence for provider behavior.                                                               |

For AUTO-13–15, use the existing [core-banking simulator instructions](../simulator/README.md) only in
the approved isolated setup. Import execution and cursor reset are operator/service operations,
not product clicks. For AUTO-19, migration rehearsal tests do not authorize a live cutover. Exact
AWS delivery/recovery/load assertions require their configured environment and separately recorded
results, even when adapter/unit tests pass.

### 11.1 Public Client Management operation coverage

All staff requests use public APIs through the configured frontend routing. Do not enter raw JSON,
client IDs, machine credentials or retry keys to perform the ordinary create/review/open journey.
The frontend handles the required keys. Exact replay/key manipulation belongs to automation.

| Operation                                              | Successful response               | UI scenario          |
| ------------------------------------------------------ | --------------------------------- | -------------------- |
| `GET /api/v1/clients`                                  | 200 scoped page                   | CLI-04, CLI-07       |
| `POST /api/v1/clients`                                 | 201 created profile               | CLI-01–03            |
| `GET /api/v1/clients/{clientId}`                       | 200 profile                       | CLI-06–09            |
| `PUT /api/v1/clients/{clientId}`                       | 200 updated/no-op profile         | CLI-08–09, VER-09    |
| `DELETE /api/v1/clients/{clientId}`                    | 204                               | ACC-08               |
| `GET /api/v1/clients/{clientId}/verification-reviews`  | 200 paginated receipts            | VER-04–05, VER-13–14 |
| `POST /api/v1/clients/{clientId}/verification-reviews` | 201 new receipt; 200 exact replay | VER-03, VER-05–12    |
| `GET /api/v1/clients/{clientId}/activity`              | 200 sanitized events              | AUD-01               |
| `GET /api/v1/clients/{clientId}/accounts`              | 200 scoped page                   | ACC-01, ACC-05       |
| `POST /api/v1/accounts`                                | 201 account                       | ACC-01–04            |
| `GET /api/v1/accounts/{accountId}`                     | 200 account                       | ACC-05, CLI-07       |
| `DELETE /api/v1/accounts/{accountId}`                  | 204                               | ACC-06–07            |
| `GET /api/v1/clients/{clientId}/transactions`          | 200 scoped history                | TXN-01–03            |
| `GET /api/v1/accounts/{accountId}/transactions`        | 200 account subset                | TXN-01–03            |
| `GET /api/v1/transactions/{transactionId}`             | 200 transaction                   | TXN-01, TXN-03       |

These success codes do not replace per-operation error/security assertions. See the canonical
[Client Management OpenAPI](../openapi/client-management-v1.json) and
[User Management OpenAPI](../../user-management/openapi/user-management-v1.yaml).

## 12. Run automated checks

Use the repository's installed dependencies and lockfiles. These commands do not provision real
provider accounts or demonstrate an authenticated end-user journey by themselves.

### 12.1 Service suites

From repository root, with Java 25 and Docker available:

```sh
mvn --batch-mode --no-transfer-progress verify
python3 scripts/require-executed-its.py services/client-management/target/failsafe-reports
python3 scripts/require-executed-its.py services/user-management/target/failsafe-reports
```

The root Maven build includes both services. To run Client Management alone:

```sh
mvn --batch-mode --no-transfer-progress -f services/client-management/pom.xml verify
python3 scripts/require-executed-its.py services/client-management/target/failsafe-reports
```

To focus on the review integration scenarios, from `services/client-management/`:

```sh
mvn --batch-mode --no-transfer-progress -Dit.test=ClientVerificationIT verify
```

Unit/controller/contract classes can be selected with `-Dtest=ClassName test` from their service
directory. Inspect reports and skips; Testcontainers can skip database tests when Docker is absent.
The executed-IT guard detects an entirely unexecuted integration suite, not every possible missing
individual test. Opt-in load/contract-regeneration cases need their documented flags; ordinary
verification does not imply they ran.

### 12.2 Frontend checks

From `frontend/`:

```sh
npm ci
npm ci --prefix tools/openapi
npm run validate
npm run test:review-ui
npm run test:e2e
```

`validate` generates/checks both contracts, lints, runs frontend tests and builds `dist/`.
`check:types` compares generated files with the Git index; when intentionally changing a contract,
review/include its generated type update before treating a diff as unexplained drift.

`test:review-ui` is the isolated mocked review-component suite. `test:e2e` currently covers anonymous
redirects/absence of identity selectors against the built static application. The harness proxies
backend paths, but those assertions do not exercise authenticated business operations. Existing CI
still starts Client Management with its local support profile; that gate is not real-account
acceptance. Do not silently relabel either suite as Cognito end-to-end coverage.

### 12.3 Previously recorded implementation verification

The manual-attestation implementation recorded the following checks on the uncommitted working tree
based on `6020e3b`; this documentation rewrite did not rerun them:

| Check                                                        | Previously recorded result                                                           |
| ------------------------------------------------------------ | ------------------------------------------------------------------------------------ |
| Client Management unit/contract checks                       | 589 passed.                                                                          |
| Client Management integration checks                         | 164 executed and passed; three optional cases skipped. Includes 17 review scenarios. |
| Frontend tests                                               | 73 passed.                                                                           |
| Isolated review browser checks                               | Six passed with mocked API responses.                                                |
| Anonymous static-build browser checks                        | Eight passed.                                                                        |
| Frontend lint/typecheck/build and repeat contract generation | Passed.                                                                              |

See the [implementation verification record](../../../docs/superpowers/plans/2026-10-15-manual-verification-attestation.md)
for the evidence boundary. No real-account UI, live provider delivery, deployed acceptance or complete
User Management suite result is asserted by that table. Record a new run's actual results above;
previous counts are not fixed targets for a changing codebase.

## 13. Release/readiness handoff

- [ ] Real test Cognito/app-client settings and local/deployed callback/logout URLs are verified.
- [ ] Both backends use the approved environment, normal authentication and correct service identities.
- [ ] Real Agent A/B, Admin, Root and required pending/disposable identities have verified CRM linkage.
- [ ] Business ownership/source mappings and supported operator preparation/recovery are documented.
- [ ] The scenario results identify actual PASS/FAIL/BLOCKED/NOT RUN states and sanitized evidence.
- [ ] The complete real-account create → review → approve → open-account journey has passed.
- [ ] Role/owner/entity isolation, session invalidation, staff lifecycle and credential journeys have
      passed with real accounts and the required provider/delivery dependencies.
- [ ] Transaction, shared-audit and delivery assertions have their own evidence or explicit blockers.
- [ ] Accessibility/mobile/copy failures and any required session-recovery behavior are resolved.
- [ ] Authenticated browser coverage and the final CI/release gate test the approved environment and
      the same immutable frontend bytes that will be published.
- [ ] The full manual instructions have been walked in a fresh approved QA environment.

Current unresolved prerequisites include operator seed/reset tooling, supplied real test identities
and environment credentials, real-account browser acceptance, and replacement of CI's local support
profile gate. The known copy gaps above also remain. This guide can be reviewed and used to prepare a
run now; its existence does not close Tasks 24–27 or establish release readiness.

## Appendix A. Current automated source index

This index links current source files instead of copying test-method names that become stale.
It is a discovery aid, not proof that every case executed or passed. Parameterized tests may execute
multiple cases; helpers/configuration classes and absent source implementations are not test passes.

### Client Management

| Area                             | Test source                                                                                                                                                                 |
| -------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| .                                | [ClientManagementApplicationTest](../src/test/java/com/scrooge/crm/clientmanagement/ClientManagementApplicationTest.java)                                                   |
| api                              | [AccountControllerSecurityTest](../src/test/java/com/scrooge/crm/clientmanagement/api/AccountControllerSecurityTest.java)                                                   |
| api                              | [AccountControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/AccountControllerTest.java)                                                                   |
| api                              | [ClientAccessDecisionControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ClientAccessDecisionControllerTest.java)                                         |
| api                              | [ClientControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ClientControllerTest.java)                                                                     |
| api                              | [ClientEligibilityControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ClientEligibilityControllerTest.java)                                               |
| api                              | [ClientReservationControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ClientReservationControllerTest.java)                                               |
| api                              | [CorrelationIdFilterTest](../src/test/java/com/scrooge/crm/clientmanagement/api/CorrelationIdFilterTest.java)                                                               |
| api                              | [GlobalExceptionHandlerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/GlobalExceptionHandlerTest.java)                                                         |
| api                              | [ImportMaintenanceControllerSecurityTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ImportMaintenanceControllerSecurityTest.java)                               |
| api                              | [ImportMaintenanceControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/ImportMaintenanceControllerTest.java)                                               |
| api                              | [SecurityConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/api/SecurityConfigTest.java)                                                                         |
| api                              | [TransactionControllerSecurityTest](../src/test/java/com/scrooge/crm/clientmanagement/api/TransactionControllerSecurityTest.java)                                           |
| api                              | [TransactionControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/api/TransactionControllerTest.java)                                                           |
| contract                         | [AccountFrozenContractBehaviorTest](../src/test/java/com/scrooge/crm/clientmanagement/contract/AccountFrozenContractBehaviorTest.java)                                      |
| contract                         | [CompatibilityContractTest](../src/test/java/com/scrooge/crm/clientmanagement/contract/CompatibilityContractTest.java)                                                      |
| domain/account                   | [AccountCreationStoreTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/AccountCreationStoreTest.java)                                                  |
| domain/account                   | [AccountServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/AccountServiceTest.java)                                                              |
| domain/account                   | [AccountTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/AccountTest.java)                                                                            |
| domain/account                   | [IsoCurrencyTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/IsoCurrencyTest.java)                                                                    |
| domain/account                   | [LocalClientAccountCoordinationAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/LocalClientAccountCoordinationAdapterTest.java)                |
| domain/account                   | [RepositoryActiveAccountQueryTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/account/RepositoryActiveAccountQueryTest.java)                                  |
| domain/audit                     | [AuthorizationAuditRecorderTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/audit/AuthorizationAuditRecorderTest.java)                                        |
| domain/audit                     | [TransactionReadAuditRecorderTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/audit/TransactionReadAuditRecorderTest.java)                                    |
| domain/client                    | [ClientConsolidationCharacterizationTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ClientConsolidationCharacterizationTest.java)                     |
| domain/client                    | [ClientLifecycleReservationTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ClientLifecycleReservationTest.java)                                       |
| domain/client                    | [ClientProfilePolicyTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ClientProfilePolicyTest.java)                                                     |
| domain/client                    | [ClientReservationServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ClientReservationServiceTest.java)                                           |
| domain/client                    | [ClientServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ClientServiceTest.java)                                                                 |
| domain/client                    | [ContactValueTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/ContactValueTest.java)                                                                   |
| domain/client                    | [GenderTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/GenderTest.java)                                                                               |
| domain/client                    | [PersonNameTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/PersonNameTest.java)                                                                       |
| domain/client                    | [PostalAddressTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/PostalAddressTest.java)                                                                 |
| domain/client                    | [SingaporeRegionPolicyTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/SingaporeRegionPolicyTest.java)                                                 |
| domain/client                    | [VerificationPolicyTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/client/VerificationPolicyTest.java)                                                       |
| domain/importing                 | [ImportCheckpointStoreTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/importing/ImportCheckpointStoreTest.java)                                              |
| domain/importing                 | [ImportCursorResetServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/importing/ImportCursorResetServiceTest.java)                                        |
| domain/importing                 | [ImportPageProcessorTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/importing/ImportPageProcessorTest.java)                                                  |
| domain/importing                 | [ImportRetentionServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/importing/ImportRetentionServiceTest.java)                                            |
| domain/importing                 | [ImportStateTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/importing/ImportStateTest.java)                                                                  |
| domain/migration                 | [AccountMigrationDigestTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/migration/AccountMigrationDigestTest.java)                                            |
| domain/migration                 | [AccountMigratorTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/migration/AccountMigratorTest.java)                                                          |
| domain/notification              | [EmailEventTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/notification/EmailEventTest.java)                                                                 |
| domain/security                  | [ActorTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/security/ActorTest.java)                                                                               |
| domain/security                  | [ClientAccessDecisionServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/security/ClientAccessDecisionServiceTest.java)                                   |
| domain/security                  | [ClientOperationAuthorizationServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/security/ClientOperationAuthorizationServiceTest.java)                   |
| domain/transaction               | [BankTransactionTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/transaction/BankTransactionTest.java)                                                        |
| domain/transaction               | [TransactionImportServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionImportServiceTest.java)                                      |
| domain/transaction               | [TransactionMoneyTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionMoneyTest.java)                                                      |
| domain/transaction               | [TransactionQueryServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionQueryServiceTest.java)                                        |
| domain/transaction               | [TransactionSortTest](../src/test/java/com/scrooge/crm/clientmanagement/domain/transaction/TransactionSortTest.java)                                                        |
| infrastructure/accountmanagement | [ClientAccessDecisionContractTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/accountmanagement/ClientAccessDecisionContractTest.java)                |
| infrastructure/accountmanagement | [ClientEligibilityContractTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/accountmanagement/ClientEligibilityContractTest.java)                      |
| infrastructure/accountmanagement | [ClientReservationContractTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/accountmanagement/ClientReservationContractTest.java)                      |
| infrastructure/cognito           | [CognitoAccessTokenValidatorTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/cognito/CognitoAccessTokenValidatorTest.java)                            |
| infrastructure/cognito           | [CognitoJwtConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/cognito/CognitoJwtConfigTest.java)                                                  |
| infrastructure/config            | [AccountMigrationProfileTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/AccountMigrationProfileTest.java)                                     |
| infrastructure/config            | [ApplicationRouteCoverageTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/ApplicationRouteCoverageTest.java)                                   |
| infrastructure/config            | [ArchitectureRulesTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/ArchitectureRulesTest.java)                                                 |
| infrastructure/config            | [CognitoPropertiesTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/CognitoPropertiesTest.java)                                                 |
| infrastructure/config            | [CoreBankingConfigurationTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/CoreBankingConfigurationTest.java)                                   |
| infrastructure/config            | [DatabaseEnvironmentConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/DatabaseEnvironmentConfigTest.java)                                 |
| infrastructure/config            | [ImporterProfileTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/ImporterProfileTest.java)                                                     |
| infrastructure/config            | [OpenApiConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/OpenApiConfigTest.java)                                                         |
| infrastructure/config            | [OpenApiExposureConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/OpenApiExposureConfigTest.java)                                         |
| infrastructure/config            | [SesPropertiesTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/SesPropertiesTest.java)                                                         |
| infrastructure/config            | [UserManagementConfigTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/UserManagementConfigTest.java)                                           |
| infrastructure/config            | [UserManagementPropertiesTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/config/UserManagementPropertiesTest.java)                                   |
| infrastructure/consolidation     | [AccountMigrationSourceFactoryTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/consolidation/AccountMigrationSourceFactoryTest.java)                  |
| infrastructure/consolidation     | [JdbcAccountTargetStoreTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/consolidation/JdbcAccountTargetStoreTest.java)                                |
| infrastructure/corebanking       | [CoreBankingImportServiceTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/corebanking/CoreBankingImportServiceTest.java)                              |
| infrastructure/corebanking       | [SimulatorChangesAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/corebanking/SimulatorChangesAdapterTest.java)                                |
| infrastructure/dispatch          | [AccountAuditOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AccountAuditOutboxDispatcherTest.java)                         |
| infrastructure/dispatch          | [AccountNotificationMapperTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AccountNotificationMapperTest.java)                               |
| infrastructure/dispatch          | [AuditOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/AuditOutboxDispatcherTest.java)                                       |
| infrastructure/dispatch          | [BusinessEventOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/BusinessEventOutboxDispatcherTest.java)                       |
| infrastructure/dispatch          | [EmailOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/EmailOutboxDispatcherTest.java)                                       |
| infrastructure/dispatch          | [ImportAuditOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/ImportAuditOutboxDispatcherTest.java)                           |
| infrastructure/dispatch          | [TransactionReadAuditOutboxDispatcherTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/dispatch/TransactionReadAuditOutboxDispatcherTest.java)         |
| infrastructure/eventbridge       | [EventBridgeBusinessEventAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/eventbridge/EventBridgeBusinessEventAdapterTest.java)                |
| infrastructure/health            | [HealthGroupConfigurationTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/health/HealthGroupConfigurationTest.java)                                   |
| infrastructure/lambda            | [CoreBankingImportLambdaHandlerTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/lambda/CoreBankingImportLambdaHandlerTest.java)                       |
| infrastructure/lambda            | [SecretsManagerImporterSecretResolverTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/lambda/SecretsManagerImporterSecretResolverTest.java)           |
| infrastructure/localconsole      | [LocalConsoleProfileGuardTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalConsoleProfileGuardTest.java)                             |
| infrastructure/localconsole      | [LocalDatabaseGuardTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalDatabaseGuardTest.java)                                         |
| infrastructure/localconsole      | [LocalIdentityAuthenticationFilterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalIdentityAuthenticationFilterTest.java)           |
| infrastructure/localconsole      | [LocalIdentityCatalogTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalIdentityCatalogTest.java)                                     |
| infrastructure/localconsole      | [LocalOperationLockTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalOperationLockTest.java)                                         |
| infrastructure/localconsole      | [LocalUserAuthorizationAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalUserAuthorizationAdapterTest.java)                   |
| infrastructure/localconsole      | [LocalValidationControllerTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/localconsole/LocalValidationControllerTest.java)                           |
| infrastructure/logging           | [LogMaskingPatternTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/logging/LogMaskingPatternTest.java)                                                |
| infrastructure/maintenance       | [AccountMigrationCommandTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/maintenance/AccountMigrationCommandTest.java)                                |
| infrastructure/security          | [ActorJwtAuthenticationConverterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/security/ActorJwtAuthenticationConverterTest.java)                   |
| infrastructure/security          | [AesGcmPayloadEncryptionAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/security/AesGcmPayloadEncryptionAdapterTest.java)                     |
| infrastructure/ses               | [SesEmailDeliveryAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/ses/SesEmailDeliveryAdapterTest.java)                                        |
| infrastructure/usermanagement    | [SharedAuditContractConfigurationTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/SharedAuditContractConfigurationTest.java)           |
| infrastructure/usermanagement    | [UserManagementAccountAuditAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAccountAuditAdapterTest.java)         |
| infrastructure/usermanagement    | [UserManagementAuditAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuditAdapterTest.java)                       |
| infrastructure/usermanagement    | [UserManagementAuthorizationAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementAuthorizationAdapterTest.java)       |
| infrastructure/usermanagement    | [UserManagementContractTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementContractTest.java)                               |
| infrastructure/usermanagement    | [UserManagementImportAuditAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementImportAuditAdapterTest.java)           |
| infrastructure/usermanagement    | [UserManagementTransactionAuditAdapterTest](../src/test/java/com/scrooge/crm/clientmanagement/infrastructure/usermanagement/UserManagementTransactionAuditAdapterTest.java) |
| integration                      | [AccountApiAuthorizationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountApiAuthorizationIT.java)                                                   |
| integration                      | [AccountConsolidatedOutboxPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountConsolidatedOutboxPersistenceIT.java)                         |
| integration                      | [AccountMigrationCommandProfileIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationCommandProfileIT.java)                                     |
| integration                      | [AccountMigrationConflictIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationConflictIT.java)                                                 |
| integration                      | [AccountMigrationRehearsalIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationRehearsalIT.java)                                               |
| integration                      | [AccountMigrationRerunIdempotencyIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationRerunIdempotencyIT.java)                                 |
| integration                      | [AccountMigrationRestartIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationRestartIT.java)                                                   |
| integration                      | [AccountMigrationUniqueCollisionIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountMigrationUniqueCollisionIT.java)                                   |
| integration                      | [AccountOwnershipPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountOwnershipPersistenceIT.java)                                           |
| integration                      | [AccountSoftDeletionPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AccountSoftDeletionPersistenceIT.java)                                     |
| integration                      | [AtomicOutboxPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AtomicOutboxPersistenceIT.java)                                                   |
| integration                      | [AuditOutboxDispatcherIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/AuditOutboxDispatcherIT.java)                                                       |
| integration                      | [BackendLoadIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/BackendLoadIT.java)                                                                           |
| integration                      | [BusinessEventOutboxPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/BusinessEventOutboxPersistenceIT.java)                                     |
| integration                      | [ClientActivityIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientActivityIT.java)                                                                     |
| integration                      | [ClientCreationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientCreationIT.java)                                                                     |
| integration                      | [ClientDeletionIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientDeletionIT.java)                                                                     |
| integration                      | [ClientEligibilityIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientEligibilityIT.java)                                                               |
| integration                      | [ClientPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientPersistenceIT.java)                                                               |
| integration                      | [ClientReservationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientReservationIT.java)                                                               |
| integration                      | [ClientRetrievalIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientRetrievalIT.java)                                                                   |
| integration                      | [ClientSearchIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientSearchIT.java)                                                                         |
| integration                      | [ClientUpdateIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientUpdateIT.java)                                                                         |
| integration                      | [ClientVerificationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ClientVerificationIT.java)                                                             |
| integration                      | [ConsolidationMigrationContractTest](../src/test/java/com/scrooge/crm/clientmanagement/integration/ConsolidationMigrationContractTest.java)                                 |
| integration                      | [EmailOutboxDispatcherIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/EmailOutboxDispatcherIT.java)                                                       |
| integration                      | [HealthProbesIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/HealthProbesIT.java)                                                                         |
| integration                      | [ImportAuditMigrationContractTest](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImportAuditMigrationContractTest.java)                                     |
| integration                      | [ImportConcurrencyIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImportConcurrencyIT.java)                                                               |
| integration                      | [ImportPageAtomicityIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImportPageAtomicityIT.java)                                                           |
| integration                      | [ImportRetentionIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImportRetentionIT.java)                                                                   |
| integration                      | [ImportRunLifecycleAtomicityIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImportRunLifecycleAtomicityIT.java)                                           |
| integration                      | [ImporterContextIsolationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/ImporterContextIsolationIT.java)                                                 |
| integration                      | [LocalValidationWorkspaceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/LocalValidationWorkspaceIT.java)                                                 |
| integration                      | [OpenApiIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/OpenApiIT.java)                                                                                   |
| integration                      | [OperationalRunbookRehearsalIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/OperationalRunbookRehearsalIT.java)                                           |
| integration                      | [SyntheticSimulatorImportIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/SyntheticSimulatorImportIT.java)                                                 |
| integration                      | [TransactionApiAuthorizationIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/TransactionApiAuthorizationIT.java)                                           |
| integration                      | [TransactionHistoryQueryIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/TransactionHistoryQueryIT.java)                                                   |
| integration                      | [TransactionImportPersistenceIT](../src/test/java/com/scrooge/crm/clientmanagement/integration/TransactionImportPersistenceIT.java)                                         |

### User Management

| Area                          | Test source                                                                                                                                                                                       |
| ----------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| api                           | [AuditControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/AuditControllerTest.java)                                                                            |
| api                           | [AuditIngestionControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/AuditIngestionControllerTest.java)                                                          |
| api                           | [AuthorizationCheckControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/AuthorizationCheckControllerTest.java)                                                  |
| api                           | [AuthorizationCheckMetricsTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/AuthorizationCheckMetricsTest.java)                                                        |
| api                           | [CurrentUserControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/CurrentUserControllerTest.java)                                                                |
| api                           | [EmailChangeControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/EmailChangeControllerTest.java)                                                                |
| api                           | [InternalScopeContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/InternalScopeContractTest.java)                                                                |
| api                           | [OnboardingCompletionControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/OnboardingCompletionControllerTest.java)                                              |
| api                           | [OpenApiRouteContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/OpenApiRouteContractTest.java)                                                                  |
| api                           | [OpenApiSchemaValidationTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/OpenApiSchemaValidationTest.java)                                                            |
| api                           | [PasswordResetControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/PasswordResetControllerTest.java)                                                            |
| api                           | [SecurityConfigTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/SecurityConfigTest.java)                                                                              |
| api                           | [SharedAuditContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/SharedAuditContractTest.java)                                                                    |
| api                           | [UserControllerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/UserControllerTest.java)                                                                              |
| api/dto                       | [AuditEventResponseTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/dto/AuditEventResponseTest.java)                                                                  |
| api/error                     | [GlobalExceptionHandlerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/api/error/GlobalExceptionHandlerTest.java)                                                        |
| architecture                  | [ArchitectureTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/architecture/ArchitectureTest.java)                                                                         |
| domain                        | [CorrelationIdTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/CorrelationIdTest.java)                                                                             |
| domain                        | [RootBootstrapServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/RootBootstrapServiceTest.java)                                                               |
| domain/audit                  | [AuditAppendServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditAppendServiceTest.java)                                                             |
| domain/audit                  | [AuditChangeSetTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditChangeSetTest.java)                                                                     |
| domain/audit                  | [AuditChangeTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditChangeTest.java)                                                                           |
| domain/audit                  | [AuditDispatchPolicyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditDispatchPolicyTest.java)                                                           |
| domain/audit                  | [AuditDispatchServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditDispatchServiceTest.java)                                                         |
| domain/audit                  | [AuditEventTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditEventTest.java)                                                                             |
| domain/audit                  | [AuditFieldTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditFieldTest.java)                                                                             |
| domain/audit                  | [AuditIdempotencyKeyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditIdempotencyKeyTest.java)                                                           |
| domain/audit                  | [AuditIngestionServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditIngestionServiceTest.java)                                                       |
| domain/audit                  | [AuditOutboxTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditOutboxTest.java)                                                                           |
| domain/audit                  | [AuditPayloadTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditPayloadTest.java)                                                                         |
| domain/audit                  | [AuditReadServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditReadServiceTest.java)                                                                 |
| domain/audit                  | [AuditRedriveServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/AuditRedriveServiceTest.java)                                                           |
| domain/audit                  | [CanonicalAuditEventTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/CanonicalAuditEventTest.java)                                                           |
| domain/audit                  | [ClientAuditReadServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/audit/ClientAuditReadServiceTest.java)                                                     |
| domain/authorization          | [AuthorizationCheckServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckServiceTest.java)                                       |
| domain/authorization          | [MutationAuthorizationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/authorization/MutationAuthorizationServiceTest.java)                                 |
| domain/authorization          | [UserPermissionPolicyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/authorization/UserPermissionPolicyTest.java)                                                 |
| domain/clienttransition       | [ClientTransitionStateTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/clienttransition/ClientTransitionStateTest.java)                                            |
| domain/credential             | [CredentialOperationResultTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/credential/CredentialOperationResultTest.java)                                          |
| domain/credential             | [CredentialTransitionReconciliationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/credential/CredentialTransitionReconciliationServiceTest.java)          |
| domain/credential             | [MfaRecoveryCompletionServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/credential/MfaRecoveryCompletionServiceTest.java)                                    |
| domain/credential             | [MfaRecoveryServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/credential/MfaRecoveryServiceTest.java)                                                        |
| domain/emailchange            | [EmailChangeCodesTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeCodesTest.java)                                                           |
| domain/emailchange            | [EmailChangeFinalisationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeFinalisationServiceTest.java)                               |
| domain/emailchange            | [EmailChangeRequestServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeRequestServiceTest.java)                                         |
| domain/emailchange            | [EmailChangeRequestTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeRequestTest.java)                                                       |
| domain/emailchange            | [EmailChangeVerificationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeVerificationServiceTest.java)                               |
| domain/identity               | [IdentityCommandClaimServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandClaimServiceTest.java)                                        |
| domain/identity               | [IdentityCommandDispatchServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandDispatchServiceTest.java)                                  |
| domain/identity               | [IdentityCommandKeyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandKeyTest.java)                                                          |
| domain/identity               | [IdentityCommandOutboxTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandOutboxTest.java)                                                    |
| domain/identity               | [IdentityCommandPolicyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandPolicyTest.java)                                                    |
| domain/identity               | [IdentityCommandServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandServiceTest.java)                                                  |
| domain/notification           | [NotificationClaimServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/notification/NotificationClaimServiceTest.java)                                          |
| domain/notification           | [NotificationDispatchServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/notification/NotificationDispatchServiceTest.java)                                    |
| domain/notification           | [NotificationOutboxTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/notification/NotificationOutboxTest.java)                                                      |
| domain/onboarding             | [OnboardingActivationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/onboarding/OnboardingActivationServiceTest.java)                                      |
| domain/onboarding             | [OnboardingServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/onboarding/OnboardingServiceTest.java)                                                          |
| domain/promotion              | [PromotionServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionServiceTest.java)                                                             |
| domain/promotion              | [PromotionTransitionTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionTransitionTest.java)                                                       |
| domain/session                | [LogoutServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/session/LogoutServiceTest.java)                                                                     |
| domain/session                | [SessionIdentityTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/session/SessionIdentityTest.java)                                                                 |
| domain/session                | [SessionLifecycleServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/session/SessionLifecycleServiceTest.java)                                                 |
| domain/session                | [SessionPolicyTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/session/SessionPolicyTest.java)                                                                     |
| domain/user                   | [CrmEmailReservationTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/CrmEmailReservationTest.java)                                                            |
| domain/user                   | [CrmUserTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/CrmUserTest.java)                                                                                    |
| domain/user                   | [NewUserTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/NewUserTest.java)                                                                                    |
| domain/user                   | [RoleContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/RoleContractTest.java)                                                                          |
| domain/user                   | [UserDirectoryServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/UserDirectoryServiceTest.java)                                                          |
| domain/user                   | [UserInvitationServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/UserInvitationServiceTest.java)                                                        |
| domain/user                   | [UserLifecycleServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleServiceTest.java)                                                          |
| domain/user                   | [UserNameTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/UserNameTest.java)                                                                                  |
| domain/user                   | [UserProfileServiceTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/domain/user/UserProfileServiceTest.java)                                                              |
| infrastructure/cognito        | [CognitoIdentityProviderAdapterTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapterTest.java)                           |
| infrastructure/cognito        | [CognitoTracingTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoTracingTest.java)                                                           |
| infrastructure/config         | [AuditPropertiesTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/config/AuditPropertiesTest.java)                                                          |
| infrastructure/config         | [IdentityPropertiesTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/config/IdentityPropertiesTest.java)                                                    |
| infrastructure/config         | [RetentionPropertiesTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/config/RetentionPropertiesTest.java)                                                  |
| infrastructure/dispatch       | [AuditDispatchSchedulerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/AuditDispatchSchedulerTest.java)                                          |
| infrastructure/dispatch       | [IdentityCommandDispatchSchedulerTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/IdentityCommandDispatchSchedulerTest.java)                      |
| infrastructure/dispatch       | [IdentityCommandMetricsTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/IdentityCommandMetricsTest.java)                                          |
| infrastructure/dynamodb       | [DynamoDbAuditAdapterTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/dynamodb/DynamoDbAuditAdapterTest.java)                                              |
| infrastructure/dynamodb       | [SharedAuditStackContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/dynamodb/SharedAuditStackContractTest.java)                                      |
| infrastructure/maintenance    | [CredentialTransitionReconciliationCommandTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/maintenance/CredentialTransitionReconciliationCommandTest.java) |
| infrastructure/maintenance    | [RootBootstrapCommandTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/maintenance/RootBootstrapCommandTest.java)                                           |
| infrastructure/maintenance    | [SecretRefreshCommandTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/maintenance/SecretRefreshCommandTest.java)                                           |
| infrastructure/secretsmanager | [SecretsManagerVerificationSecretAdapterTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/secretsmanager/SecretsManagerVerificationSecretAdapterTest.java)  |
| infrastructure/security       | [CognitoAccessTokenValidatorTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/security/CognitoAccessTokenValidatorTest.java)                                |
| infrastructure/security       | [CognitoAuthenticationConverterTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/security/CognitoAuthenticationConverterTest.java)                          |
| infrastructure/security       | [ServiceAuthPropertiesTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/security/ServiceAuthPropertiesTest.java)                                            |
| infrastructure/ses            | [SesNotificationAdapterTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/infrastructure/ses/SesNotificationAdapterTest.java)                                               |
| integration                   | [AuditAppendIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/AuditAppendIT.java)                                                                                |
| integration                   | [AuditDispatchConcurrencyIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/AuditDispatchConcurrencyIT.java)                                                      |
| integration                   | [AuditDispatchIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/AuditDispatchIT.java)                                                                            |
| integration                   | [AuditPayloadJsonbIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/AuditPayloadJsonbIT.java)                                                                    |
| integration                   | [DynamoDbAuditAdapterIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/DynamoDbAuditAdapterIT.java)                                                              |
| integration                   | [EmailChangeWorkflowIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/EmailChangeWorkflowIT.java)                                                                |
| integration                   | [IdentityCommandDispatchIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/IdentityCommandDispatchIT.java)                                                        |
| integration                   | [JpaMappingIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/JpaMappingIT.java)                                                                                  |
| integration                   | [LogoutServiceIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/LogoutServiceIT.java)                                                                            |
| integration                   | [MfaRecoveryApiIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/MfaRecoveryApiIT.java)                                                                          |
| integration                   | [MutationAuthorizationIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/MutationAuthorizationIT.java)                                                            |
| integration                   | [OnboardingApiIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/OnboardingApiIT.java)                                                                            |
| integration                   | [PasswordWorkflowIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/PasswordWorkflowIT.java)                                                                      |
| integration                   | [PromotionTransitionIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/PromotionTransitionIT.java)                                                                |
| integration                   | [RoleSchemaContractTest](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/RoleSchemaContractTest.java)                                                              |
| integration                   | [SchemaMigrationIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/SchemaMigrationIT.java)                                                                        |
| integration                   | [SessionEstablishmentIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/SessionEstablishmentIT.java)                                                              |
| integration                   | [SharedAuditCrossServiceIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/SharedAuditCrossServiceIT.java)                                                        |
| integration                   | [UserInvitationApiIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/UserInvitationApiIT.java)                                                                    |
| integration                   | [UserLifecycleApiIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/UserLifecycleApiIT.java)                                                                      |
| integration                   | [UserProfileApiIT](../../user-management/src/test/java/com/scrooge/crm/usermanagement/integration/UserProfileApiIT.java)                                                                          |

### Frontend and shared contracts

| Coverage                               | Source                                                                                                                 |
| -------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| Anonymous route guards                 | [access.spec.ts](../../../frontend/e2e/access.spec.ts)                                                                 |
| Actual review component, mocked API    | [verification-review.spec.ts](../../../frontend/tests/browser/verification-review.spec.ts)                             |
| Review request validation and wrappers | [verification-review.test.mjs](../../../frontend/tests/verification-review.test.mjs)                                   |
| Sign-in/provider and PKCE              | [provider.test.mjs](../../../frontend/tests/provider.test.mjs), [pkce.test.mjs](../../../frontend/tests/pkce.test.mjs) |
| Role and navigation policy             | [access.test.mjs](../../../frontend/tests/access.test.mjs)                                                             |
| Transport, contracts and API routing   | [frontend tests](../../../frontend/tests), [public operation manifest](../../../frontend/src/api/operations.ts)        |
| Shared Account contract                | [account-contract support](../../../test-support/account-contract/src/main)                                            |

Use current source/reports when investigating a boundary. This index replaces the old copied
method-name inventory; it does not remove those regression requirements or imply automatic coverage
of every new case. Add a focused regression test when a new failure is discovered.

## Appendix B. Supporting checks without real Cognito

Requires Node.js 22+ and installed frontend dependencies. On a fresh checkout, run `npm ci` in
`frontend/` and `npx playwright install chromium` before the browser checks.

From the repository root:

```sh
cd frontend
npm run test:review-ui -- --ui
```

The Playwright UI runner can replay and inspect the review component scenarios. To watch the tests
run in Chromium instead:

```sh
npm run test:review-ui -- --headed
```

These tests mock the API. Their form data is not a persistent manual-testing CRM session. The
[test harness](../../../frontend/tests/browser/verification-review.tsx) is excluded from the
production build. There is currently no implemented local sign-in replacement for the full staff app.

To inspect the ordinary sign-in screen without authentication configuration:

```sh
npm run dev -- --port 5173 --strictPort
```

Open `http://localhost:5173`. Empty Cognito configuration makes sign-in unavailable; it does not
unlock staff pages. Mark authenticated scenarios **BLOCKED** until their prerequisites exist.
