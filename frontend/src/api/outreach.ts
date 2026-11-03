import { request } from './http';
import type * as T from './outreachTypes';
const base = '/api/v1/outreach';
export const outreach = {
  me: () => request<{ userId: string; role: T.Role }>(`${base}/me`),
  summary: () => request<T.AgentSummary>(`${base}/me/summary`),
  /** The caller's open callbacks due before `until`, oldest first, overdue ones included. */
  queue: (query: T.QueueQuery = {}) => request<T.QueueResponse>(`${base}/queue`, { query: { ...query } }),
  /** The Follow-ups board, merged on the server; served at /api/v1/follow-ups, outside the outreach base path. */
  followUps: () => request<T.FollowUpBoardResponse>('/api/v1/follow-ups'),
  attempts: (id: string, query: T.AttemptQuery) => request<T.Page<T.Attempt>>(`${base}/clients/${id}/attempts`, { query: { ...query } }),
  logAttempt: (id: string, body: T.LogAttemptRequest, key: string) =>
    request<T.LogAttemptResponse>(`${base}/clients/${id}/attempts`, { method: 'POST', body, idempotencyKey: key, userInitiated: true }),
};
