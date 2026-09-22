# Local CRM: click-through test scenarios

This guide walks through the local studio in the order needed to keep test data available. It covers the public CRM routes, internal contracts, and failure paths. The browser runner last passed 186/186 checks; use this guide when testing by hand. The [setup guide](LOCAL_TESTING.md) explains the simulated AWS services and their limits.

## Before you click

1. Start Docker Desktop. From the project root run `python3 scripts/local_crm.py up` if the lab is stopped. Open **http://localhost:9090**.
2. For a clean run after an earlier test, run `python3 scripts/local_crm.py reset` and then `python3 scripts/local_crm.py up`. Reset removes all local test data. The browser opens with a Root Admin session already selected.
3. Keep this page beside the studio. The studio's **Test guide** tab is a summary; the detailed sequence is here.

### Controls used below

- **Sign in or switch role:** Use **Sign in as** at the top right. Choosing Root Admin, Admin, or Agent signs in immediately. Press **↻** to create another token for the selected role. Every sign-in adds a chip to **Sessions**. Click a chip to reuse that exact token; **×** only removes the chip from the browser.
- **Send a public request:** Click **Operations** in the left rail. Type the path shown below into **Search operations…** (for example `/api/v1/me`), then click the row with the specified **method and service**. Fill path, query, or header fields and edit **Request body**. Click **Send request**. Read the code beside **RESPONSE** and the JSON below it. The search uses paths *without* the `/user`, `/client`, or `/account` gateway prefix.
- **Send an internal request:** Click **Internal contracts**, search the `/internal/v1/...` path, and click the specified method and service. **Send as** defaults to the matching machine client. Its client, scope, and secret fields can be edited.
- **Repeat or change a request:** Clicking **Send request** again on the selected operation keeps its body and idempotency key. Edit the body while keeping the key to test a conflicting replay. Click **New key ↻** before an independent mutation. Selecting an operation again also gives it a new key and suggested body.
- **Read IDs and codes:** Copy IDs from **RESPONSE** when the step says to record them. The studio remembers recent IDs but may prefill an ID from another step, so check every path field. Click **Local inbox → Refresh inbox** to read simulated invitation, reset, email-change, and client notification records.
- **Choose a token mode:** After selecting an operation, change **Send as** to **No token**, **Tampered token**, or **Machine client** when requested. Selecting another operation restores its default mode.

Seeded IDs: Root `00000000-0000-4000-8000-000000000001`, Admin `00000000-0000-4000-8000-000000000002`, Agent `00000000-0000-4000-8000-000000000003`. Below, **Agent ID** means the last of these. Use `11111111-1111-4111-8111-111111111111` for an unknown ID. Write down the IDs of the invited user, clients, account, email request, reservations, and promotion as you go.

Use a different email and phone for every new client. For a valid **Client · POST `/api/v1/clients`** body, start with the studio's suggested JSON and use, for example, `Mira`, `Tan`, `mira.one@example.test`, and `+6581234567`. Keep the suggested date of birth, gender, address, city, state, country, and postal code. Client names contain letters only. For each later client, change the email and phone again. A fresh sign-in after disable/enable or a credential reset may need to wait until the next whole second because local `auth_time` has one-second precision.

## 1. Role and token checks (A)

1. **A1–A4, Root:** Click the Root session chip. In **Operations**, send **User GET `/api/v1/me`** (200), **User GET `/api/v1/users`** (200), **User GET `/api/v1/audit-events`** (200), and **Client GET `/api/v1/clients`** (403). Search and select each route before sending.
2. **A1–A4, Admin:** Choose **Admin** in **Sign in as**. Send the same four operations in the same order. Expect 200, 200, 200, and 403.
3. **A1–A4, Agent:** Choose **Agent**. Send the same four operations. Expect 200, 403, 403, and 200.
4. **A5:** Click the Admin chip. Select **Account GET `/api/v1/clients/{clientId}/accounts`**, enter the unknown ID in `clientId`, and send. Expect 404.
5. **A6–A7:** Click the Agent chip. Select **User GET `/api/v1/me`**, set **Send as → No token**, and send (401). Set **Send as → Tampered token** and send again (401).
6. **A8:** Click **Internal contracts** and select **Client POST `/internal/v1/client-access-decisions`**. Set **Send as → Active session**, leave the suggested JSON or use the Agent ID and unknown client ID, then send. Expect 403: a human session cannot call this machine route.

## 2. Invite, administer, and inspect users (B)

1. **B1:** Click the Root chip. In **Operations**, select **User POST `/api/v1/users`**. Enter `{"firstName":"New","lastName":"Agent","email":"new.agent@scrooge.local","role":"AGENT"}` and click **Send request**. Expect 202. Record this pending user's `userId` from **User GET `/api/v1/users`**. Open **Local inbox → Refresh inbox** and find the `INVITATION` for that email.
2. **B2–B4:** Return to **Operations → User POST `/api/v1/users`**. As Root, change the email to `new.admin@scrooge.local` and role to `ADMIN`, then send (202). Choose **Admin**, select the same operation with a new key and try another new email with role `ADMIN` (403). Choose **Agent** and try inviting a new `AGENT` (403).
3. **B5–B6:** Click the Root chip. Re-select **User POST `/api/v1/users`** for a new key. Invite `agent@scrooge.local` (409). Re-select it again, set email to `not-an-email`, and send (400).
4. **B7:** Re-select **User POST `/api/v1/users`**. Use `{"firstName":"Replay","lastName":"Agent","email":"replay.agent@scrooge.local","role":"AGENT"}`. Send (202), then click **Send request** again *without changing the key or body*. Expect another 202 with the same user ID. In **B7b**, change `firstName` to `Changed` but keep that key and send. Expect 409.
5. **B8:** As Root, select **User GET `/api/v1/users`**, set query `size` to `100`, and send. Find `new.agent@scrooge.local` with status `PENDING`; record its `userId`. Open **Sign in as → Invited user** and check that this email appears in the pending-user picker. Do not choose it yet.
6. **B11–B12:** Click the Agent chip. Select **User GET `/api/v1/users/{userId}`**, enter Agent ID, and send (200); replace the path ID with Admin ID and send (403). Click the Admin chip, enter the unknown ID, and send (404).
7. **B13–B16:** As Admin, select **User PATCH `/api/v1/users/{userId}`**, enter Agent ID, set body to `{"firstName":"Renamed","lastName":"Agent"}`, and send (200). Re-select the route with a new key, add `"email":"changed@scrooge.local"`, and send (400). Click the Agent chip, select that PATCH route for Admin ID and send (403). Select **User PATCH `/api/v1/me`**, set a first and last name, and send (200).
8. **B17–B18:** Click the Admin chip. Select **User POST `/api/v1/users/{userId}/invitation-resends`**, enter the B1 pending user's ID, and send (202). Re-select with Agent ID and send (409).
9. **B10:** Still as Admin, select **User DELETE `/api/v1/users/{userId}`**, enter Root ID, and send (403).
10. **B9:** As Admin, invite a throwaway Agent with a unique email such as `throwaway.agent@scrooge.local` using **User POST `/api/v1/users`** (202). List users with `size=100` and copy that user's ID. Select **User DELETE `/api/v1/users/{userId}`**, enter the throwaway ID, and send (202). List again: the user is absent. Re-select **User POST `/api/v1/users`** and invite the same email again (409; the email remains reserved).

## 3. Complete invited-user onboarding (C)

1. Wait a few seconds for the B1 identity profile. Choose **Invited user** in **Sign in as**, choose the B1 email/ID from the picker, and click **↻** if you need a fresh token. The invited user's session chip should be active.
2. **C1:** Select **User GET `/api/v1/me`** and send. Expect 403 while the user is pending.
3. **C2–C3:** Select **User POST `/api/v1/me/onboarding-completions`**, leave the body empty, and send (409, `ONBOARDING_INCOMPLETE`). Select **User POST `/api/v1/me/password-changes`**, enter `{"newPassword":"LocalPass123!"}`, and send (403).
4. **C4–C5:** With the invited session active, click **Mark password + authenticator set up** in **Sessions** and wait for its “marked as set up” note. Select **User POST `/api/v1/me/onboarding-completions`** again and send (200).
5. **C6–C7:** Press **↻** for a new invited-user token. Send **User GET `/api/v1/me`** and check status `ACTIVE`, then send **Client GET `/api/v1/clients`** (200). Record this second Agent's ID for G19 and L6.

## 4. Logout, disable, and re-enable (D)

1. **D1a:** Choose **Agent** and press **↻** for a new token. Before sending anything else with this token, select **User POST `/api/v1/me/logout`** and send (204). With the same chip active, send **User GET `/api/v1/me`** (401).
2. **D1–D2:** Press **↻** for another Agent token, send **User GET `/api/v1/me`** (200), then **User POST `/api/v1/me/logout`** (204), then GET `/api/v1/me` again (401). Press **↻** once more and GET `/api/v1/me` (200). Leave the logged-out chip in **Sessions** for L4.
3. **D3:** Press **↻** to create an Agent token. Send **User GET `/api/v1/me`** (200) and remember this chip as **OLD**. Press **↻** again to create **UNUSED**; do not send any CRM request with UNUSED. Click the Admin chip, select **User POST `/api/v1/users/{userId}/disable`**, enter Agent ID, and send (202).
4. **D4–D7:** Click OLD. Send **User GET `/api/v1/me`** (401), **Client GET `/api/v1/clients`** (401), and **Account GET `/api/v1/clients/{clientId}/accounts`** using the unknown client ID (403). Click Admin and send **User POST `/api/v1/users/{userId}/disable`** for Agent ID again (409), then for Admin ID (403). Click Root and try Root ID (403). As Root, send **User GET `/api/v1/users`** and confirm the Agent is `DISABLED`.
5. **D8–D11:** Click Admin, select **User POST `/api/v1/users/{userId}/enable`**, enter Agent ID, and send (202). Click OLD and GET `/api/v1/me` (401). Click UNUSED and GET `/api/v1/me` (401). Wait until the next second, choose Agent and press **↻**; GET `/api/v1/me` (200). Click Admin and try enabling Agent ID again (409).

## 5. Passwords, reset codes, and authenticator recovery (E)

1. **E8:** Choose Agent, press **↻**, select **User POST `/api/v1/me/password-changes`**, enter `{"newPassword":"LocalPass456!"}`, and send (204). With that same chip, send **User GET `/api/v1/me`** (401).
2. **E9–E11:** Wait until the next second and press **↻** for Agent. Send GET `/api/v1/me` (200), then **User POST `/api/v1/me/credential-transition-completions`** with an empty body (409: the local provider left no transition to settle). Try it with the pre-change Agent chip too (409). Back on the newer chip, send **User POST `/api/v1/me/password-changes`** with `{"newPassword":"short"}` (400).
3. **E6–E7:** Click Admin, select **User POST `/api/v1/users/{userId}/password-resets`**, enter Agent ID, and send (202). In **Local inbox → Refresh inbox**, find `ADMIN_PASSWORD_RESET`. As Admin, repeat for Root ID (403). Wait until the next second, create a fresh Agent session, and repeat for Admin ID (403).
4. **E1–E2:** Select **User POST `/api/v1/password-reset-requests`**, set **Send as → No token**, enter `{"email":"agent@scrooge.local"}`, and send (202). Refresh **Local inbox** and copy the `PASSWORD_RESET_CODE` for that email. Re-select the route, set **No token** again, use `{"email":"nobody@scrooge.local"}`, and send (202); no code is delivered for the unknown email.
5. **E5:** Select **User POST `/api/v1/password-reset-completions`**, set **No token**, enter the Agent email, code `wrong000`, and a valid `newPassword`; send (409). Re-select with **No token**, enter the real inbox code but `"newPassword":"short"`; send (400).
6. **E3–E4:** Re-select the completion route, set **No token**, enter `{"email":"agent@scrooge.local","code":"<code from inbox>","newPassword":"LocalPass789!"}`, and send (204). Re-select and submit the same code with a different valid password (409). Wait until the next second, create a fresh Agent token, and send GET `/api/v1/me` (200).
7. **E12–E14:** Click Admin, select **User POST `/api/v1/users/{userId}/mfa-recoveries`**, enter Agent ID and `{"verificationReference":"ticket-123"}`, then send (202). Re-select with Root ID and a new reference (403). Create an Agent token during recovery and try the same operation for Admin ID (401 or 403; it cannot start another user's recovery).
8. **E13:** Wait until the next second, create another Agent token, click **Mark password + authenticator set up**, and send **User GET `/api/v1/me`**. Select **User POST `/api/v1/me/mfa-recovery-completions`** and send with an empty body (204). Send it again (409), then send **Client GET `/api/v1/clients`** with that token (401). Wait until the next second and create a fresh Agent token; Client GET `/api/v1/clients` is 200. As this Agent, try starting MFA recovery for Admin ID (403).

## 6. Change an email (F)

1. **F1–F2:** Click Admin. Select **User POST `/api/v1/users/{userId}/email-change-requests`**, enter Agent ID and `{"email":"agent2@scrooge.local"}`, then send (202). Record `requestId`. Open **Local inbox → Refresh inbox**, find `EMAIL_CHANGE_CODE` addressed to `agent2@scrooge.local`, and copy its eight-digit code.
2. **F3a:** As Admin, select **User POST `/api/v1/users/{userId}/email-change-requests/{requestId}/verifications`**. Enter Agent ID, the recorded `requestId`, and `{"code":"<inbox code>"}`. Send (401 or 403).
3. **F3:** Create a new Agent token and send **User GET `/api/v1/me`** once. Select that same verification operation, check both path IDs, enter the code, and send (202). Click Admin, send **User GET `/api/v1/users/{userId}`** for Agent ID until email shows `agent2@scrooge.local`; refresh the inbox for `EMAIL_CHANGED`. The earlier Agent tokens are ended.
4. **F4:** Wait until the next second, create a fresh Agent token, send GET `/api/v1/me`, then re-select the verification operation with the old `requestId` and code. Send (409).
5. **F5–F7:** As Admin, start a second email change for `agent3@scrooge.local` and record its new `requestId` (202). Click the Agent chip, select the verification route with the new ID and `{"code":"00000000"}` (409). As Admin, start a change to `admin@scrooge.local` (409). As Agent, try **User POST `/api/v1/users/{userId}/email-change-requests`** on Agent ID with a different email (403).

## 7. Create, verify, and protect clients (G)

1. **G1:** Click the latest Agent chip. Select **Client POST `/api/v1/clients`**. Use the suggested body with a unique email and phone, then send (201). Record its `clientId` as **G1**; check `UNVERIFIED` and `INACTIVE`.
2. **G2–G3:** Re-select **Client POST `/api/v1/clients`** before each attempt for a new key. Starting from otherwise valid, unique bodies, try a one-character `firstName`, `"email":"nope"`, three-character `postalCode`, and four-character `address` (400 each). Try G1's email with a different phone, then G1's phone with a different email (409 each).
3. **G4–G6:** Select **Client GET `/api/v1/clients`** and enter G1's first name in query `search`; send and find G1. Re-select and set `lifecycle=INACTIVE`, `verificationStatus=UNVERIFIED` (G1 included); change them to `ACTIVE`, `APPROVED` (G1 excluded). Create a second unverified client with another unique email and phone; record its ID as **G2**. List clients with `page=0`, `size=1`; expect one item and `hasNext: true`.
4. **G7–G10:** Select **Client GET `/api/v1/clients/{clientId}`**, enter G1, and send (200); note `recordVersion: 0`. Use the returned profile values in **Client PUT `/api/v1/clients/{clientId}`** for G1. Set `recordVersion`, `expectedVersion`, and `profileVersion` to `0`, change `city`, and send (200, version 1). Keep that old JSON, click **New key ↻**, then **Send request** again to test the stale version (409).
5. **G11–G14:** Select **Client POST `/api/v1/clients/{clientId}/verify`**, enter G1, clear the body, and send (200; `APPROVED`, `ACTIVE`). Refresh **Local inbox** for the client notification. Send verify again with a new key (200). GET G1, then PUT its current profile using all three version fields set to the latest `recordVersion` and another city change (200; still `APPROVED`). Select **Client GET `/api/v1/clients/{clientId}/activity`** for G1 and send (200); inspect CREATE, READ, UPDATE, and VERIFY actions.
6. **G15–G19:** Select **Client DELETE `/api/v1/clients/{clientId}`**, enter **G2** (not G1), and send (204). Read G2 again with Client GET by ID (404), list clients and confirm G2 is absent. You can also try PUT, verify, and delete for G2 again (404 each). Click Admin and GET G1 (403). Click the invited second Agent chip from C and GET G1 (404). Keep G1 for the remaining steps.

## 8. Open an account and test the deletion guard (H and I1–I2)

1. **H1–H2:** Click the seeded Agent chip. Select **Account POST `/api/v1/accounts`** and enter `{"clientId":"<G1>","accountType":"Savings","accountStatus":"Pending","openingDate":"2026-09-12","initialDeposit":1250.5,"currency":"SGD","branchId":"SG-CBD-01"}`. Send (201) and record `accountId` as **H1**. Click **Send request** again without changing the key; the same account ID returns.
2. **H3–H5:** Create a new unverified client, **H3**, using Client POST and a unique email/phone. Re-select Account POST with a new key and substitute H3 for `clientId` (404). Re-select with the unknown ID (404). Re-select before each negative body: `initialDeposit:-1`, `branchId:"bad id!"`, and an `accountType` of 41 characters (400 each).
3. **H6–H8:** Select **Account GET `/api/v1/accounts/{accountId}`**, enter H1, and send (200). Select **Account GET `/api/v1/clients/{clientId}/accounts`**, enter G1, and confirm H1 appears. Click Admin and GET H1 by account ID (404).
4. **I1, before deleting H1:** Click the seeded Agent chip. Select **Client DELETE `/api/v1/clients/{clientId}`**, enter G1, and send (409 because H1 is active).
5. **H9–H10:** Select **Account DELETE `/api/v1/accounts/{accountId}`**, enter H1, and send (204). Select Account GET by H1 ID (404). Select Account DELETE by H1 ID again with a new key (204; delete is idempotent).
6. **I2:** To test deletion *after* account removal without losing G1, create another client **I2**, verify it, open an account for I2, and delete that account using the same clicks as above. Select **Client DELETE `/api/v1/clients/{clientId}`** for I2. If it returns 409 while the account update settles, click **New key ↻** and retry after a short wait; expect 204. Keep G1 for K–J.

## 9. Inspect audit records (K and I4)

1. **K1/I4:** Click Root. Select **User GET `/api/v1/audit-events`** and send (200). Look for events whose `sourceService` is `USER_MANAGEMENT`, `CLIENT_MANAGEMENT`, and `ACCOUNT_MANAGEMENT`.
2. **K2–K3:** Copy an `eventId` from that response. Select **User GET `/api/v1/audit-events/{eventId}`**, enter it, and send (200; inspect the sanitized record). Replace it with the unknown ID and send (404).
3. **K4:** Click the seeded Agent chip, select User GET `/api/v1/audit-events`, and send (403).

## 10. Exercise the internal contracts (L and I3)

Use **Internal contracts** for these operations. After selecting a route, inspect the preselected **Machine client** and scope before changing them. For a negative token test, restore the original values or re-select the route afterward.

1. **L1:** Select **Client POST `/internal/v1/client-eligibility-checks`**. Use a body with G1 as `clientId`, Agent ID as `requestingActorId`, and `SG-LOCAL` as `legalEntityId`. Change **Machine client secret** to `wrong-secret` and send; expect `401 TOKEN REQUEST REFUSED`. Re-select the route, set its machine scope to `account-management/internal.access`, and send; expect the same refusal.
2. **L2:** Click **Operations**, select **Client GET `/api/v1/clients`**, set **Send as → Machine client**, choose `local-account-machine`, and enter scope `client-management/internal.access`. Send (403).
3. **L3–L4:** Click the latest seeded Agent chip. In **Internal contracts**, select **User POST `/internal/v1/authorization-checks`** and click **Fill body from the active session's token**, then **Send request**. Expect `granted:true`, role `AGENT`. Click Root, fill again, and send (`ROOT_ADMIN`). Click the logged-out Agent chip from D1, fill again, and send (`granted:false`, `SESSION_TERMINATED`). This route uses a machine token to submit the active human session's claims.
4. **L5:** Select **User POST `/internal/v1/audit-events`**. In the suggested body, set `clientId` to G1 and use an unused UUID for `eventId` (the suggested one works once after reset). Keep the suggested `occurredAt` and use a fresh `idempotencyKey`. Send (201), send again unchanged (200), then change only `action` to `CLIENT_UPDATED` while keeping the body's `eventId` and `idempotencyKey` (409).
5. **L6:** Select **Client POST `/internal/v1/client-access-decisions`**. Set `clientId=G1`, `requestingActorId=Agent ID`, `legalEntityId=SG-LOCAL`, and `action=READ_ACCOUNTS`; send (`allowed:true`). Replace `requestingActorId` with the invited Agent's ID from C; send (`allowed:false`, `CLIENT_UNAVAILABLE`). Restore Agent ID, change `legalEntityId` to `SG-OTHER`, and send (`allowed:false`).
6. **L7:** Select **Client POST `/internal/v1/client-eligibility-checks`**. Use G1, Agent ID, and `SG-LOCAL`; send (`eligible:true`). Replace the client ID with unverified H3 and send (`eligible:false`, `CLIENT_INACTIVE`).
7. **L8/I3:** Select **Client POST `/internal/v1/client-lifecycle-reservations`**. Use G1, Agent ID, `SG-LOCAL`, and `leaseDurationSeconds:60`; send (201) and record **R1** `reservationId`. Send unchanged with the same key: the same reservation returns. Click **New key ↻**, send again, and record the distinct **R2** ID. While R1 is still active, click the seeded Agent chip, select **Client DELETE `/api/v1/clients/{clientId}`**, enter G1, and send (409, active reservation). If the one-minute lease expired while you navigated, acquire a new reservation and retry promptly.
8. **L9:** Back in **Internal contracts**, select **Client POST `/internal/v1/client-lifecycle-reservations/{reservationId}/release`**, enter R2 and `{"reason":"ACCOUNT_CREATION_FAILED"}`, then send (200). Re-select and release R1 (200). Acquire another reservation with a new key, record **R3**, then select **Client POST `/internal/v1/client-lifecycle-reservations/{reservationId}/commit`**, enter R3, clear the body, and send (200; a conflict may give 409). Re-select commit with the unknown ID (404).
9. **L10:** Select **Account GET `/internal/v1/client-account-summaries/{clientId}`**, enter G1, and leave `X-Legal-Entity-ID` as `SG-LOCAL`; send (200 with `activeAccountCount`). Clear that header field and send (403; the UI *omits* blank headers). Enter `SG-OTHER` and send (404).
10. **L12:** Select **Client POST `/internal/v1/client-access-decisions`**. Choose Machine client `local-client-machine`, enter scope `user-management/authorization.check`, use the L6 body, and send (401).
11. **L13:** Select **User GET `/internal/v1/clients/{clientId}/audit-events`**, enter G1, leave the preselected machine caller in place, and send (200). The response is the safe Client activity that the public G14 route reads.
12. **L11:** Select **Client POST `/internal/v1/agent-assignment-transitions`**. Use an unused `transitionId` such as `00000000-0000-4000-8000-000000000099` and Agent ID as `agentUserId`; send (200, `blockActive:true`). Select **Client GET `/internal/v1/agent-assignment-transitions/{transitionId}`** with that ID and send (200 with the remaining assignment count). Select **Client DELETE** at the same path, enter that transition ID and `{"agentUserId":"00000000-0000-4000-8000-000000000003"}`, and send (204). GET it again; `blockActive` is now `false`. This temporary block is separate from J's promotion transition and must be released before M and J.

## 11. Stop and restart services (M)

1. **M1:** Click **Overview → Stop ◼** on **User Management** and wait for **OFFLINE**. Click the seeded Agent chip. In **Operations**, send **Client GET `/api/v1/clients`** (503) and **Account GET `/api/v1/clients/{clientId}/accounts`** for G1 (503).
2. **M4/User:** On **Overview**, click **Start ↗** for User and wait for **ONLINE**. Send **Client GET `/api/v1/clients/{clientId}`** for G1 (200); its data survived.
3. **M2:** Create a fresh throwaway client while all services are online. On **Overview**, stop **Account Management** and wait for **OFFLINE**. As Agent, select **Client DELETE `/api/v1/clients/{clientId}`** for the throwaway client and send (503).
4. **M3:** Start Account and wait for **ONLINE**. Stop **Client Management** and wait for **OFFLINE**. As Agent, select **Account POST `/api/v1/accounts`**, use the valid H1 body with G1 and a new key, then send (503; no account is opened).
5. **M4/Client:** Start Client and wait for **ONLINE**. Send **Client GET `/api/v1/clients/{clientId}`** for G1 (200). All three cards should be online before promotion.

## 12. Promote the seeded Agent last (J)

Promotion changes the seeded Agent's role permanently in this lab. Complete every earlier section first. Leave at least G1 assigned to that Agent until J8.

1. **J1–J2:** Click Root. Select **User POST `/api/v1/users/{userId}/promotion-transitions`**, enter Agent ID, and send (202, status `BLOCKED`). Record `transitionId` as **T1**. Click **Internal contracts**, select **Client GET `/internal/v1/agent-assignment-transitions/{transitionId}`**, enter T1, and send; expect `blockActive:true` and `remainingAssignmentCount` at least 1.
2. **J3–J4:** Click the seeded Agent chip and attempt **Client POST `/api/v1/clients`** with a new unique email and phone (409: assignments blocked). Click Root, select **User POST `/api/v1/users/{userId}/promotion-transitions/{transitionId}/complete`**, enter Agent ID and T1, and send (409 while clients remain).
3. **J5–J7:** As Root, select **User DELETE `/api/v1/users/{userId}/promotion-transitions/{transitionId}`**, enter Agent ID and T1, and send (200). As Agent, create a new client (201; block released). As Admin, try User POST `/api/v1/users/{userId}/promotion-transitions` for Agent ID (403). As Root, try the same start route for Admin ID (403).
4. **J8:** As Root, start promotion for Agent ID again and record **T2**. Click the seeded Agent chip; select **Client GET `/api/v1/clients`** with `size=100`. For every client this Agent owns, select **Account GET `/api/v1/clients/{clientId}/accounts`**, delete every active account through **Account DELETE `/api/v1/accounts/{accountId}`**, then delete the client through **Client DELETE `/api/v1/clients/{clientId}`**. If a client delete gives 409 while an account change settles, wait briefly, use a new key, and retry. In **Internal contracts**, GET the promotion assignment transition T2 again; expect `remainingAssignmentCount:0`.
5. **J9:** Click Root. Select **User POST `/api/v1/users/{userId}/promotion-transitions/{transitionId}/complete`**, enter Agent ID and T2, and send (200). Select **User GET `/api/v1/users/{userId}`** for Agent ID and check role `ADMIN`. Choose **Agent** in **Sign in as** for a new token and send **Client GET `/api/v1/clients`** (403). The local issuer still labels this seeded identity “Agent,” but User Management now reports its promoted role.
6. To start another full manual run, use `python3 scripts/local_crm.py reset` and then `python3 scripts/local_crm.py up` from the project root. There is no database reset button in the studio.

## What the local run cannot prove

The local identity and email providers are simulations. The password-change settle route returns 409 because the local provider never leaves a change uncertain. Transaction Management is not running, so a delete blocked by transaction references cannot be reproduced. Real Cognito sign-in and TOTP, SES, IAM, Aurora failover, and AWS deployment behavior require an AWS environment.
