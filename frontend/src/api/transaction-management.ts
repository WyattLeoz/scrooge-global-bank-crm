import { request } from './http';
import { operationById, operationPath } from './operations';
import type { TransactionPageResponse, TransactionResponse, TransactionStatus, TransactionType } from './schema';

/** Supported history filters. There is no description/full-text search or arbitrary sort. */
export interface TransactionQuery {
  page?: number;
  size?: number;
  sort?: string;
  status?: TransactionStatus;
  type?: TransactionType;
  from?: string;
  to?: string;
  transactionId?: string;
}

/** Readable wrappers for the read-only Transaction operations. */
export const transactionManagement = {
  listForClient: (clientId: string, query: TransactionQuery) =>
    request<TransactionPageResponse>(operationPath(operationById('listClientTransactions'), { clientId }), { query: { ...query } }),

  listForAccount: (accountId: string, query: TransactionQuery) =>
    request<TransactionPageResponse>(operationPath(operationById('listAccountTransactions'), { accountId }), { query: { ...query } }),

  get: (transactionId: string) => request<TransactionResponse>(operationPath(operationById('getTransaction'), { transactionId })),
};
