import { API_MODE, request } from './http';
import type {
  Client,
  ClientActivityPage,
  ClientAuditRecord,
  ClientLifecycle,
  ClientPage,
  ClientProfile,
  VerificationStatus,
} from './types';

export interface ClientQuery {
  owningAgentId?: string;
  search?: string;
  lifecycle?: Exclude<ClientLifecycle, 'DELETED'>;
  verificationStatus?: VerificationStatus;
  page: number;
  size: number;
}

export const clientManagement = {
  owners: () => request<string[]>('/api/v1/client-reassignments/owners'),
  reassign: (body: { sourceAgentId: string; targetAgentId: string; clientIds: string[]; allClients: boolean }, idempotencyKey: string) =>
    request<{ transferredCount: number }>('/api/v1/client-reassignments', { method: 'POST', body, idempotencyKey, userInitiated: true }),
  list: (query: ClientQuery) => request<ClientPage>('/api/v1/clients', { query: { ...query } }),
  get: (clientId: string) => request<Client>(`/api/v1/clients/${clientId}`),
  create: (body: ClientProfile) => request<Client>('/api/v1/clients', { method: 'POST', body, userInitiated: true }),
  update: (clientId: string, body: ClientProfile, recordVersion: number) =>
    request<Client>(`/api/v1/clients/${clientId}`, {
      method: 'PUT',
      body: { ...body, recordVersion },
      userInitiated: true,
    }),
  verify: (clientId: string, nric: string, profileVersion: number) =>
    request<Client>(`/api/v1/clients/${clientId}/verify`, {
      method: 'POST',
      body: API_MODE === 'mock' ? { nric, profileVersion } : { profileVersion },
      userInitiated: true,
    }),
  remove: (clientId: string) => request<void>(`/api/v1/clients/${clientId}`, { method: 'DELETE', userInitiated: true }),
  activity: (clientId: string, page: number, size: number) =>
    request<ClientActivityPage>(`/api/v1/clients/${clientId}/activity`, { query: { page, size } }),
  auditRecord: (eventId: string) => request<ClientAuditRecord>(`/api/v1/audit-records/${eventId}`),
};
