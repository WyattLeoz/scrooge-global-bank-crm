# Feature 1: User Management

The bank needs to control who can use the CRM, with which role, and to prove later who did what. User Management keeps CRM staff, their roles and their sessions in Aurora; Cognito only proves who is signing in. A Root Admin invites Admins, and Admins invite Agents. Every new user must set a password and enrol an authenticator app (TOTP) before the CRM activates them. Every protected request is checked against the current account and session state, and every login, logout, failed sign-in, credential change, role change and deactivation is audited.

## AWS view

![D1 User Management: AWS components and the numbered steps of the main flow](../diagrams/d1-user-management.png)

The numbered steps in the picture follow the main sequence diagram below, "Invite a user, then their first sign-in with MFA".

## Sequence diagrams

Every API call first passes the shared token and authorization checks ([S0a](../solution-view.md#s0a-every-api-call)); every audited change goes through the outbox and audit pipeline ([S0b](../solution-view.md#s0b-every-audited-change)). The diagrams below show those as notes.

User Management is both the owner of the check in S0a and a caller of it: its own `/api/**` routes run the same check in process, in `CurrentStateAuthorizationFilter`, before any controller. The frontend talks to Cognito's user-pool API directly from the browser (`USER_PASSWORD_AUTH`); it never sends a password to a CRM service, except the new password on the reset-completion route.

### Invite a user, then their first sign-in with MFA

```mermaid
%% id: f1-invite-first-sign-in
sequenceDiagram
  autonumber
  actor Admin as Admin or Root Admin
  actor Staff as New staff member
  participant FE as CRM web app
  participant Edge as Edge (CloudFront → ALB)
  participant UM as User Management
  participant Cognito as Cognito user pool
  participant PT as Pre-token Lambda
  participant Audit as Audit (S0b)

  Admin->>FE: Invite user (name, email, role)
  FE->>Edge: POST /api/v1/users + Idempotency-Key
  Edge->>UM: Forward to User Management
  Note over UM: token + authorization check (S0a)<br>Root Admin invites Admins, Admins invite Agents
  UM-)Audit: USER_CREATED
  Note over UM: One transaction: PENDING user, email reservation,<br>CREATE_USER command and audit row. Replies 202.
  UM->>Cognito: AdminCreateUser (identity dispatcher, every 5 s)
  Cognito-)Staff: Invitation email with temporary password
  Note over Staff,FE: Staff enters email and temporary password
  FE->>Cognito: InitiateAuth USER_PASSWORD_AUTH
  Cognito-->>FE: NEW_PASSWORD_REQUIRED, then MFA_SETUP
  Note over FE,Cognito: RespondToAuthChallenge with the new password,<br>AssociateSoftwareToken, VerifySoftwareToken
  FE->>Cognito: RespondToAuthChallenge MFA_SETUP
  Cognito->>PT: Pre token generation trigger adds API scopes
  Cognito-->>FE: Access and refresh tokens
  FE->>UM: POST /api/v1/me/onboarding-completions (via Edge)
  UM->>Cognito: AdminGetUser: password set, TOTP active
  UM-)Audit: USER_ONBOARDING_COMPLETED (PENDING to ACTIVE)
  FE->>UM: First protected request, e.g. GET /api/v1/me (via Edge)
  Note over UM: S0a check finds no session for this token family<br>and creates one
  UM-)Audit: LOGIN_SUCCEEDED
```

| Step | What happens | Code |
|---|---|---|
| 1 | An Admin (for an Agent) or the Root Admin (for an Admin) fills in the invite form. | `frontend/src/pages/team/InviteUserPage.tsx#InviteUserPage` |
| 2 | The app posts the new user with a fresh `Idempotency-Key`. | `frontend/src/api/userManagement.ts#inviteUser` |
| 3 | CloudFront sends `/api/*` to the internal load balancer, whose `/api/v1/users*` rule forwards to User Management. | `terraform/modules/api-edge/main.tf#aws_cloudfront_distribution` · `terraform/modules/internal-alb/main.tf#aws_lb_listener_rule` · `terraform/environments/dev/services.tf` |
| 4 | After the S0a check, the service re-checks the permission under a row lock, refuses a taken email, then writes the PENDING user, the email reservation, the `CREATE_USER` identity command and the `USER_CREATED` audit row in one transaction. It replies `202 Accepted`. A repeated key returns the first command and creates nothing. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#create` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserInvitationService.java#create` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/MutationAuthorizationService.java#authorizeCreation` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditAppendService.java#append` |
| 5 | The identity dispatcher claims the command after the commit and calls `AdminCreateUser`, with the CRM user ID as the Cognito username and the email as a verified alias. It stores the returned Cognito subject. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/IdentityCommandDispatchScheduler.java#dispatchPending` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandDispatchService.java#dispatchBatch` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#createUser` |
| 6 | Cognito itself emails the invitation and the temporary password, using the pool's invite template. The pool has no SES configuration, so this is Cognito's default sender, not SES. | `terraform/modules/cognito/main.tf#aws_cognito_user_pool` |
| 7 | The staff member signs in on the login page. The browser calls Cognito directly with `USER_PASSWORD_AUTH`. | `frontend/src/pages/auth/LoginPage.tsx#onSubmit` · `frontend/src/auth/cognito.ts#signIn` |
| 8 | Cognito asks for a new password. After `RespondToAuthChallenge`, MFA is required (`mfa_configuration = "ON"`), so it asks for `MFA_SETUP`; the app gets a TOTP secret from `AssociateSoftwareToken` and checks the first code with `VerifySoftwareToken`. | `frontend/src/auth/cognito.ts#setNewPassword` · `frontend/src/auth/cognito.ts#verifyMfaSetup` · `terraform/modules/cognito/main.tf#aws_cognito_user_pool` |
| 9 | The app completes the `MFA_SETUP` challenge, then switches the authenticator on with `SetUserMFAPreference`. | `frontend/src/auth/cognito.ts#verifyMfaSetup` |
| 10 | Cognito runs the V2 pre-token-generation Lambda, which adds the configured API scopes to the access token. It adds no custom claims; staff permissions stay in User Management's live check. | `terraform/modules/cognito/pre_token/index.py#handler` · `terraform/modules/cognito/main.tf#aws_lambda_function` |
| 11 | Cognito returns the access and refresh tokens. The app keeps them in `sessionStorage`. | `frontend/src/auth/passwordSession.tsx#completeSignIn` |
| 12 | Because this sign-in set a new password, the app completes CRM onboarding. This route is exempt from the entry check, since the user is still PENDING. | `frontend/src/api/userManagement.ts#completeOnboarding` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/OnboardingCompletionController.java#complete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CurrentStateAuthorizationFilter.java#ONBOARDING_COMPLETION_PATH` |
| 13 | User Management reads the Cognito profile fresh: same subject as the token, enabled, password no longer temporary, TOTP active. If TOTP is registered but not active it calls `AdminSetUserMFAPreference` and reads again. Otherwise it answers 409 `ONBOARDING_INCOMPLETE`. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/onboarding/OnboardingService.java#complete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#findUser` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#activateRegisteredTotp` |
| 14 | Under a row lock the user becomes ACTIVE, audited as `USER_ONBOARDING_COMPLETED` in the same transaction. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/onboarding/OnboardingActivationService.java#activate` |
| 15 | The next protected call opens the CRM session. On a later sign-in this is the app's own `GET /api/v1/me`; on the first sign-in it is whichever API call the first page makes. | `frontend/src/auth/passwordSession.tsx#completeSignIn` · `frontend/src/api/userManagement.ts#me` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/CurrentUserController.java#get` · `terraform/modules/internal-alb/main.tf#aws_lb_listener_rule` |
| 16 | The entry check finds no session for the token's `origin_jti`, locks the user, checks the account is ACTIVE and not mid credential change, and creates the session with `LOGIN_SUCCEEDED` in one transaction. The audit key is per session, so concurrent first requests log in once. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CurrentStateAuthorizationFilter.java#doFilterInternal` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckService.java#establishSession` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionLifecycleService.java#establish` |

### Disable and delete a user

```mermaid
%% id: f1-disable-delete-user
sequenceDiagram
  autonumber
  actor Admin as Admin or Root Admin
  participant FE as CRM web app
  participant UM as User Management
  participant Cognito as Cognito user pool
  participant Audit as Audit (S0b)
  actor Target as Disabled user's browser

  Note over Admin,UM: Calls pass Edge (CloudFront → ALB)
  Admin->>FE: Disable user, or Delete user
  FE->>UM: POST /api/v1/users/{id}/disable or DELETE /api/v1/users/{id}
  Note over UM: token + authorization check (S0a)<br>Admins manage Agents, only Root manages Admins
  Note over UM: One transaction: status DISABLED or DELETED,<br>every session terminated, GLOBAL_SIGN_OUT<br>then DISABLE_USER commands queued
  UM-)Audit: USER_DISABLED or USER_DELETED, with terminated session count
  UM-->>FE: 202 Accepted
  Target->>UM: Next request with the old access token
  UM-->>Target: 401 session terminated
  UM->>Cognito: AdminUserGlobalSignOut (identity dispatcher)
  UM->>Cognito: AdminDisableUser
  alt Cognito call fails
    Note over UM: Transient failures are retried by the dispatcher.<br>CRM access is already gone, because Aurora is authoritative.
  end
  Note over Cognito: Delete never calls AdminDeleteUser.<br>The profile stays disabled, the email stays reserved.
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Admin uses the user detail page's Disable or Delete action. | `frontend/src/pages/team/UserDetailPage.tsx#UserDetailPage` |
| 2 | The app sends the lifecycle route with an `Idempotency-Key`. The routes take no body, so no payload can choose a status or role. | `frontend/src/api/userManagement.ts#disableUser` · `frontend/src/api/userManagement.ts#deleteUser` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#disable` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#delete` |
| 3 | After the S0a check, the target row is locked and the permission re-checked. Disable needs an ACTIVE user. Delete accepts PENDING, ACTIVE or DISABLED and is a soft delete. Both terminate every session and queue `GLOBAL_SIGN_OUT` before `DISABLE_USER`, then write the audit row with the number of sessions ended, all in one transaction. A replayed key returns the first command and changes nothing. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#disable` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#delete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionLifecycleService.java#terminateAllForUser` |
| 4 | The service replies 202 with the command. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/dto/UserCommandResponse.java` |
| 5 | Any request from the user's browser, to any service, now fails the live check. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckService.java#check` |
| 6 | The check answers 401 because the session is terminated; the app clears its tokens. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CurrentStateAuthorizationFilter.java#doFilterInternal` · `frontend/src/auth/passwordSession.tsx#clearLocal` |
| 7 | The dispatcher calls `AdminUserGlobalSignOut` first, while the profile is still enabled, so refresh tokens are revoked too. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#signOutEverywhere` |
| 8 | It then calls `AdminDisableUser`, so the user cannot sign in to Cognito again. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#disableUser` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandDispatchService.java#dispatchBatch` |

Enable (`POST /api/v1/users/{id}/enable`) is the reverse for a DISABLED user: it queues `ENABLE_USER` and audits `USER_ENABLED`, but revives no session, so the user must sign in again with password and TOTP (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#enable`). The dispatcher skips an enable whose user is no longer ACTIVE, so a deleted user is never re-enabled in Cognito.

### Password reset

```mermaid
%% id: f1-password-reset
sequenceDiagram
  autonumber
  actor Admin as Admin or Root Admin
  actor Staff as Staff member
  participant FE as CRM web app
  participant Edge as Edge (CloudFront → ALB)
  participant UM as User Management
  participant Cognito as Cognito user pool
  participant Audit as Audit (S0b)

  alt Admin starts the reset
    Admin->>FE: Reset password on the user detail page
    FE->>Edge: POST /api/v1/users/{id}/password-resets
    Edge->>UM: Forward
    Note over UM: token + authorization check (S0a)<br>target ACTIVE or DISABLED
    UM-)Audit: PASSWORD_RESET_REQUESTED (actor is the admin)
    UM-->>FE: 202 Accepted
    UM->>Cognito: AdminResetUserPassword (identity dispatcher)
    Cognito-)Staff: Email with a reset code
  else Staff member forgot the password
    Staff->>FE: Forgot password, enter email
    FE->>Edge: POST /api/v1/password-reset-requests (no token)
    Edge->>UM: Forward
    Note over UM: Anonymous route, no S0a check.<br>Only ACTIVE or DISABLED, not Root Admin,<br>no credential change in progress
    UM->>Cognito: ForgotPassword
    UM-)Audit: PASSWORD_RESET_REQUESTED (actor is the user)
    UM-->>FE: 202 for every email
    Cognito-)Staff: Email with a reset code
  end
  Staff->>FE: Email, code and new password
  FE->>Edge: POST /api/v1/password-reset-completions (no token)
  Edge->>UM: Forward
  Note over UM: Marks a PASSWORD_RESET credential transition,<br>which blocks new sessions meanwhile
  UM->>Cognito: ConfirmForgotPassword
  alt Code and password accepted
    UM-)Audit: PASSWORD_RESET_COMPLETED, every session terminated
    UM->>Cognito: AdminUserGlobalSignOut
    UM-->>FE: 204, sign in again
  else Wrong or expired code, or unknown email
    UM-->>FE: 409 RESET_CODE_INVALID
  else Password breaks the policy
    UM-->>FE: 400 PASSWORD_POLICY_REJECTED
  else Cognito unreachable
    UM-->>FE: 503 IDENTITY_PROVIDER_UNAVAILABLE
  end
```

| Step | What happens | Code |
|---|---|---|
| 1 | An Admin starts a reset for a user they manage. | `frontend/src/pages/team/UserDetailPage.tsx#UserDetailPage` · `frontend/src/api/userManagement.ts#initiatePasswordReset` |
| 2 | The app posts the reset with an `Idempotency-Key`. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#resetPassword` |
| 3 | The `/api/v1/users/*` rule forwards to User Management. | `terraform/environments/dev/services.tf` · `terraform/modules/internal-alb/main.tf#aws_lb_listener_rule` |
| 4 | The service checks the permission and status, queues `RESET_PASSWORD` and audits `PASSWORD_RESET_REQUESTED` in one transaction. No password or code is ever stored. Starting a reset ends no session; completing it does. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/AdminPasswordResetService.java#initiate` |
| 5 | The service replies 202. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/dto/UserCommandResponse.java` |
| 6 | The dispatcher calls `AdminResetUserPassword`. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#adminResetPassword` |
| 7 | Cognito emails the user a reset code. | `terraform/modules/cognito/main.tf#aws_cognito_user_pool` |
| 8 | A staff member who forgot the password opens the forgot-password page. | `frontend/src/pages/auth/PasswordResetPages.tsx#ForgotPasswordPage` · `frontend/src/api/userManagement.ts#requestPasswordReset` |
| 9 | The app posts only the email, with no token. This route and the completion route are the only anonymous User Management routes. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/PasswordResetController.java#request` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/SecurityConfig.java` |
| 10 | The load balancer rule lists both reset paths explicitly. | `terraform/environments/dev/services.tf` |
| 11 | For an eligible user only, the service calls `ForgotPassword`. Any other email does nothing. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetService.java#request` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#requestPasswordReset` |
| 12 | It audits `PASSWORD_RESET_REQUESTED` with the user as actor. The record is written whatever Cognito answered. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetService.java#request` |
| 13 | The answer is 202 for every email, so the route cannot be used to find accounts. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/PasswordResetController.java#request` |
| 14 | Cognito emails the reset code to the verified email. | `terraform/modules/cognito/main.tf#aws_cognito_user_pool` |
| 15 | Both paths end on the reset page, where the user enters email, code and new password. | `frontend/src/pages/auth/PasswordResetPages.tsx#ResetPasswordPage` · `frontend/src/api/userManagement.ts#completePasswordReset` |
| 16 | The app posts the completion, with no token. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/PasswordResetController.java#complete` |
| 17 | The load balancer forwards it. | `terraform/environments/dev/services.tf` |
| 18 | In its own short transaction the service marks the user with a credential transition (an unknown or ineligible email gets the same 409 as a bad code), then calls `ConfirmForgotPassword` with no transaction open. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetCompletionService.java#complete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#confirmPasswordReset` |
| 19 | On success it terminates every session, clears the transition and audits `PASSWORD_RESET_COMPLETED` in one transaction. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetCompletionService.java#ResetTransitionTransaction` |
| 20 | It then calls `AdminUserGlobalSignOut` directly, not through the outbox. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/cognito/CognitoIdentityProviderAdapter.java#signOutEverywhere` |
| 21 | The app sends the user back to the login page. | `frontend/src/pages/auth/PasswordResetPages.tsx#ResetPasswordPage` |
| 22 | A bad code clears the transition and answers 409. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/Problem.java#RESET_CODE_INVALID` |
| 23 | A rejected password clears the transition and answers 400. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/Problem.java#PASSWORD_POLICY_REJECTED` |
| 24 | A Cognito failure answers 503. The transition stays until a later attempt or the reconciliation command clears it. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/Problem.java#IDENTITY_PROVIDER_UNAVAILABLE` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/CredentialTransitionReconciliationService.java#reconcile` |

### Promote an Agent, with client handover

Only the Root Admin promotes, and only an ACTIVE Agent. The Agent's clients must first move to another Agent, because an Admin owns no clients. User Management and Client Management forward the Root Admin's own token to each other for this handover.

```mermaid
%% id: f1-promotion-handover
sequenceDiagram
  autonumber
  actor Root as Root Admin
  participant FE as CRM web app
  participant UM as User Management
  participant CM as Client Management
  participant Audit as Audit (S0b)

  Note over Root,UM: Calls pass Edge (CloudFront → ALB)
  Root->>FE: Start promotion on the Agent's page
  FE->>UM: POST /api/v1/users/{id}/promotion-transitions
  Note over UM: token + authorization check (S0a)<br>Root Admin only, target is an ACTIVE Agent
  UM-)Audit: USER_PROMOTION_STARTED
  UM->>CM: POST /internal/v1/promotion-transitions/{tid} (Root token)
  CM->>UM: GET /api/v1/users/{id}/promotion-transitions/current
  UM-->>CM: Promotion intent
  Note over CM: Root re-checked live (S0a).<br>New client assignments to the Agent are blocked.
  CM-->>UM: Block active, remaining client count
  UM-->>FE: 202, transition with remaining count
  FE->>UM: GET /api/v1/users, pages of 100 (receiving Agent list)
  UM-->>FE: User pages (the page keeps active Agents)
  Root->>FE: Choose the receiving Agent
  FE->>UM: POST .../promotion-transitions/{tid}/client-transfers
  Note over UM: Saved as TRANSFERRING with an operation ID
  UM->>CM: POST /internal/v1/promotion-transitions/{tid}/client-transfers
  CM->>CM: Move every client to the receiver in one transaction
  CM-->>UM: Transferred count, 0 remaining
  UM-)Audit: USER_PROMOTION_CLIENTS_TRANSFERRED
  FE->>UM: POST .../promotion-transitions/{tid}/complete
  UM->>CM: GET /internal/v1/promotion-transitions/{tid}
  CM-->>UM: Ready for promotion or not
  alt Ready
    UM-)Audit: USER_ROLE_CHANGED (AGENT to ADMIN)
    UM-->>FE: 200 COMPLETED
  else Clients remain
    UM-->>FE: 409 PROMOTION_CONFLICT
  else Client Management unreachable
    UM-->>FE: 503 CLIENT_TRANSITION_UNAVAILABLE
  end
```

| Step | What happens | Code |
|---|---|---|
| 1 | The Root Admin opens the Agent's page and starts the handover. | `frontend/src/pages/team/PromotionHandover.tsx#PromotionHandover` |
| 2 | The app posts the start with an `Idempotency-Key`. | `frontend/src/api/userManagement.ts#startPromotion` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#startPromotion` |
| 3 | The service checks the permission and status, creates the transition and audits `USER_PROMOTION_STARTED` in one transaction. An open transition for the same Agent is returned instead of a second one. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#start` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/UserPermissionPolicy.java` |
| 4 | It asks Client Management to block new assignments, forwarding the Root Admin's bearer token. Calls time out after 2 seconds. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#refresh` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/client/HttpClientTransitionAdapter.java#blockAssignments` |
| 5 | Client Management reads the promotion intent back from User Management with the same token. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientPromotionController.java#block` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/promotion/DelegatedPromotionIntentAdapter.java#current` |
| 6 | User Management returns the current transition and role. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#currentPromotion` |
| 7 | Client Management re-checks the Root live, blocks new assignments to the Agent and reports how many clients remain. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/promotion/ClientPromotionService.java#block` |
| 8 | User Management records the block and returns the transition. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#refresh` |
| 9 | The page loads the user directory to offer receiving Agents. | `frontend/src/pages/team/useAgentDirectory.ts#useAgentDirectory` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#list` |
| 10 | The directory comes back and the page keeps active Agents only. | `frontend/src/pages/team/PromotionHandover.tsx#PromotionHandover` |
| 11 | The Root Admin picks the receiver. | `frontend/src/pages/team/PromotionHandover.tsx#PromotionHandover` |
| 12 | The app posts the transfer. User Management checks the receiver is an ACTIVE Agent and not the Agent being promoted, and saves the TRANSFERRING intent with a fresh operation ID before calling out. | `frontend/src/api/userManagement.ts#transferPromotionClients` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#transferPromotionClients` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#transferClients` |
| 13 | It asks Client Management to move the clients. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/client/HttpClientTransitionAdapter.java#transferAssignments` |
| 14 | Client Management re-checks the Root and the intent (receiver and operation ID must match), then moves every non-deleted client in one transaction. A replay with the same operation ID moves nothing again. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientPromotionController.java#transfer` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/promotion/ClientPromotionService.java#transfer` · `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/infrastructure/promotion/PromotionOwnershipTransferStore.java#transfer` |
| 15 | It reports the number moved and that none remain. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/domain/promotion/ClientPromotionService.java#TransferState` |
| 16 | User Management records the count and audits `USER_PROMOTION_CLIENTS_TRANSFERRED`. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#transferClients` |
| 17 | The Root Admin completes the promotion. | `frontend/src/api/userManagement.ts#completePromotion` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/UserController.java#completePromotion` |
| 18 | User Management marks the transition COMPLETING and asks Client Management for the current state. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#complete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/client/HttpClientTransitionAdapter.java#findTransition` |
| 19 | Client Management answers whether the block is active and no clients remain. | `services/client-management/src/main/java/com/scrooge/crm/clientmanagement/api/ClientPromotionController.java#current` |
| 20 | If ready, the role changes to ADMIN and `USER_ROLE_CHANGED` is audited in one transaction. Sessions are not ended; the next request's live check reads the new role. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#complete` |
| 21 | The app shows the completed promotion. | `frontend/src/pages/team/PromotionHandover.tsx#PromotionHandover` |
| 22 | If clients remain, the block state is saved and the answer is 409. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/Problem.java#PROMOTION_CONFLICT` |
| 23 | Any failed or unexpected Client Management answer is 503. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/client/HttpClientTransitionAdapter.java#unavailable` |

Cancel (`DELETE /api/v1/users/{id}/promotion-transitions/{tid}`) lifts the block in Client Management and audits `USER_PROMOTION_CANCELLED` (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#cancel`). Demotion (`POST /api/v1/users/{id}/demotions`) releases the completed handover, ends the user's sessions and audits `USER_ROLE_CHANGED` (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserDemotionService.java#demote`). Moving a single client outside a promotion is Client Management's reassignment route, part of Feature 2.

Dev configuration gap: the handover's base URL comes from `CLIENT_MANAGEMENT_BASE_URL` (`services/user-management/src/main/resources/application.yml`), and `terraform/environments/dev/services.tf` does not set it for User Management. It falls back to `http://localhost:8080`, which inside the task is User Management itself, so steps 4, 13 and 18 cannot reach Client Management on dev and the handover answers 503.

### Logout and session end

```mermaid
%% id: f1-logout-session-end
sequenceDiagram
  autonumber
  actor Staff as Staff member
  participant FE as CRM web app
  participant UM as User Management
  participant DB as Aurora (user_management)
  participant Rec as Session-end recorder (in UM)
  participant Audit as Audit (S0b)

  Note over FE,UM: Calls pass Edge (CloudFront → ALB)
  alt Staff signs out
    Staff->>FE: Sign out
    FE->>UM: POST /api/v1/me/logout + Idempotency-Key
    Note over UM: Exempt from the entry filter. The service runs<br>the S0a check itself, with no activity
    UM->>DB: Terminate this session
    UM-)Audit: LOGOUT_SUCCEEDED
    UM-->>FE: 204
    FE->>FE: Drop tokens from sessionStorage
  else Tab closed or navigated away
    FE-)UM: pagehide: POST /api/v1/me/session/page-hidden (keepalive)
    UM->>DB: Set page_hidden_at on a still-valid session
    UM-->>FE: 204, always
    Note over UM,DB: Ends nothing. Any later request on the<br>session clears the mark, so a reload is not a close.
  end
  loop Every 60 s on every task
    Rec->>DB: Claim sessions past 30 min idle or 8 h total (SKIP LOCKED)
    Rec-)Audit: SESSION_ENDED: PAGE_CLOSED, INACTIVITY_TIMEOUT or ABSOLUTE_TIMEOUT
  end
  FE->>UM: Any request after a deadline
  UM-->>FE: 401, the app signs out locally
```

| Step | What happens | Code |
|---|---|---|
| 1 | The staff member clicks Sign out. | `frontend/src/components/layout/AppShell.tsx#handleSignOut` |
| 2 | The app posts the logout with an `Idempotency-Key`. | `frontend/src/auth/passwordSession.tsx#signOut` · `frontend/src/api/userManagement.ts#logout` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/CurrentUserController.java#logout` |
| 3 | The service runs the check without counting activity (a first-request logout first establishes the session), confirms the session is the caller's, and terminates it. A repeat for an already-ended session is accepted. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/LogoutService.java#logout` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/MutationAuthorizationService.java#authorizeOwnLogout` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionLifecycleService.java#terminate` |
| 4 | `LOGOUT_SUCCEEDED` is audited in the same transaction, keyed per session, so it happens once. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/LogoutService.java#logout` |
| 5 | The service answers 204. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/CurrentUserController.java#logout` |
| 6 | The app removes its tokens and cached data. It does not call Cognito to revoke the refresh token; the terminated CRM session is what stops access, since a refreshed token keeps the same `origin_jti`. | `frontend/src/auth/passwordSession.tsx#clearLocal` |
| 7 | On `pagehide` (not a back/forward-cache hide) the app sends a `keepalive` fetch with the bearer token. This runs on main: the password-flow session provider registers it while signed in. | `frontend/src/auth/pageHide.ts#watchPageHide` · `frontend/src/auth/passwordSession.tsx#SessionProvider` |
| 8 | The service marks the session only if it is still valid for this token. The route is exempt from the entry check, so it can neither create nor extend a session. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/CurrentUserController.java#pageHidden` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/PageHiddenService.java#markPageHidden` |
| 9 | The answer is 204 whatever happened, because the page is gone. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/api/CurrentUserController.java#pageHidden` |
| 10 | Every minute, each task claims up to 100 sessions per batch whose inactivity (30 minutes) or absolute (8 hours) deadline has passed. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/SessionEndRecordingScheduler.java#recordEnded` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionEndRecorder.java#recordBatch` · `services/user-management/src/main/resources/application.yml` |
| 11 | Each gets one `SESSION_ENDED`, dated at the page-hidden mark if there is one, otherwise at the deadline that came first. Logged-out and terminated sessions are not recorded again. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionEndRecorder.java#endOf` |
| 12 | A request after a deadline fails the live check. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/authorization/AuthorizationCheckService.java#check` |
| 13 | The 401 makes the app clear its tokens and show the sign-in page. | `frontend/src/auth/passwordSession.tsx#clearLocal` |

### Failed sign-in from the Cognito log

```mermaid
%% id: f1-failed-sign-in
sequenceDiagram
  autonumber
  actor Staff as Staff member
  participant FE as CRM web app
  participant Cognito as Cognito user pool
  participant Log as User-activity log (CloudWatch Logs)
  participant Fn as sign-in-events Lambda
  participant Q as sign-in-events queue (SQS)
  participant UM as User Management
  participant Audit as Audit (S0b)

  Staff->>FE: Wrong password or TOTP code
  FE->>Cognito: InitiateAuth or RespondToAuthChallenge
  Cognito-->>FE: NotAuthorizedException or CodeMismatchException
  Cognito-)Log: userAuthEvents record, SignIn Fail (threat protection, audit only)
  Log-)Fn: Subscription filter: eventType SignIn and eventResponse Fail
  Fn->>Q: SendMessage: eventId, userName, creationDate, challenges, riskDecision
  alt SendMessage fails
    Note over Fn: Handler raises, so the invocation is retried
  end
  UM->>Q: ReceiveMessage, short poll every 30 s
  Q-->>UM: Up to 10 messages
  alt userName is a CRM user ID
    UM-)Audit: LOGIN_FAILED, reason code, key login-failed:eventId
    UM->>Q: DeleteMessage
  else No such CRM user
    UM->>Q: DeleteMessage, nothing to record
  else Message unreadable
    Note over UM,Q: Left on the queue. After 5 receives it moves<br>to the dead-letter queue and the alarm fires
  else Database unavailable
    Note over UM,Q: Left on the queue, retried after<br>the 300 s visibility timeout
  end
```

| Step | What happens | Code |
|---|---|---|
| 1 | The staff member types a wrong password or code. | `frontend/src/pages/auth/LoginPage.tsx#onSubmit` |
| 2 | The browser calls Cognito directly. | `frontend/src/auth/cognito.ts#signIn` · `frontend/src/auth/cognito.ts#answerTotp` |
| 3 | Cognito refuses. The app shows one generic message for a wrong email or password. | `frontend/src/auth/cognito.ts#friendlyErrors` |
| 4 | The pool is on the Plus tier with threat protection in audit-only mode, so it scores and logs every sign-in but never blocks one. The log goes to a KMS-encrypted log group kept 30 days. | `terraform/modules/cognito/main.tf#aws_cognito_log_delivery_configuration` · `terraform/modules/cognito/main.tf#aws_cloudwatch_log_group` |
| 5 | A subscription filter passes only failed `SignIn` events to the Lambda. | `terraform/environments/dev/sign-in-events.tf#aws_cloudwatch_log_subscription_filter` · `terraform/environments/dev/sign-in-events.tf#aws_lambda_permission` |
| 6 | The Lambda decodes the batch and sends one message per failure with six fields only; IP address, device and location stay in the log group. Free text that is not a Cognito token is dropped. A failed send raises, so the invocation fails and is retried; an errors alarm watches the Lambda. | `lambdas/sign-in-events/sign_in_events/handler.py#handler` · `lambdas/sign-in-events/sign_in_events/handler.py#_failed_sign_in` · `terraform/environments/dev/sign-in-events.tf#aws_lambda_function` · `terraform/environments/dev/observability.tf#sign_in_events_errors` |
| 7 | Each User Management task polls the queue every 30 seconds (short polls, up to 10 receives a run). | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/signin/SignInEventPoller.java#poll` · `terraform/environments/dev/services.tf` |
| 8 | Up to 10 messages come back per receive. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/signin/SignInEventPoller.java#MAX_MESSAGES` |
| 9 | For a known user, `LOGIN_FAILED` is appended with outcome FAILED, dated at Cognito's `creationDate`, with reason `PASSWORD_INCORRECT`, `MFA_CODE_INCORRECT`, `BLOCKED_BY_RISK` or `SIGN_IN_FAILED`. The key makes a redelivery converge on one record. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/signin/SignInEventPoller.java#handle` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/FailedSignInAuditService.java#record` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/FailedSignInAuditService.java#reasonCode` |
| 10 | The message is deleted once recorded. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/signin/SignInEventPoller.java#handle` |
| 11 | An attempt against an unknown account has nobody to record it against, so the message is deleted. | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/FailedSignInAuditService.java#record` |

Unreadable messages reach the dead-letter queue after 5 receives (`terraform/modules/sqs/main.tf#aws_sqs_queue`), where `terraform/environments/dev/observability.tf#sign_in_events_dead_letter` alarms. Nothing a browser says can create a `LOGIN_FAILED` record.

## Audit actions

All are emitted by User Management through `AuditAppendService` into its audit outbox, in the same transaction as the change, and delivered by S0b. The list is `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditAction.java`.

| Action | When | Where emitted |
|---|---|---|
| `USER_CREATED` | An admin invites a user; also the Root bootstrap and the dev staff seed | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserInvitationService.java#create` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/bootstrap/RootBootstrapService.java#bootstrap` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/StaffSeedService.java#seed` |
| `USER_INVITATION_RESENT` | An admin resends a PENDING user's invitation | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserInvitationService.java#resend` |
| `USER_ONBOARDING_COMPLETED` | A PENDING user with a set password and active TOTP becomes ACTIVE | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/onboarding/OnboardingActivationService.java#activate` |
| `LOGIN_SUCCEEDED` | The first protected request of a token family creates the CRM session | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionLifecycleService.java#establish` |
| `LOGIN_FAILED` | Cognito's log reports a failed sign-in for a CRM user | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/FailedSignInAuditService.java#record` |
| `LOGOUT_SUCCEEDED` | The user signs out | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/LogoutService.java#logout` |
| `SESSION_ENDED` | A session passed its inactivity or absolute deadline, or its page closed | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/session/SessionEndRecorder.java#recordBatch` |
| `PASSWORD_CHANGED` | A signed-in user changes their own password | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordChangeService.java#change` |
| `PASSWORD_RESET_REQUESTED` | An admin starts a reset, or a user asks for one | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/AdminPasswordResetService.java#initiate` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetService.java#request` |
| `PASSWORD_RESET_COMPLETED` | Cognito accepted the reset code and new password | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/PasswordResetCompletionService.java#ResetTransitionTransaction` |
| `CREDENTIAL_TRANSITION_RECONCILIATION_REQUESTED` | An operator clears a credential change left uncertain | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/CredentialTransitionReconciliationService.java#reconcile` |
| `USER_PROFILE_UPDATED` | A user's name is changed, by themselves or an admin | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserProfileService.java#rename` |
| `USER_EMAIL_CHANGE_REQUESTED` | An email change is requested; a code goes to the new address by SES | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeRequestService.java#request` |
| `USER_EMAIL_CHANGE_ACTIVATED` | The code is verified and Cognito takes the new email | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeVerificationService.java#verify` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/emailchange/EmailChangeFinalisationService.java#succeed` |
| `USER_PROMOTION_STARTED` | The Root Admin starts an Agent's promotion | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#start` |
| `USER_PROMOTION_CLIENTS_TRANSFERRED` | Client Management confirmed the bulk client move | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#transferClients` |
| `USER_PROMOTION_CANCELLED` | The Root Admin cancels an open handover | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#cancel` |
| `USER_ROLE_CHANGED` | A promotion completes (AGENT to ADMIN) or the Root Admin demotes an Admin | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/promotion/PromotionService.java#complete` · `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserDemotionService.java#demote` |
| `USER_DISABLED` | An admin disables a user | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#disable` |
| `USER_ENABLED` | An admin re-enables a user | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#enable` |
| `USER_DELETED` | An admin soft-deletes a user | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java#delete` |
| `MFA_RECOVERY_STARTED` | An admin removes a lost authenticator after checking identity | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/MfaRecoveryService.java#start` |
| `MFA_RECOVERY_COMPLETED` | The user enrols a new authenticator | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/credential/MfaRecoveryCompletionService.java#complete` |
| `AUDIT_EVENT_REDRIVEN` | An admin redrives a failed audit delivery | `services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/audit/AuditRedriveService.java#redrive` |

## NFR notes

- **Availability: Cognito is off the request path for changes.** Invite, disable, delete, enable and admin reset commit locally and answer 202; the identity dispatcher reaches Cognito afterwards and retries, so a Cognito outage delays the Cognito side but loses nothing (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandDispatchService.java#dispatchBatch`). User Management runs two tasks on dev (`terraform/modules/ecs-service/main.tf#aws_ecs_service`), and every task runs the identity, audit and notification dispatchers (`terraform/environments/dev/services.tf`); the claim protocol makes concurrent dispatchers safe.
- **Availability: fail closed.** If the live check cannot complete, the request is refused with 503, never allowed on stale permissions (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CurrentStateAuthorizationFilter.java#doFilterInternal`). The promotion handover calls time out after 2 seconds and also answer 503 (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/client/HttpClientTransitionAdapter.java`).
- **Security: a valid token is not access.** Tokens are checked for `token_use = access` and the human `client_id` (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/security/CognitoAccessTokenValidator.java`), then every request reads the account status and session from Aurora. A disable or delete therefore takes effect on the next request, before Cognito has been told.
- **Security: MFA and sign-in.** TOTP is mandatory and only admins create users (`terraform/modules/cognito/main.tf#aws_cognito_user_pool`: `mfa_configuration = "ON"`, `allow_admin_create_user_only = true`, 12-character password policy). The app client hides whether a user exists (`terraform/modules/cognito/main.tf#aws_cognito_user_pool_client`), and the anonymous reset routes answer the same for any email. Staff sign in with `USER_PASSWORD_AUTH` over HTTPS, not SRP.
- **Security: secrets and personal data.** Passwords and reset codes never enter the identity outbox or the audit payload (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/identity/IdentityCommandType.java`). The failed sign-in path forwards six fields; the IP address and device stay in the 30-day log group (`lambdas/sign-in-events/sign_in_events/handler.py#_failed_sign_in`).
- **Consistency: one transaction per change.** The local change, its identity command and its audit row commit together or not at all (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/domain/user/UserLifecycleService.java`). Idempotency keys make retries safe: a replayed invite or disable returns the first command, login and logout are keyed per session, and failed sign-ins are keyed by Cognito's event ID.
- **Consistency: best effort for failed sign-ins.** Cognito's log delivery is best effort and attempts against unknown emails are dropped, so `LOGIN_FAILED` is not a complete record of every attempt (`terraform/environments/dev/sign-in-events.tf`).
- **Scalability.** Invitations and reset codes go out through Cognito's default email sender, because the pool has no SES email configuration (`terraform/modules/cognito/main.tf#aws_cognito_user_pool`); AWS caps that sender at a low daily volume, so a bulk invite needs SES first. The only throttle on the anonymous reset routes is the WAF rule of 2,000 requests per IP per 5 minutes across the site (`terraform/modules/api-edge/main.tf#aws_wafv2_web_acl`), plus Cognito's own quotas. The session-end sweep handles up to 2,000 sessions a minute per task (`services/user-management/src/main/java/com/scrooge/crm/usermanagement/infrastructure/dispatch/SessionEndRecordingScheduler.java#MAX_BATCHES_PER_RUN`).
