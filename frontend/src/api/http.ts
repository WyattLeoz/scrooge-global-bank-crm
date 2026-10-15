import { apiUrl } from '@/runtime-config';

// Local development defaults to sample data. Service integration is opt-in via VITE_API_MODE=gateway.
export const API_MODE: 'mock' | 'gateway' = import.meta.env.VITE_API_MODE === 'gateway' ? 'gateway' : 'mock';

export interface FieldError {
  field: string;
  message: string;
}

/** RFC 9457 problem surfaced to the UI with only its safe fields. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;
  readonly title: string;
  readonly detail: string | undefined;
  readonly correlationId: string | undefined;
  readonly fieldErrors: FieldError[];

  constructor(init: {
    status: number;
    code?: string;
    title?: string;
    detail?: string;
    correlationId?: string;
    fieldErrors?: FieldError[];
  }) {
    super(init.detail ?? init.title ?? `Request failed (${init.status})`);
    this.status = init.status;
    this.code = init.code;
    this.title = init.title ?? 'Request failed';
    this.detail = init.detail;
    this.correlationId = init.correlationId;
    this.fieldErrors = init.fieldErrors ?? [];
  }

  /** Outcome is unknown, so retrying with the same Idempotency-Key is safe. */
  get isUncertain(): boolean {
    return this.status === 0 || this.status >= 500;
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  query?: Record<string, string | number | undefined | null>;
  body?: unknown;
  idempotencyKey?: string;
  /**
   * Only human actions may advance the server-side inactivity deadline. When omitted, a read
   * counts as human-initiated only if it starts right after a click or key press (navigation,
   * paging, search); `false` forces it off for session restore and other background calls.
   */
  userInitiated?: boolean;
  anonymous?: boolean;
}

export interface TransportRequest {
  method: string;
  path: string;
  headers: Record<string, string>;
  body: unknown;
}

export interface TransportResponse {
  status: number;
  headers: Record<string, string>;
  body: unknown;
}

type Listener = () => void;

let accessToken: string | null = null;
const sessionInvalidListeners = new Set<Listener>();
let lastLatencyMs: number | null = null;
const latencyListeners = new Set<Listener>();

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function getAccessToken() {
  return accessToken;
}

export function onSessionInvalid(listener: Listener) {
  sessionInvalidListeners.add(listener);
  return () => {
    sessionInvalidListeners.delete(listener);
  };
}

export function subscribeLatency(listener: Listener) {
  latencyListeners.add(listener);
  return () => {
    latencyListeners.delete(listener);
  };
}

export function getLastLatency() {
  return lastLatencyMs;
}

export function newId() {
  return crypto.randomUUID();
}

const INTERACTION_WINDOW_MS = 3_000;
let lastInteractionAt = Number.NEGATIVE_INFINITY;
if (typeof window !== 'undefined') {
  const mark = () => (lastInteractionAt = Date.now());
  window.addEventListener('pointerdown', mark, { capture: true, passive: true });
  window.addEventListener('keydown', mark, { capture: true, passive: true });
}

function followsInteraction() {
  return Date.now() - lastInteractionAt < INTERACTION_WINDOW_MS;
}

function buildPath(path: string, query: RequestOptions['query']) {
  if (!query) return path;
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
  }
  const qs = params.toString();
  return qs ? `${path}?${qs}` : path;
}

async function fetchTransport(req: TransportRequest): Promise<TransportResponse> {
  const response = await fetch(apiUrl(req.path), {
    method: req.method,
    headers: req.headers,
    body: req.body === undefined ? undefined : JSON.stringify(req.body),
  });
  const text = await response.text();
  let body: unknown;
  if (text) {
    try {
      body = JSON.parse(text);
    } catch {
      body = undefined;
    }
  }
  const headers: Record<string, string> = {};
  response.headers.forEach((value, key) => (headers[key.toLowerCase()] = value));
  return { status: response.status, headers, body };
}

const transport: (req: TransportRequest) => Promise<TransportResponse> =
  API_MODE === 'mock' ? (req) => import('@/mock/server').then((m) => m.mockTransport(req)) : fetchTransport;

/**
 * A PDF export is bytes, not JSON - `request<T>()` always does `JSON.parse` on the
 * response text, so it can't carry this. Reuses the same transport/mock plumbing:
 * in mock mode `mockTransport` already returns whatever the route handler set as
 * `body` (here, a string of raw PDF bytes), wrapped into a real `Blob`; in gateway
 * mode this fetches directly rather than going through the JSON-only path.
 */
export async function requestBinary(path: string, mimeType: string, options: RequestOptions = {}): Promise<Blob> {
  const correlationId = newId();
  const headers: Record<string, string> = { Accept: mimeType, 'X-Correlation-ID': correlationId };
  if (options.userInitiated ?? followsInteraction()) headers['X-CRM-User-Initiated'] = 'true';
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;

  if (API_MODE === 'mock') {
    const response = await transport({ method: options.method ?? 'GET', path: buildPath(path, options.query), headers, body: undefined });
    if (response.status >= 200 && response.status < 300) {
      return new Blob([response.body as BlobPart], { type: mimeType });
    }
    const problem = (response.body ?? {}) as Record<string, unknown>;
    throw new ApiError({
      status: response.status,
      code: typeof problem.code === 'string' ? problem.code : undefined,
      title: typeof problem.title === 'string' ? problem.title : undefined,
      detail: typeof problem.detail === 'string' ? problem.detail : undefined,
      correlationId,
    });
  }

  const response = await fetch(apiUrl(buildPath(path, options.query)), { method: options.method ?? 'GET', headers });
  if (!response.ok) {
    throw new ApiError({ status: response.status, title: 'Export failed', correlationId });
  }
  return response.blob();
}

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const correlationId = newId();
  const headers: Record<string, string> = {
    Accept: 'application/json, application/problem+json',
    'X-Correlation-ID': correlationId,
  };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
  if (options.userInitiated ?? (!options.anonymous && followsInteraction())) headers['X-CRM-User-Initiated'] = 'true';
  if (!options.anonymous && accessToken) headers.Authorization = `Bearer ${accessToken}`;

  const started = performance.now();
  let response: TransportResponse;
  try {
    response = await transport({
      method: options.method ?? 'GET',
      path: buildPath(path, options.query),
      headers,
      body: options.body,
    });
  } catch {
    throw new ApiError({
      status: 0,
      code: 'network-error',
      title: 'Service unreachable',
      detail: 'The request could not reach the CRM gateway. Nothing is confirmed; retry when connectivity returns.',
      correlationId,
    });
  } finally {
    lastLatencyMs = performance.now() - started;
    latencyListeners.forEach((l) => l());
  }

  if (response.status >= 200 && response.status < 300) {
    return response.body as T;
  }

  const problem = (response.body ?? {}) as Record<string, unknown>;
  const error = new ApiError({
    status: response.status,
    code: typeof problem.code === 'string' ? problem.code : undefined,
    title: typeof problem.title === 'string' ? problem.title : undefined,
    detail: typeof problem.detail === 'string' ? problem.detail : undefined,
    correlationId:
      (typeof problem.correlationId === 'string' ? problem.correlationId : undefined) ??
      response.headers['x-correlation-id'] ??
      correlationId,
    fieldErrors: Array.isArray(problem.errors) ? (problem.errors as FieldError[]) : [],
  });

  // A late response from an old session must not override logout or invalidate a newer sign-in.
  if (response.status === 401 && !options.anonymous && accessToken && headers.Authorization === `Bearer ${accessToken}`) {
    sessionInvalidListeners.forEach((l) => l());
  }
  throw error;
}
