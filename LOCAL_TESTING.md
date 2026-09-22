# Integrated local CRM testing

The local lab runs User Management, Client Management, and Account Management against their own PostgreSQL databases. A loopback token issuer signs Cognito-shaped development tokens; LocalStack holds the shared audit table. All three services use their normal HTTP contracts and business logic. Local identity administration, verification secrets, and email delivery are substitutes.

## Start

Requirements: Docker Desktop running, Java 25, Maven, Python 3.11+, and the packages in `scripts/local-crm-requirements.txt`.

```sh
python3 -m pip install -r scripts/local-crm-requirements.txt
python3 scripts/local_crm.py up
```

Open <http://localhost:9090>. The launcher checks Docker and Java 25, builds the service jars, starts all dependencies, seeds Root Admin, Admin, and Agent users, and waits for health endpoints. If startup fails, inspect `.local-crm/{lab,user,client,account}.log` and rerun after fixing the cause. Each service binds to loopback: User `8080`, Client `8081`, Account `8082`, Studio `9090`. PostgreSQL uses ports `5540`–`5542`; LocalStack uses `4566`.

```sh
python3 scripts/local_crm.py status
python3 scripts/local_crm.py reset
```

`reset` stops the launched processes and removes **all local database and emulator volumes**. The next `up` starts a clean seeded lab.

## Browser workflow

Choose a role under **Sign in as** and press ↻ to sign in. Every sign-in is a new session and stays in the **Sessions** bar, which also shows the active token's `sub`, `origin_jti` and `auth_time`. Click an older session to send with its token again, for example after its user was disabled. To act as an invited user, choose **Invited user** and pick them from the pending-user list.

**Operations** lists every public route from the three checked-in OpenAPI contracts, and **Internal contracts** lists the machine-only routes. Select a route, fill its path, query and header fields, edit the suggested JSON body, and send it. **Send as** chooses the Authorization header: the active session, a local machine client (with an editable scope and secret), no token, or a tampered token. IDs returned by one request pre-fill the path fields of the next. **Copy cURL** produces a direct request with the values currently in the form. The local inbox shows simulated identity and email messages, including verification and reset codes. The Overview can stop and start each service.

[LOCAL_TEST_SCENARIOS.md](LOCAL_TEST_SCENARIOS.md) walks through every operation and rule in the studio, with the expected result of each step.

Suggested path:

1. As Root Admin, list users, invite an Agent, and inspect the invitation in the local inbox. A seeded Agent is already active for immediate client testing.
2. As Agent, create a client, approve verification, then open and read an account. The Account service calls Client Management for eligibility and User Management for the current session.
3. Try deleting the client before the account, then delete the account and retry. Inspect the audit and notification results.
4. As Root Admin, start an Agent promotion. It remains blocked while that Agent owns any undeleted clients; after they are removed, complete or cancel the transition.
5. Disable an Agent and retry a request with its prior token to observe current-state denial.

Cognito's hosted password and authenticator setup has no local equivalent. Press **Mark password + authenticator set up** in the Sessions bar to record that the active session's user completed it; onboarding and lost-authenticator recovery need it. This exercises CRM state only, not Cognito's real credential or MFA experience.

After re-enable or another account-wide credential reset, wait until the next whole second before creating a fresh local session. Cognito-shaped `auth_time` is second-precision, so the backend conservatively refuses tokens from the same second as a revocation.

## Direct API requests

Obtain a role token, then send requests through the same-origin gateway. [LOCAL_API_EXAMPLES.md](LOCAL_API_EXAMPLES.md) contains a cURL command for every public route and internal contract. Replace IDs and sample bodies with values from your local run. Regenerate the guide after an OpenAPI change with `python3 scripts/generate_local_api_guide.py`.

```sh
TOKEN=$(curl -fsS 'http://localhost:9090/lab/token?role=agent' | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
curl -i 'http://localhost:9090/user/api/v1/me' -H "Authorization: Bearer $TOKEN"
curl -i 'http://localhost:9090/client/api/v1/clients' -H "Authorization: Bearer $TOKEN"
```

To test internal contracts outside the studio's **Internal contracts** page, request the matching local machine credential. Human tokens cannot call these endpoints. Examples:

```sh
CLIENT_TOKEN=$(curl -fsS -u 'local-client-machine:local-client-secret' \
  -d 'grant_type=client_credentials&scope=user-management/authorization.check' \
  'http://localhost:9090/oauth2/token' | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')

ACCOUNT_TOKEN=$(curl -fsS -u 'local-account-machine:local-account-secret' \
  -d 'grant_type=client_credentials&scope=client-management/internal.access' \
  'http://localhost:9090/oauth2/token' | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')

curl -i 'http://localhost:9090/client/internal/v1/client-access-decisions' \
  -H "Authorization: Bearer $ACCOUNT_TOKEN" -H 'Content-Type: application/json' \
  --data '{"clientId":"11111111-1111-4111-8111-111111111111","requestingActorId":"00000000-0000-4000-8000-000000000003","legalEntityId":"SG-LOCAL","action":"READ_ACCOUNTS"}'
```

The internal request shapes and authorization rules are in the versioned [User Management](services/user-management/openapi/user-management-v1.yaml), [Client Management](services/client-management/openapi/client-management-v1.json), and [Account Management](services/account-mgmt/openapi/account-management.yaml) contracts. The promotion coordination contract uses `POST /internal/v1/agent-assignment-transitions` with `{transitionId,agentUserId}`, `GET /internal/v1/agent-assignment-transitions/{transitionId}`, and `DELETE` at that path with `{agentUserId}`. It returns `{blockActive,remainingAssignmentCount}` and never exposes client details.

## Verification and limits

With Docker running and Java 25 selected:

```sh
JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home mvn verify
python3 scripts/local_smoke.py
```

To replay the browser scenarios from a freshly reset lab, install the pinned browser test dependency and run the checked-in script:

```sh
npm --prefix scripts/local-ui ci
npm --prefix scripts/local-ui run test:scenarios
```

It writes results and a screenshot under `.local-crm/` and ends by promoting the seeded Agent. Use `python3 scripts/local_crm.py reset` followed by `python3 scripts/local_crm.py up` before another manual run.

Check each module's `target/surefire-reports` and `target/failsafe-reports`; Docker-backed integration tests must show executed cases, not only skipped ones. Transaction Management is outside this repository, so its local reference check reports no transactions. Real Cognito sign-in, SES delivery, IAM, Aurora failover and restore, ECS networking and scaling, and CloudWatch alarms still require an AWS environment. The local lab is bound to `127.0.0.1` and uses synthetic credentials only.
