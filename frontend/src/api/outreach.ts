import { request } from './http';
import type * as T from './outreachTypes';
const base = '/api/v1/outreach';
const write = <R>(path: string, body?: unknown, idempotencyKey?: string, method: 'POST' | 'PUT' | 'DELETE' = 'POST') =>
  request<R>(`${base}${path}`, { method, body, idempotencyKey, userInitiated: true });
export const outreach = {
  me: () => request<{ userId: string; role: T.Role }>(`${base}/me`),
  summary: () => request<T.AgentSummary>(`${base}/me/summary`),
  today: (query: { kind?: T.ActionKind; limit?: number } = {}) => request<T.QueueResponse>(`${base}/queue`, { query }),
  campaigns: (includeEnded = false) => request<T.Campaign[]>(`${base}/campaigns`, { query: { includeEnded: String(includeEnded) } }),
  campaign: (id: string) => request<T.CampaignDetail>(`${base}/campaigns/${id}`),
  campaignQueue: (id: string, query: { status?: T.MembershipStatus; tier?: T.PriorityTier; page: number; size: number }) =>
    request<T.Page<T.QueueItem>>(`${base}/campaigns/${id}/queue`, { query }),
  stats: (id: string, query: { from?: string; to?: string } = {}) => request<T.CampaignStats>(`${base}/campaigns/${id}/stats`, { query }),
  profile: (id: string) => request<T.ClientProfile>(`${base}/clients/${id}`),
  attempts: (id: string, query: T.AttemptQuery) => request<T.Page<T.Attempt>>(`${base}/clients/${id}/attempts`, { query: { ...query } }),
  timeline: (id: string, query: { types?: T.TimelineType[]; page: number; size: number }) =>
    request<T.Page<T.TimelineEntry>>(`${base}/clients/${id}/timeline`, { query: { ...query, types: query.types?.join(',') } }),
  logAttempt: (id: string, body: T.LogAttemptRequest, key: string) => write<T.LogAttemptResponse>(`/clients/${id}/attempts`, body, key),
  cancelCallback: (id: string) => write<void>(`/callbacks/${id}`, undefined, undefined, 'DELETE'),
  adminCampaigns: () => request<T.CampaignAdmin[]>(`${base}/admin/campaigns`),
  adminCampaign: (id: string) => request<T.CampaignAdmin>(`${base}/admin/campaigns/${id}`),
  createCampaign: (body: T.CampaignDefinition, key: string) => write<T.CampaignAdmin>('/campaigns', body, key),
  updateCampaign: (id: string, body: T.CampaignDefinition) => write<T.CampaignAdmin>(`/campaigns/${id}`, body, undefined, 'PUT'),
  preview: (body: T.CampaignPreviewRequest) => request<T.CampaignPreview>(`${base}/campaigns/preview`, { method: 'POST', body }),
  activate: (id: string) => write<T.CampaignAdmin>(`/campaigns/${id}/activate`),
  pause: (id: string) => write<T.CampaignAdmin>(`/campaigns/${id}/pause`),
  end: (id: string) => write<T.CampaignAdmin>(`/campaigns/${id}/end`),
  close: (id: string, reason: 'DECEASED' | 'ACCOUNT_CLOSED', key: string) => write<T.Closure>(`/clients/${id}/closures`, { reason }, key),
  reopen: (id: string, closureId: string, reason: string) => write<T.Closure>(`/clients/${id}/closures/${closureId}/reopen`, { reason }),
  resetDemo: () => write<Record<string, number>>('/admin/demo/reset'),
  runNightly: () => write<T.JobRunResult>('/admin/jobs/nightly-evaluation/run'),
};
