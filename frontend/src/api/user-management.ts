// Typed wrappers for the public User Management operations.
//
// Paths are surface-relative (`/v1/...`); the transport composes them once against the `/api` base.
// The same-origin router (dev proxy, static host, or the production gateway — see
// scripts/service-routing.mjs) sends `/me`, `/users`, `/audit-events` and the public password-reset
// routes to User Management and the client/account/transaction routes to Client Management.
//
// The generated contract types are a type-only dependency regenerated from
// services/user-management/openapi/user-management-v1.yaml; never hand-write or edit them.

import { request } from './http';
import type { components } from './generated/user-management';

type Schemas = components['schemas'];

export type UserRole = Schemas['UserRole'];
export type AccountStatus = Schemas['AccountStatus'];
export type UserResponse = Schemas['UserResponse'];
export type UserPage = Schemas['UserPage'];
export type CreateUserRequest = Schemas['CreateUserRequest'];
export type UpdateUserNameRequest = Schemas['UpdateUserNameRequest'];
export type UserCommandResponse = Schemas['UserCommandResponse'];
export type PromotionTransitionResponse = Schemas['PromotionTransitionResponse'];
export type ClientTransferResponse = Schemas['ClientTransferResponse'];
export type CurrentPromotionResponse = Schemas['CurrentPromotionResponse'];
export type RequestEmailChangeRequest = Schemas['RequestEmailChangeRequest'];
export type EmailChangeRequestResponse = Schemas['EmailChangeRequestResponse'];
export type VerificationCodeRequest = Schemas['VerificationCodeRequest'];
export type PasswordResetRequest = Schemas['PasswordResetRequest'];
export type PasswordResetCompletionRequest = Schemas['PasswordResetCompletionRequest'];
export type MfaRecoveryRequest = Schemas['MfaRecoveryRequest'];
export type MfaRecoveryResponse = Schemas['MfaRecoveryResponse'];
export type MfaRecoveryStatusResponse = Schemas['MfaRecoveryStatusResponse'];
export type CurrentEmailChangeResponse = Schemas['CurrentEmailChangeResponse'];
export type PasswordChangeRequest = Schemas['PasswordChangeRequest'];
export type AuditEventResponse = Schemas['AuditEventResponse'];
export type AuditEventPage = Schemas['AuditEventPage'];
export type UserProblem = Schemas['Problem'];

export type UserHttpMethod = 'GET' | 'POST' | 'PATCH' | 'DELETE';

export interface UserOperationSpec {
  operationId: string;
  method: UserHttpMethod;
  /** Surface-relative path, e.g. `/v1/me` — never includes `/api`. */
  path: string;
  /** `true` when the frozen contract requires an `Idempotency-Key` header. */
  idempotencyKey: boolean;
  /** Success status per the frozen contract, to keep 200/202/204 distinct. */
  successStatus: 200 | 202 | 204;
}

/**
 * Canonical coverage manifest for the public User Management operations.
 *
 * Note: `completePromotionTransition` and `cancelPromotionTransition` require no `Idempotency-Key`
 * in the controller even though the OpenAPI document lists one for complete; the controller is
 * treated as authoritative here (see task 01's reconciliation note).
 */
export const USER_MANAGEMENT_OPERATIONS: readonly UserOperationSpec[] = [
  { operationId: 'demoteUser', method: 'POST', path: '/v1/users/{userId}/demotions', idempotencyKey: true, successStatus: 204 },
  { operationId: 'getMfaRecoveryStatus', method: 'GET', path: '/v1/me/mfa-recovery-status', idempotencyKey: false, successStatus: 200 },
  { operationId: 'getMyEmailChangeRequest', method: 'GET', path: '/v1/me/email-change-request', idempotencyKey: false, successStatus: 200 },
  {
    operationId: 'getCurrentPromotionTransition',
    method: 'GET',
    path: '/v1/users/{userId}/promotion-transitions/current',
    idempotencyKey: false,
    successStatus: 200,
  },
  {
    operationId: 'refreshPromotionTransition',
    method: 'POST',
    path: '/v1/users/{userId}/promotion-transitions/{transitionId}/refresh',
    idempotencyKey: false,
    successStatus: 200,
  },
  { operationId: 'getMyProfile', method: 'GET', path: '/v1/me', idempotencyKey: false, successStatus: 200 },
  { operationId: 'updateMyName', method: 'PATCH', path: '/v1/me', idempotencyKey: true, successStatus: 200 },
  { operationId: 'logoutCurrentSession', method: 'POST', path: '/v1/me/logout', idempotencyKey: true, successStatus: 204 },
  { operationId: 'markSessionPageHidden', method: 'POST', path: '/v1/me/session/page-hidden', idempotencyKey: false, successStatus: 204 },
  { operationId: 'completeOnboarding', method: 'POST', path: '/v1/me/onboarding-completions', idempotencyKey: true, successStatus: 200 },
  { operationId: 'changeMyPassword', method: 'POST', path: '/v1/me/password-changes', idempotencyKey: false, successStatus: 204 },
  {
    operationId: 'completeCredentialTransition',
    method: 'POST',
    path: '/v1/me/credential-transition-completions',
    idempotencyKey: false,
    successStatus: 204,
  },
  {
    operationId: 'completeMfaRecovery',
    method: 'POST',
    path: '/v1/me/mfa-recovery-completions',
    idempotencyKey: false,
    successStatus: 204,
  },
  { operationId: 'listUsers', method: 'GET', path: '/v1/users', idempotencyKey: false, successStatus: 200 },
  { operationId: 'createUser', method: 'POST', path: '/v1/users', idempotencyKey: true, successStatus: 202 },
  { operationId: 'getUser', method: 'GET', path: '/v1/users/{userId}', idempotencyKey: false, successStatus: 200 },
  { operationId: 'updateUserName', method: 'PATCH', path: '/v1/users/{userId}', idempotencyKey: true, successStatus: 200 },
  {
    operationId: 'resendInvitation',
    method: 'POST',
    path: '/v1/users/{userId}/invitation-resends',
    idempotencyKey: true,
    successStatus: 202,
  },
  { operationId: 'disableUser', method: 'POST', path: '/v1/users/{userId}/disable', idempotencyKey: true, successStatus: 202 },
  { operationId: 'enableUser', method: 'POST', path: '/v1/users/{userId}/enable', idempotencyKey: true, successStatus: 202 },
  { operationId: 'deleteUser', method: 'DELETE', path: '/v1/users/{userId}', idempotencyKey: true, successStatus: 202 },
  {
    operationId: 'initiatePasswordReset',
    method: 'POST',
    path: '/v1/users/{userId}/password-resets',
    idempotencyKey: true,
    successStatus: 202,
  },
  {
    operationId: 'startMfaRecovery',
    method: 'POST',
    path: '/v1/users/{userId}/mfa-recoveries',
    idempotencyKey: true,
    successStatus: 202,
  },
  {
    operationId: 'startPromotionTransition',
    method: 'POST',
    path: '/v1/users/{userId}/promotion-transitions',
    idempotencyKey: true,
    successStatus: 202,
  },
  {
    operationId: 'completePromotionTransition',
    method: 'POST',
    path: '/v1/users/{userId}/promotion-transitions/{transitionId}/complete',
    idempotencyKey: false,
    successStatus: 200,
  },
  {
    operationId: 'transferPromotionClients',
    method: 'POST',
    path: '/v1/users/{userId}/promotion-transitions/{transitionId}/client-transfers',
    idempotencyKey: false,
    successStatus: 200,
  },
  {
    operationId: 'cancelPromotionTransition',
    method: 'DELETE',
    path: '/v1/users/{userId}/promotion-transitions/{transitionId}',
    idempotencyKey: false,
    successStatus: 200,
  },
  {
    operationId: 'requestEmailChange',
    method: 'POST',
    path: '/v1/users/{userId}/email-change-requests',
    idempotencyKey: true,
    successStatus: 202,
  },
  {
    operationId: 'verifyEmailChange',
    method: 'POST',
    path: '/v1/users/{userId}/email-change-requests/{requestId}/verifications',
    idempotencyKey: false,
    successStatus: 202,
  },
  {
    operationId: 'requestPasswordReset',
    method: 'POST',
    path: '/v1/password-reset-requests',
    idempotencyKey: false,
    successStatus: 202,
  },
  {
    operationId: 'completePasswordReset',
    method: 'POST',
    path: '/v1/password-reset-completions',
    idempotencyKey: false,
    successStatus: 204,
  },
  { operationId: 'listAuditEvents', method: 'GET', path: '/v1/audit-events', idempotencyKey: false, successStatus: 200 },
  { operationId: 'getAuditEvent', method: 'GET', path: '/v1/audit-events/{eventId}', idempotencyKey: false, successStatus: 200 },
];

export const USER_MANAGEMENT_OPERATION_COUNT = USER_MANAGEMENT_OPERATIONS.length;

export function userOperationById(operationId: string): UserOperationSpec {
  const found = USER_MANAGEMENT_OPERATIONS.find((operation) => operation.operationId === operationId);
  if (!found) throw new Error(`Unknown User Management operation: ${operationId}`);
  return found;
}

/** The surface-relative path with `{param}` placeholders replaced by their caller-supplied values. */
export function userOperationPath(operationId: string, params: Record<string, string> = {}): string {
  return userOperationById(operationId).path.replace(/\{(\w+)\}/g, (_match, name: string) => {
    const value = params[name];
    if (value === undefined) throw new Error(`Missing path parameter "${name}" for ${operationId}`);
    return encodeURIComponent(value);
  });
}

/** Readable wrappers for the public User Management operations, grouped by resource. */
export const userManagement = {
  me: {
    emailChangeRequest: () => request<CurrentEmailChangeResponse>(userOperationPath('getMyEmailChangeRequest')),
    mfaRecoveryStatus: () => request<MfaRecoveryStatusResponse>(userOperationPath('getMfaRecoveryStatus'), { invalidateSession: false }),
    profile: (signal?: AbortSignal) => request<UserResponse>(userOperationPath('getMyProfile'), { signal, invalidateSession: false }),

    updateName: (body: UpdateUserNameRequest, idempotencyKey: string) =>
      request<UserResponse>(userOperationPath('updateMyName'), { method: 'PATCH', body, idempotencyKey, userInitiated: true }),

    logout: (idempotencyKey: string) =>
      request<void>(userOperationPath('logoutCurrentSession'), { method: 'POST', idempotencyKey, userInitiated: true }),

    completeOnboarding: (idempotencyKey: string) =>
      request<UserResponse>(userOperationPath('completeOnboarding'), { method: 'POST', idempotencyKey, userInitiated: true }),

    changePassword: (body: PasswordChangeRequest) =>
      request<void>(userOperationPath('changeMyPassword'), { method: 'POST', body, userInitiated: true }),

    completeCredentialTransition: () =>
      request<void>(userOperationPath('completeCredentialTransition'), { method: 'POST', userInitiated: true }),

    completeMfaRecovery: () => request<void>(userOperationPath('completeMfaRecovery'), { method: 'POST', userInitiated: true }),
  },

  users: {
    list: (page: number, size: number) => request<UserPage>(userOperationPath('listUsers'), { query: { page, size } }),

    create: (body: CreateUserRequest, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('createUser'), { method: 'POST', body, idempotencyKey, userInitiated: true }),

    get: (userId: string) => request<UserResponse>(userOperationPath('getUser', { userId })),

    updateName: (userId: string, body: UpdateUserNameRequest, idempotencyKey: string) =>
      request<UserResponse>(userOperationPath('updateUserName', { userId }), {
        method: 'PATCH',
        body,
        idempotencyKey,
        userInitiated: true,
      }),

    resendInvitation: (userId: string, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('resendInvitation', { userId }), {
        method: 'POST',
        idempotencyKey,
        userInitiated: true,
      }),

    disable: (userId: string, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('disableUser', { userId }), {
        method: 'POST',
        idempotencyKey,
        userInitiated: true,
      }),

    enable: (userId: string, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('enableUser', { userId }), {
        method: 'POST',
        idempotencyKey,
        userInitiated: true,
      }),

    remove: (userId: string, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('deleteUser', { userId }), { method: 'DELETE', idempotencyKey, userInitiated: true }),

    resetPassword: (userId: string, idempotencyKey: string) =>
      request<UserCommandResponse>(userOperationPath('initiatePasswordReset', { userId }), {
        method: 'POST',
        idempotencyKey,
        userInitiated: true,
      }),

    startMfaRecovery: (userId: string, body: MfaRecoveryRequest, idempotencyKey: string) =>
      request<MfaRecoveryResponse>(userOperationPath('startMfaRecovery', { userId }), {
        method: 'POST',
        body,
        idempotencyKey,
        userInitiated: true,
      }),

    currentPromotion: (userId: string) => request<CurrentPromotionResponse>(userOperationPath('getCurrentPromotionTransition', { userId })),
    refreshPromotion: (userId: string, transitionId: string) =>
      request<PromotionTransitionResponse>(userOperationPath('refreshPromotionTransition', { userId, transitionId }), {
        method: 'POST',
        userInitiated: true,
      }),

    startPromotion: (userId: string, idempotencyKey: string) =>
      request<PromotionTransitionResponse>(userOperationPath('startPromotionTransition', { userId }), {
        method: 'POST',
        idempotencyKey,
        userInitiated: true,
      }),

    completePromotion: (userId: string, transitionId: string) =>
      request<PromotionTransitionResponse>(userOperationPath('completePromotionTransition', { userId, transitionId }), {
        method: 'POST',
        userInitiated: true,
      }),

    transferPromotionClients: (userId: string, transitionId: string, targetAgentId: string) =>
      request<ClientTransferResponse>(userOperationPath('transferPromotionClients', { userId, transitionId }), {
        method: 'POST',
        body: { targetAgentId },
        userInitiated: true,
      }),

    cancelPromotion: (userId: string, transitionId: string) =>
      request<PromotionTransitionResponse>(userOperationPath('cancelPromotionTransition', { userId, transitionId }), {
        method: 'DELETE',
        userInitiated: true,
      }),

    requestEmailChange: (userId: string, body: RequestEmailChangeRequest, idempotencyKey: string) =>
      request<EmailChangeRequestResponse>(userOperationPath('requestEmailChange', { userId }), {
        method: 'POST',
        body,
        idempotencyKey,
        userInitiated: true,
      }),

    verifyEmailChange: (userId: string, requestId: string, body: VerificationCodeRequest) =>
      request<EmailChangeRequestResponse>(userOperationPath('verifyEmailChange', { userId, requestId }), {
        method: 'POST',
        body,
        userInitiated: true,
      }),
  },

  passwordReset: {
    request: (body: PasswordResetRequest) =>
      request<void>(userOperationPath('requestPasswordReset'), { method: 'POST', body, anonymous: true }),

    complete: (body: PasswordResetCompletionRequest) =>
      request<void>(userOperationPath('completePasswordReset'), { method: 'POST', body, anonymous: true }),
  },

  audit: {
    list: (page: number, size: number) => request<AuditEventPage>(userOperationPath('listAuditEvents'), { query: { page, size } }),

    get: (eventId: string) => request<AuditEventResponse>(userOperationPath('getAuditEvent', { eventId })),
  },
};
