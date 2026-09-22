# Local CRM API examples

These commands target the running [local lab](LOCAL_TESTING.md). Set IDs from earlier responses and edit request bodies for your scenario. Change the idempotency key when sending a new mutation. The role token determines which public operations are allowed. A failed authorization or validation response is still useful for testing the error state.

```sh
TOKEN=$(curl -fsS 'http://localhost:9090/lab/token?role=root' | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
USER_ID=00000000-0000-4000-8000-000000000003
CLIENT_ID=11111111-1111-4111-8111-111111111111
ACCOUNT_ID=11111111-1111-4111-8111-111111111111
TRANSITION_ID=11111111-1111-4111-8111-111111111111
EVENT_ID=11111111-1111-4111-8111-111111111111
REQUEST_ID=11111111-1111-4111-8111-111111111111
RESERVATION_ID=11111111-1111-4111-8111-111111111111
```

## Public operations

All public operations also appear as forms in the browser workbench. Commands below include every public operation in the three versioned OpenAPI contracts.

### User · List non-deleted users, disabled ones included; Admins and root only

```sh
curl -i -X GET "http://localhost:9090/user/api/v1/users" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### User · Invite an Agent or, for root, a non-root Admin

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-f6882c58a469d7ec" \
  -H "Content-Type: application/json" \
  --data '{"firstName":"example","lastName":"example","email":"test@scrooge.local","role":"ADMIN"}'
```

### User · Read one non-deleted user; an Agent may read only themselves

```sh
curl -i -X GET "http://localhost:9090/user/api/v1/users/${USER_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### User · Update first and last name only, on oneself or a user the caller administers

```sh
curl -i -X PATCH "http://localhost:9090/user/api/v1/users/${USER_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-122b2eb4c294d699" \
  -H "Content-Type: application/json" \
  --data '{"firstName":"example","lastName":"example"}'
```

### User · Irreversibly soft-delete a pending, active or disabled user the caller administers; root is never deletable. Ends every session, keeps the email reserved and disables, never deletes, the identity-provider profile

```sh
curl -i -X DELETE "http://localhost:9090/user/api/v1/users/${USER_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-d854641b0240b2a2"
```

### User · Resend an authorized pending-user invitation

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/invitation-resends" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-70d9cf68a7141867"
```

### User · Authorize Cognito reset-code delivery for an Agent or non-root Admin

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/password-resets" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-eb1fede7353b7724"
```

### User · Disable an active user the caller administers and end every one of their sessions; root is never disableable and nobody disables themselves

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/disable" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-4732c2c1ff0fbb30"
```

### User · Re-enable a disabled user the caller administers under the same identity; no earlier session is revived, so the user must sign in again with password and TOTP

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/enable" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-00daed183b5366ed"
```

### User · Start root-authorized Agent-to-Admin handover

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/promotion-transitions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-4bf6f39ebc755b97"
```

### User · Complete a handover after Client Service reports zero assignments

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/promotion-transitions/${TRANSITION_ID}/complete" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-e678e8ea01d9e71a"
```

### User · Cancel an uncompleted Agent-to-Admin handover

```sh
curl -i -X DELETE "http://localhost:9090/user/api/v1/users/${USER_ID}/promotion-transitions/${TRANSITION_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-d8b5dfdbb0296aa4"
```

### User · Read the authenticated user's own profile

```sh
curl -i -X GET "http://localhost:9090/user/api/v1/me" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### User · Update the authenticated user's own first and last name only

```sh
curl -i -X PATCH "http://localhost:9090/user/api/v1/me" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-642fbcfc610e8590" \
  -H "Content-Type: application/json" \
  --data '{"firstName":"example","lastName":"example"}'
```

### User · Complete onboarding for the token's own pending user after verified Cognito password and TOTP setup

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/me/onboarding-completions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-f13de3c2e9901557"
```

### User · Terminate only the authenticated origin_jti session family

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/me/logout" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-c6d93dc068ccd3df"
```

### User · Start an authorized administrator email-change workflow

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/email-change-requests" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-df7d639135cf3da0" \
  -H "Content-Type: application/json" \
  --data '{"email":"test@scrooge.local"}'
```

### User · Redeem a single-use email-change verification code

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/email-change-requests/${REQUEST_ID}/verifications" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-674d6beff4ebec44" \
  -H "Content-Type: application/json" \
  --data '{"code":"example"}'
```

### User · Replace the authenticated user's password after fresh Cognito password-and-TOTP authentication

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/me/password-changes" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-926cf94b0b3bc2a8" \
  -H "Content-Type: application/json" \
  --data '{"newPassword":"example"}'
```

### User · Settle a password-change transition after a newer same-user Cognito authentication

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/me/credential-transition-completions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-e5505c303ed1fe77"
```

### User · Complete a lost-TOTP recovery after a newer verified Cognito authentication

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/me/mfa-recovery-completions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-5e77c5cdfee03b88"
```

### User · Begin a non-enumerating password reset

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/password-reset-requests" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-f82b00203b9f1685" \
  -H "Content-Type: application/json" \
  --data '{"email":"test@scrooge.local"}'
```

### User · Finalize a provider-verified, Cognito-owned password reset

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/password-reset-completions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-e595f4d6a5d76407" \
  -H "Content-Type: application/json" \
  --data '{"email":"test@scrooge.local","code":"example","newPassword":"example"}'
```

### User · Start authorized lost-TOTP recovery

```sh
curl -i -X POST "http://localhost:9090/user/api/v1/users/${USER_ID}/mfa-recoveries" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-bfa72ab7a86134e4" \
  -H "Content-Type: application/json" \
  --data '{"verificationReference":"example"}'
```

### User · Read-only administrator audit search

```sh
curl -i -X GET "http://localhost:9090/user/api/v1/audit-events" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### User · Read one sanitized audit event

```sh
curl -i -X GET "http://localhost:9090/user/api/v1/audit-events/${EVENT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### Client · Create client profile

```sh
curl -i -X POST "http://localhost:9090/client/api/v1/clients" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-de5ec4434c416514" \
  -H "Content-Type: application/json" \
  --data '{"firstName":"Jane","lastName":"Tan","dateOfBirth":"1990-01-15","gender":"Female","email":"jane.tan@example.com","phoneNumber":"+6581234567","address":"10 Marina Boulevard, Tower 2","city":"Singapore","state":"Singapore","country":"Singapore","postalCode":"018983"}'
```

### Client · List and search client profiles

```sh
curl -i -X GET "http://localhost:9090/client/api/v1/clients" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### Client · Retrieve client profile

```sh
curl -i -X GET "http://localhost:9090/client/api/v1/clients/${CLIENT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### Client · Update client profile

```sh
curl -i -X PUT "http://localhost:9090/client/api/v1/clients/${CLIENT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-a0827f235ee31c6f" \
  -H "Content-Type: application/json" \
  --data '{"recordVersion":0,"expectedVersion":0,"profileVersion":0,"firstName":"Jane","lastName":"Tan","dateOfBirth":"1990-01-15","gender":"Female","email":"jane.tan@example.com","phoneNumber":"+6581234567","address":"10 Marina Boulevard, Tower 2","city":"Singapore","state":"Singapore","country":"Singapore","postalCode":"018983"}'
```

### Client · Soft delete client profile

```sh
curl -i -X DELETE "http://localhost:9090/client/api/v1/clients/${CLIENT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-c8db99c0db9373cb"
```

### Client · Verify client profile

```sh
curl -i -X POST "http://localhost:9090/client/api/v1/clients/${CLIENT_ID}/verify" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-a96d4e389a627dd7" \
  -H "Content-Type: application/json" \
  --data '{"profileVersion":0,"expectedVersion":0}'
```

### Client · Retrieve client activity log

```sh
curl -i -X GET "http://localhost:9090/client/api/v1/clients/${CLIENT_ID}/activity" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### Account · Open a bank-account record

```sh
curl -i -X POST "http://localhost:9090/account/api/v1/accounts" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-84babb3f5f791d78" \
  -H "Content-Type: application/json" \
  --data '{"clientId":"00000000-0000-4000-8000-000000000003","accountType":"Savings","accountStatus":"Active","openingDate":"2026-09-12","initialDeposit":1250.5,"currency":"SGD","branchId":"example"}'
```

### Account · Get an active bank account (supporting endpoint)

```sh
curl -i -X GET "http://localhost:9090/account/api/v1/accounts/${ACCOUNT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

### Account · Soft-delete an account after dependency checks

```sh
curl -i -X DELETE "http://localhost:9090/account/api/v1/accounts/${ACCOUNT_ID}" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true" \
  -H "Idempotency-Key: local-guide-5d513bbb955cc3f0"
```

### Account · List active accounts for an authorized client

```sh
curl -i -X GET "http://localhost:9090/account/api/v1/clients/${CLIENT_ID}/accounts" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "X-CRM-User-Initiated: true"
```

## Internal service contracts

These routes require machine tokens. In the browser they are on the **Internal contracts** page, which requests the machine token for you. From a shell, request the corresponding local client credential and scope:

```sh
USER_MACHINE_TOKEN=$(curl -fsS -u local-client-machine:local-client-secret -d 'grant_type=client_credentials&scope=user-management/authorization.check user-management/audit-events.write user-management/audit-events.read' http://localhost:9090/oauth2/token | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
CLIENT_MACHINE_TOKEN=$(curl -fsS -u local-account-machine:local-account-secret -d 'grant_type=client_credentials&scope=client-management/internal.access' http://localhost:9090/oauth2/token | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
PROMOTION_MACHINE_TOKEN=$(curl -fsS -u local-user-machine:local-user-secret -d 'grant_type=client_credentials&scope=client-management/internal.access' http://localhost:9090/oauth2/token | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
ACCOUNT_MACHINE_TOKEN=$(curl -fsS -u local-client-machine:local-client-secret -d 'grant_type=client_credentials&scope=account-management/internal.access' http://localhost:9090/oauth2/token | python3 -c 'import json,sys; print(json.load(sys.stdin)["access_token"])')
```

### User · Obtain the current authorization decision for validated token-derived fields

```sh
curl -i -X POST "http://localhost:9090/user/internal/v1/authorization-checks" \
  -H "Authorization: Bearer ${USER_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-a596e041249ed72f" \
  -H "Content-Type: application/json" \
  --data '{"subject":"example","originJti":"example","authTime":"example","activityEligible":true,"userInitiated":true}'
```

### User · Append one immutable Account or Client audit event

```sh
curl -i -X POST "http://localhost:9090/user/internal/v1/audit-events" \
  -H "Authorization: Bearer ${USER_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-ef04238ec4e6d294" \
  -H "Content-Type: application/json" \
  --data '{"schemaVersion":1,"eventId":"00000000-0000-4000-8000-000000000003","idempotencyKey":"example","legalEntityId":"SG-LOCAL","correlationId":"example","actorId":"00000000-0000-4000-8000-000000000003","action":"example","outcome":"SUCCEEDED","occurredAt":"example"}'
```

### User · Read the safe Client audit activity for one client in this legal entity

```sh
curl -i -X GET "http://localhost:9090/user/internal/v1/clients/${CLIENT_ID}/audit-events" \
  -H "Authorization: Bearer ${USER_MACHINE_TOKEN}"
```

### Client · Decide whether an actor may access accounts for a client

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/client-access-decisions" \
  -H "Authorization: Bearer ${CLIENT_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-6f8f8ba8fe62f6bd" \
  -H "Content-Type: application/json" \
  --data '{"clientId":"00000000-0000-4000-8000-000000000003","requestingActorId":"00000000-0000-4000-8000-000000000003","legalEntityId":"SG-LOCAL","action":"READ_ACCOUNTS"}'
```

### Client · Check client eligibility for account creation

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/client-eligibility-checks" \
  -H "Authorization: Bearer ${CLIENT_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-e11abe7b38780eab" \
  -H "Content-Type: application/json" \
  --data '{"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","requestingActorId":"00000000-0000-4000-8000-000000000003","legalEntityId":"SG-LOCAL"}'
```

### Client · Acquire client lifecycle reservation

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/client-lifecycle-reservations" \
  -H "Authorization: Bearer ${CLIENT_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-94870e1576800286" \
  -H "Content-Type: application/json" \
  --data '{"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","requestingActorId":"00000000-0000-4000-8000-000000000003","legalEntityId":"SG-LOCAL","leaseDurationSeconds":30}'
```

### Client · Commit client lifecycle reservation

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/client-lifecycle-reservations/${RESERVATION_ID}/commit" \
  -H "Authorization: Bearer ${CLIENT_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-edfa224c419a02ad"
```

### Client · Release client lifecycle reservation

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/client-lifecycle-reservations/${RESERVATION_ID}/release" \
  -H "Authorization: Bearer ${CLIENT_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-646a40b307b86baf" \
  -H "Content-Type: application/json" \
  --data '{"reason":"ACCOUNT_CREATION_FAILED"}'
```

### Account · Count active accounts for Client Management's deletion guard

```sh
curl -i -X GET "http://localhost:9090/account/internal/v1/client-account-summaries/${CLIENT_ID}" \
  -H "Authorization: Bearer ${ACCOUNT_MACHINE_TOKEN}" \
  -H "X-Legal-Entity-ID: SG-LOCAL"
```

### Client · Block new assignments during promotion

```sh
curl -i -X POST "http://localhost:9090/client/internal/v1/agent-assignment-transitions" \
  -H "Authorization: Bearer ${PROMOTION_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-0d3b63b8cc2554cb" \
  -H "Content-Type: application/json" \
  --data '{"transitionId":"00000000-0000-4000-8000-000000000099","agentUserId":"00000000-0000-4000-8000-000000000003"}'
```

### Client · Read promotion assignment count

```sh
curl -i -X GET "http://localhost:9090/client/internal/v1/agent-assignment-transitions/${TRANSITION_ID}" \
  -H "Authorization: Bearer ${PROMOTION_MACHINE_TOKEN}"
```

### Client · Release promotion assignment block

```sh
curl -i -X DELETE "http://localhost:9090/client/internal/v1/agent-assignment-transitions/${TRANSITION_ID}" \
  -H "Authorization: Bearer ${PROMOTION_MACHINE_TOKEN}" \
  -H "Idempotency-Key: local-guide-abb778929e856901" \
  -H "Content-Type: application/json" \
  --data '{"agentUserId":"00000000-0000-4000-8000-000000000003"}'
```
