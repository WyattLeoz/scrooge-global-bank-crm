import { request } from './http';
import { operationById, operationPath } from './operations';
import type { AccountPageResponse, AccountResponse, CreateAccountRequest } from './schema';

/** Readable wrappers for the consolidated public Account operations. */
export const accountManagement = {
  listForClient: (clientId: string, page: number, size: number) =>
    request<AccountPageResponse>(operationPath(operationById('listClientAccounts'), { clientId }), { query: { page, size } }),

  get: (accountId: string) => request<AccountResponse>(operationPath(operationById('getAccount'), { accountId })),

  open: (body: CreateAccountRequest, idempotencyKey: string) =>
    request<AccountResponse>(operationById('openAccount').path, { method: 'POST', body, idempotencyKey, userInitiated: true }),

  remove: (accountId: string, idempotencyKey: string) =>
    request<void>(operationPath(operationById('deleteAccount'), { accountId }), { method: 'DELETE', idempotencyKey, userInitiated: true }),
};
