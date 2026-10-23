import { apiUrl } from '../runtime-config';
import { ApiError, getAccessToken, request, type RequestOptions } from './http';

/** One query the lake agent ran: its SQL and the first rows it returned, or why it was refused. */
export interface LakeQuery {
  sql: string;
  columns: string[];
  rows: unknown[][];
  error: string | null;
}

/** One thing the agent did while working out an answer, shown live as it happens. */
export interface LakeStep {
  kind: 'query' | 'check';
  text: string;
  rows?: number;
  error?: string;
}

export interface LakeAnswer {
  id: string;
  question: string;
  answer: string;
  queries: LakeQuery[];
  followUps: string[];
  flags: string[];
  /** Numbers in the answer that no query returned, even after the agent was asked to check them. */
  unchecked?: string[];
  steps?: LakeStep[];
  dataAsOf: string;
  model: string;
  cached: boolean;
}

/** An earlier turn, so a follow-up such as "and by agent?" can be understood. */
export interface LakeTurn {
  question: string;
  answer: string;
}

/** A long question finishes in the background: the service answers 202 with a job to fetch it by. */
interface Pending {
  jobId: string;
  status: 'running';
  steps?: LakeStep[];
}

/**
 * VITE_LAKE_AGENT=live sends the lake page to a real lake agent even while the rest of the CRM runs in
 * mock mode, so the agent can be tried locally without Cognito. It adds the signed-in mock user's role
 * as X-Staff-Role, which only an agent started with LAKE_AGENT_AUTH=local accepts; a deployed agent
 * ignores it and checks the Cognito token.
 */
const LIVE = typeof import.meta !== 'undefined' && import.meta.env?.VITE_LAKE_AGENT === 'live';
let staffRole = '';

export function setLakeStaffRole(role: string) {
  staffRole = role;
}

async function call<T>(path: string, options: RequestOptions = {}): Promise<T> {
  if (!LIVE) return request<T>(path, options);
  const query = options.query ? `?${new URLSearchParams(Object.entries(options.query).map(([k, v]) => [k, String(v)]))}` : '';
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json', 'X-Staff-Role': staffRole };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  const token = getAccessToken();
  if (token) headers.Authorization = `Bearer ${token}`;
  let response: Response;
  try {
    response = await fetch(apiUrl(path) + query, {
      method: options.method ?? 'GET',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch {
    throw new ApiError({
      status: 0,
      code: 'network-error',
      title: 'Lake agent unreachable',
      detail: 'Check that the lake agent is running.',
    });
  }
  const text = await response.text();
  const body = text ? JSON.parse(text) : undefined;
  if (response.ok) return body as T;
  throw new ApiError({ status: response.status, title: body?.title, detail: body?.detail });
}

const POLL_MS = 1500;
const GIVE_UP_MS = 180_000;

/**
 * Asks, then fetches the answer by job id until it is ready. With `onProgress`, the service is asked to
 * come back within a second, and each fetch passes on the steps the agent has taken so far.
 */
async function ask(
  question: string,
  history: LakeTurn[] = [],
  wait = (ms: number) => new Promise((r) => setTimeout(r, ms)),
  onProgress?: (steps: LakeStep[]) => void,
) {
  let result = await call<LakeAnswer | Pending>('/api/v1/lake/ask', {
    method: 'POST',
    body: onProgress ? { question, history, wait: 1 } : { question, history },
    userInitiated: true,
  });
  const started = Date.now();
  while ('jobId' in result && !('answer' in result)) {
    onProgress?.(result.steps ?? []);
    if (Date.now() - started > GIVE_UP_MS)
      throw new Error('The lake agent is taking too long. Try a simpler question, or ask again later.');
    await wait(POLL_MS);
    result = await call<LakeAnswer | Pending>(`/api/v1/lake/ask/${encodeURIComponent(result.jobId)}`);
  }
  return result as LakeAnswer;
}

export const lakeAgent = {
  ask,
  suggest: (q: string, signal?: AbortSignal) => call<{ suggestions: string[] }>('/api/v1/lake/suggest', { query: { q }, signal }),
  popular: () => call<{ questions: { question: string; count: number }[] }>('/api/v1/lake/popular'),
  feedback: (id: string, helpful: boolean, note?: string) =>
    call<void>('/api/v1/lake/feedback', { method: 'POST', body: { id, helpful, note }, userInitiated: true }),
  saveTest: (id: string) => call<{ saved: boolean }>('/api/v1/lake/tests', { method: 'POST', body: { id }, userInitiated: true }),
};
