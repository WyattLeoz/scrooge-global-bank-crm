import { request } from './http';
import type { AuditEvent, AuditEventPage, CrmUser, EmailChangeRequest, PromotionTransition, UserCommandResponse, UserPage } from './types';

type Mutation = { idempotencyKey: string };
type Name = { firstName: string; lastName: string };

export const userManagement = {
  demote: (userId: string, idempotencyKey: string) =>
    request<void>(`/api/v1/users/${userId}/demotions`, { method: 'POST', idempotencyKey, userInitiated: true }),
  currentPromotion: (userId: string) =>
    request<{ targetRole: string; transition: PromotionTransition | null }>(`/api/v1/users/${userId}/promotion-transitions/current`),
  refreshPromotion: (userId: string, transitionId: string) =>
    request<PromotionTransition>(`/api/v1/users/${userId}/promotion-transitions/${transitionId}/refresh`, {
      method: 'POST',
      userInitiated: true,
    }),
  transferPromotionClients: (userId: string, transitionId: string, targetAgentId: string) =>
    request<{ transition: PromotionTransition; transferredCount: number }>(
      `/api/v1/users/${userId}/promotion-transitions/${transitionId}/client-transfers`,
      {
        method: 'POST',
        body: { targetAgentId },
        userInitiated: true,
      },
    ),
  me: (userInitiated = false) => request<CrmUser>('/api/v1/me', { userInitiated }),
  updateMe: (body: Name, { idempotencyKey }: Mutation) =>
    request<CrmUser>('/api/v1/me', { method: 'PATCH', body, idempotencyKey, userInitiated: true }),
  completeOnboarding: ({ idempotencyKey }: Mutation) =>
    request<CrmUser>('/api/v1/me/onboarding-completions', { method: 'POST', idempotencyKey, userInitiated: true }),
  logout: ({ idempotencyKey }: Mutation) => request<void>('/api/v1/me/logout', { method: 'POST', idempotencyKey, userInitiated: true }),
  changePassword: (newPassword: string) =>
    request<void>('/api/v1/me/password-changes', { method: 'POST', body: { newPassword }, userInitiated: true }),
  completeCredentialTransition: () =>
    request<void>('/api/v1/me/credential-transition-completions', { method: 'POST', userInitiated: true }),
  completeMfaRecovery: () => request<void>('/api/v1/me/mfa-recovery-completions', { method: 'POST', userInitiated: true }),

  requestPasswordReset: (email: string) =>
    request<void>('/api/v1/password-reset-requests', { method: 'POST', body: { email }, anonymous: true }),
  completePasswordReset: (body: { email: string; code: string; newPassword: string }) =>
    request<void>('/api/v1/password-reset-completions', { method: 'POST', body, anonymous: true }),

  listUsers: (page: number, size: number) => request<UserPage>('/api/v1/users', { query: { page, size } }),
  getUser: (userId: string) => request<CrmUser>(`/api/v1/users/${userId}`),
  inviteUser: (body: Name & { email: string; role: 'AGENT' | 'ADMIN' }, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>('/api/v1/users', { method: 'POST', body, idempotencyKey, userInitiated: true }),
  updateUser: (userId: string, body: Name, { idempotencyKey }: Mutation) =>
    request<CrmUser>(`/api/v1/users/${userId}`, { method: 'PATCH', body, idempotencyKey, userInitiated: true }),
  deleteUser: (userId: string, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>(`/api/v1/users/${userId}`, { method: 'DELETE', idempotencyKey, userInitiated: true }),
  resendInvitation: (userId: string, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>(`/api/v1/users/${userId}/invitation-resends`, {
      method: 'POST',
      idempotencyKey,
      userInitiated: true,
    }),
  disableUser: (userId: string, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>(`/api/v1/users/${userId}/disable`, { method: 'POST', idempotencyKey, userInitiated: true }),
  enableUser: (userId: string, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>(`/api/v1/users/${userId}/enable`, { method: 'POST', idempotencyKey, userInitiated: true }),
  initiatePasswordReset: (userId: string, { idempotencyKey }: Mutation) =>
    request<UserCommandResponse>(`/api/v1/users/${userId}/password-resets`, {
      method: 'POST',
      idempotencyKey,
      userInitiated: true,
    }),
  requestEmailChange: (userId: string, email: string, { idempotencyKey }: Mutation) =>
    request<EmailChangeRequest>(`/api/v1/users/${userId}/email-change-requests`, {
      method: 'POST',
      body: { email },
      idempotencyKey,
      userInitiated: true,
    }),
  verifyEmailChange: (userId: string, requestId: string, code: string) =>
    request<EmailChangeRequest>(`/api/v1/users/${userId}/email-change-requests/${requestId}/verifications`, {
      method: 'POST',
      body: { code },
      userInitiated: true,
    }),
  startPromotion: (userId: string, { idempotencyKey }: Mutation) =>
    request<PromotionTransition>(`/api/v1/users/${userId}/promotion-transitions`, {
      method: 'POST',
      idempotencyKey,
      userInitiated: true,
    }),
  completePromotion: (userId: string, transitionId: string, { idempotencyKey }: Mutation) =>
    request<PromotionTransition>(`/api/v1/users/${userId}/promotion-transitions/${transitionId}/complete`, {
      method: 'POST',
      idempotencyKey,
      userInitiated: true,
    }),
  cancelPromotion: (userId: string, transitionId: string) =>
    request<PromotionTransition>(`/api/v1/users/${userId}/promotion-transitions/${transitionId}`, {
      method: 'DELETE',
      userInitiated: true,
    }),

  listAuditEvents: (page: number, size: number) => request<AuditEventPage>('/api/v1/audit-events', { query: { page, size } }),
  getAuditEvent: (eventId: string) => request<AuditEvent>(`/api/v1/audit-events/${eventId}`),
};
