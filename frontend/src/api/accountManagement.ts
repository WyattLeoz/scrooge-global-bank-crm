import { request } from './http';
import type { Account, AccountPage, CreateAccountRequest } from './types';

export const accountManagement = {
  listForClient: (clientId: string, page: number, size: number) =>
    request<AccountPage>(`/api/v1/clients/${clientId}/accounts`, { query: { page, size } }),
  get: (accountId: string) => request<Account>(`/api/v1/accounts/${accountId}`),
  open: (body: CreateAccountRequest, idempotencyKey: string) =>
    request<Account>('/api/v1/accounts', { method: 'POST', body, idempotencyKey, userInitiated: true }),
  remove: (accountId: string, idempotencyKey: string) =>
    request<void>(`/api/v1/accounts/${accountId}`, { method: 'DELETE', idempotencyKey, userInitiated: true }),
};
