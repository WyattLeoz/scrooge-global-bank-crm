import { apiUrl } from '../runtime-config';
import { ApiError, getAccessToken, request, type RequestOptions } from './http';

/** One query the lake agent ran: its SQL and the first rows it returned, or why it was refused. */
export interface LakeQuery {
  sql: string;
  columns: string[];
  rows: unknown[][];
  error: string | null;
  /** How the agent chose to draw these rows; at most one query in an answer has one. */
  chart?: LakeChart;
}

/** A chart of one query's rows: `x` along the bottom, each `y` column a series. */
export interface LakeChart {
  type: 'bar' | 'line';
  x: string;
  y: string[];
  title: string | null;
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

/** How an answer's numbers were checked against what its queries returned. */
export type LakeGrounding = 'checked' | 'rechecked' | 'unchecked' | 'no query';

/** The nightly judge's verdict on one sampled answer: met or not, for each criterion that applies. */
export interface LakeVerdict {
  passed: boolean;
  /** "answer" when it ran a query that worked; "limit" when it declined. */
  kind: 'answer' | 'limit';
  /** Why it was picked: a sign of trouble, or the random share. */
  reason: 'unhelpful' | 'rechecked' | 'unchecked' | 'safety check' | 'sample';
  at: string;
}

/** A Root Admin's call on a reviewed answer: kept as an eval case, and which of the judge's verdicts were wrong. */
export interface LakeTriage {
  /** "answer": checked against SQL; "limit": the agent should have declined; null: not kept. */
  test: 'answer' | 'limit' | null;
  overruled: string[];
}

export interface LakeTriageRecord extends LakeTriage {
  sql: string;
  labels: { criterion: string; judge: boolean; met: boolean }[];
  by: string;
  at: string;
}

/** One time someone was given an answer, with how it went. */
export interface LakeReviewRow {
  askId: string;
  id: string;
  question: string;
  askedAt: string;
  /** Root Admins only: the CRM user who asked, and their role. */
  by?: string;
  role?: string;
  cached: boolean;
  seconds: number | null;
  grounding: LakeGrounding;
  safetyCheck: boolean;
  /** The asker's own thumbs, if they gave one. */
  helpful: boolean | null;
  review: (LakeVerdict & { failed: string[] }) | null;
  triage: LakeTriage | null;
}

export interface LakeNight {
  at: string;
  reviewed: number;
  passed: number;
  sampled: number;
  sampledPassed: number;
  failedToJudge: number;
  warning: string | null;
}

export interface LakeReviews {
  scope: 'own' | 'all';
  answers: LakeReviewRow[];
  criteria: Record<string, { met: number; of: number }>;
  totals: { answers: number; reviewed: number; passed: number; unhelpful: number };
  /** Root Admins only. */
  nights?: LakeNight[];
  askers?: string[];
  /** Root Admins only: how often the judge's verdicts matched Root Admins' on the answers they triaged. */
  judge?: { agreed: number; compared: number };
}

/** How an answer's time went: model calls against queries, and the tokens the calls used. */
export interface LakeTotals {
  seconds: number;
  calls: number;
  model_s: number;
  queries: number;
  query_s: number;
  in: number;
  out: number;
}

export interface LakeReviewDetail {
  id: string;
  question: string;
  answer: string;
  dataAsOf: string;
  model: string | null;
  seconds: number | null;
  answeredAt: string | null;
  queries: { sql: string; ok: boolean }[];
  grounding: LakeGrounding;
  flags: string[];
  unchecked: string[];
  rechecked: string[];
  review: (LakeVerdict & { model: string; criteria: { name: string; met: boolean; why: string }[] }) | null;
  feedback: { helpful: boolean; note: string; at: string; by?: string }[];
  askedBy: string[] | null;
  triage: LakeTriageRecord | null;
  /** Answers given before timings were kept have none. */
  totals?: LakeTotals | null;
  /** Answered at the server's deadline, or ran out of time. */
  timedOut?: boolean;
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
 * and id as X-Staff-Role and X-Staff-Id, which only an agent started with LAKE_AGENT_AUTH=local accepts;
 * a deployed agent ignores them and checks the Cognito token.
 */
const LIVE = typeof import.meta !== 'undefined' && import.meta.env?.VITE_LAKE_AGENT === 'live';
let staffRole = '';
let staffId = '';

export function setLakeStaffRole(role: string, id = '') {
  staffRole = role;
  staffId = id;
}

async function call<T>(path: string, options: RequestOptions = {}): Promise<T> {
  if (!LIVE) return request<T>(path, options);
  const query = options.query ? `?${new URLSearchParams(Object.entries(options.query).map(([k, v]) => [k, String(v)]))}` : '';
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json', 'X-Staff-Role': staffRole };
  if (staffId) headers['X-Staff-Id'] = staffId;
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
// The agent answers within LAKE_ANSWER_SECONDS (150 s by default), so a page still waiting after this has lost it.
const GIVE_UP_MS = 180_000;

/**
 * Asks, then fetches the answer by job id until it is ready. `history` is the ids of earlier answers in this
 * conversation, so a follow-up such as "and by agent?" can be understood; the service looks up what it said. With `onProgress`, the service is asked to
 * come back within a second, and each fetch passes on the steps the agent has taken so far.
 */
async function ask(
  question: string,
  history: string[] = [],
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
  reviews: (by?: string) => call<LakeReviews>('/api/v1/lake/reviews', by ? { query: { by } } : {}),
  review: (id: string) => call<LakeReviewDetail>(`/api/v1/lake/reviews/${encodeURIComponent(id)}`),
  triage: (id: string, body: LakeTriage & { sql?: string }) =>
    call<LakeTriageRecord>(`/api/v1/lake/reviews/${encodeURIComponent(id)}/triage`, { method: 'POST', body, userInitiated: true }),
};
