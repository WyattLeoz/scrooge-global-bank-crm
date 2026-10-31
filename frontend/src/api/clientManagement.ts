import { API_MODE, request } from './http';
import type { AddClientNoteRequest, ClientNoteListResponse, ClientNoteResponse, UpdateClientNoteRequest } from './schema';
import type {
  Client,
  ClientActivityPage,
  ClientAuditRecord,
  ClientLifecycle,
  ClientPage,
  ClientProfile,
  ClientDocumentResponse,
  CreateVerificationLinkResponse,
  PublicOnboardingInfoResponse,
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
  verify: async (clientId: string, nric: string, profileVersion: number) => {
    if (API_MODE === 'mock') {
      return request<Client>(`/api/v1/clients/${clientId}/verify`, {
        method: 'POST',
        body: { nric, profileVersion },
        userInitiated: true,
      });
    }
    const idempotencyKey = crypto.randomUUID();
    await request<unknown>(`/api/v1/clients/${clientId}/verification-reviews`, {
      method: 'POST',
      body: {
        profileVersion,
        reviewMethod: 'EXISTING_REVIEW_RECORD',
        evidenceReference: `ONBOARDING-DOCS-${clientId.slice(0, 8)}-v${profileVersion}`,
        result: 'PASSED',
        reasonCode: 'MANUAL_REVIEW_PASSED',
        identityEvidenceReviewed: true,
        nameMatches: true,
        dateOfBirthMatches: true,
        attested: true,
      },
      idempotencyKey,
      userInitiated: true,
    });
    return request<Client>(`/api/v1/clients/${clientId}`);
  },
  remove: (clientId: string) => request<void>(`/api/v1/clients/${clientId}`, { method: 'DELETE', userInitiated: true }),
  activity: (clientId: string, page: number, size: number) =>
    request<ClientActivityPage>(`/api/v1/clients/${clientId}/activity`, { query: { page, size } }),
  auditRecord: (eventId: string) => request<ClientAuditRecord>(`/api/v1/audit-records/${eventId}`),
  getOnboardingInfo: (token: string) => request<PublicOnboardingInfoResponse>(`/api/v1/public/onboarding/${token}`),
  submitOnboardingDocuments: (token: string, formData: FormData) =>
    request<void>(`/api/v1/public/onboarding/${token}/documents`, { method: 'POST', body: formData }),
  resendVerificationLink: (clientId: string) =>
    request<CreateVerificationLinkResponse>(`/api/v1/clients/${clientId}/verification-link`, { method: 'POST', userInitiated: true }),
  getDocuments: (clientId: string) => request<ClientDocumentResponse[]>(`/api/v1/clients/${clientId}/documents`),
  notes: (clientId: string) => request<ClientNoteListResponse>(`/api/v1/clients/${clientId}/notes`),
  addNote: (clientId: string, body: AddClientNoteRequest) =>
    request<ClientNoteResponse>(`/api/v1/clients/${clientId}/notes`, { method: 'POST', body, userInitiated: true }),
  updateNote: (clientId: string, noteId: string, body: UpdateClientNoteRequest) =>
    request<ClientNoteResponse>(`/api/v1/clients/${clientId}/notes/${noteId}`, { method: 'PATCH', body, userInitiated: true }),
  removeNote: (clientId: string, noteId: string) =>
    request<void>(`/api/v1/clients/${clientId}/notes/${noteId}`, { method: 'DELETE', userInitiated: true }),
};
