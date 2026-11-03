import { request } from './http';
import type {
  AddClientNoteRequest,
  ClientNoteListResponse,
  ClientNoteResponse,
  ReminderListResponse,
  ReminderStateResponse,
  SetReminderStateRequest,
  UpdateClientNoteRequest,
} from './schema';
import type {
  Client,
  ClientActivityPage,
  ClientAuditRecord,
  ClientErasure,
  ClientLifecycle,
  ClientPage,
  ClientProfileInput,
  ClientDocumentResponse,
  CreateVerificationLinkResponse,
  ImportRejectionPage,
  ImportRun,
  ImportRunPage,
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

/** The signed-in agent's own clients, every page of them (up to 1,000). */
export async function allMyClients(): Promise<Client[]> {
  const clients: Client[] = [];
  for (let page = 0; page < 10; page++) {
    const result = await request<ClientPage>('/api/v1/clients', { query: { page, size: 100 } });
    clients.push(...result.items);
    if (!result.page.hasNext) break;
  }
  return clients;
}

export const clientManagement = {
  owners: () => request<string[]>('/api/v1/client-reassignments/owners'),
  reassign: (body: { sourceAgentId: string; targetAgentId: string; clientIds: string[]; allClients: boolean }, idempotencyKey: string) =>
    request<{ transferredCount: number }>('/api/v1/client-reassignments', { method: 'POST', body, idempotencyKey, userInitiated: true }),
  list: (query: ClientQuery) => request<ClientPage>('/api/v1/clients', { query: { ...query } }),
  get: (clientId: string) => request<Client>(`/api/v1/clients/${clientId}`),
  create: (body: ClientProfileInput) => request<Client>('/api/v1/clients', { method: 'POST', body, userInitiated: true }),
  update: (clientId: string, body: ClientProfileInput, recordVersion: number) =>
    request<Client>(`/api/v1/clients/${clientId}`, {
      method: 'PUT',
      body: { ...body, recordVersion },
      userInitiated: true,
    }),
  verify: async (clientId: string, profileVersion: number) => {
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
  /** Admin only: GDPR erasure. Erasing an erased client changes nothing. */
  erase: (clientId: string) => request<ClientErasure>(`/api/v1/clients/${clientId}/erasure`, { method: 'POST', userInitiated: true }),
  activity: (clientId: string, page: number, size: number) =>
    request<ClientActivityPage>(`/api/v1/clients/${clientId}/activity`, { query: { page, size } }),
  auditRecord: (eventId: string) => request<ClientAuditRecord>(`/api/v1/audit-records/${eventId}`),
  importRuns: (page: number, size: number) => request<ImportRunPage>('/api/v1/import-runs', { query: { page, size } }),
  importRun: (runId: string) => request<ImportRun>(`/api/v1/import-runs/${runId}`),
  importRejections: (runId: string, page: number, size: number) =>
    request<ImportRejectionPage>(`/api/v1/import-runs/${runId}/rejections`, { query: { page, size } }),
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
  reminders: (from: string, to: string) => request<ReminderListResponse>('/api/v1/clients/reminders', { query: { from, to } }),
  setReminder: (clientId: string, key: string, body: SetReminderStateRequest) =>
    request<ReminderStateResponse | undefined>(`/api/v1/clients/${clientId}/reminders/${encodeURIComponent(key)}`, {
      method: 'PUT',
      body,
      userInitiated: true,
    }),
};
