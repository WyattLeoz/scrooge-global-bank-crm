import { getRuntimeConfig as runtimeConfig, type RuntimeConfig } from '../runtime-config';
import { buildUrl, type QueryValue } from './url';
import type { Violation } from './outreachTypes';

// Vite previews default to mock; non-Vite callers use the real/injected transport.
export const API_MODE: 'mock' | 'gateway' = import.meta.env && import.meta.env.VITE_API_MODE !== 'gateway' ? 'mock' : 'gateway';
export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';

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
  readonly violations: Violation[];
  readonly pointer?: string;
  readonly retryAfterSeconds?: number;

  constructor(init: {
    status: number;
    code?: string;
    title?: string;
    detail?: string;
    correlationId?: string;
    fieldErrors?: FieldError[];
    violations?: Violation[];
    pointer?: string;
    retryAfterSeconds?: number;
  }) {
    super(init.detail ?? init.title ?? `Request failed (${init.status})`);
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.title = init.title ?? 'Request failed';
    this.detail = init.detail;
    this.correlationId = init.correlationId;
    this.fieldErrors = init.fieldErrors ?? [];
    this.violations = init.violations ?? [];
    this.pointer = init.pointer;
    this.retryAfterSeconds = init.retryAfterSeconds;
  }

  /** An unknown outcome; safe retries depend on the operation's own idempotency contract. */
  get isUncertain(): boolean {
    return this.status === 0 || this.status >= 500;
  }
}

export interface RequestOptions {
  method?: HttpMethod;
  query?: Record<string, QueryValue>;
  body?: unknown;
  idempotencyKey?: string;
  /** Explicitly false for background work; otherwise a recent browser interaction may count. */
  userInitiated?: boolean;
  /** Anonymous requests never carry a bearer token. */
  anonymous?: boolean;
  /** Session probes handle their own denial without recursively invalidating the session. */
  invalidateSession?: boolean;
  signal?: AbortSignal;
}

export interface TransportRequest {
  method: string;
  /** Canonical /api/v1 path, including query parameters, used by the mock server. */
  path: string;
  headers: Record<string, string>;
  body: unknown;
  signal?: AbortSignal;
}

export interface TransportResponse {
  status: number;
  headers: Record<string, string>;
  body: unknown;
}

/** Real and injected transports also receive the complete configured URL. */
export type Transport = (request: TransportRequest & { url: string }) => Promise<TransportResponse>;
export const USER_INITIATED_HEADER = 'X-CRM-User-Initiated';

let config: Partial<RuntimeConfig> = {};
let transport: Transport = API_MODE === 'mock' ? (req) => import('../mock/server').then((m) => m.mockTransport(req)) : fetchTransport;
let accessToken: string | null = null;
let sessionVersion = 0;
const sessionInvalidListeners = new Set<() => void>();
const latencyListeners = new Set<() => void>();
let lastLatencyMs: number | null = null;

export function configureTransport(next: Partial<RuntimeConfig>): void {
  config = { ...config, ...next };
}

export function getRuntimeConfig(): RuntimeConfig {
  return { ...runtimeConfig(), ...config };
}

export function setTransport(next: Transport): void {
  transport = next;
}

export function setAccessToken(token: string | null): void {
  accessToken = token;
  sessionVersion++;
}

export function getAccessToken(): string | null {
  return accessToken;
}

export function onSessionInvalid(listener: () => void): () => void {
  sessionInvalidListeners.add(listener);
  return () => {
    sessionInvalidListeners.delete(listener);
  };
}

export function subscribeLatency(listener: () => void): () => void {
  latencyListeners.add(listener);
  return () => {
    latencyListeners.delete(listener);
  };
}

export function getLastLatency(): number | null {
  return lastLatencyMs;
}

export function newId(): string {
  return globalThis.crypto?.randomUUID?.() ?? `id-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

const INTERACTION_WINDOW_MS = 3_000;
let lastInteractionAt = Number.NEGATIVE_INFINITY;
if (typeof window !== 'undefined') {
  const mark = () => (lastInteractionAt = Date.now());
  window.addEventListener('pointerdown', mark, { capture: true, passive: true });
  window.addEventListener('keydown', mark, { capture: true, passive: true });
}

function followsInteraction(): boolean {
  return Date.now() - lastInteractionAt < INTERACTION_WINDOW_MS;
}

async function fetchTransport(req: TransportRequest & { url: string }): Promise<TransportResponse> {
  const response = await fetch(req.url, {
    method: req.method,
    headers: req.headers,
    body:
      req.body === undefined
        ? undefined
        : typeof FormData !== 'undefined' && req.body instanceof FormData
          ? (req.body as FormData)
          : JSON.stringify(req.body),
    signal: req.signal,
  });
  let body: unknown;
  const text = await response.text();
  if (text) {
    try {
      body = JSON.parse(text);
    } catch {
      body = undefined;
    }
  }
  const headers: Record<string, string> = {};
  response.headers.forEach((value, key) => {
    headers[key.toLowerCase()] = value;
  });
  return { status: response.status, headers, body };
}

function parseProblem(response: TransportResponse, correlationId: string): ApiError {
  const problem = (response.body ?? {}) as Record<string, unknown>;
  return new ApiError({
    status: response.status,
    code: typeof problem.code === 'string' ? problem.code : undefined,
    title: typeof problem.title === 'string' ? problem.title : undefined,
    detail: typeof problem.detail === 'string' ? problem.detail : undefined,
    correlationId:
      (typeof problem.correlationId === 'string' ? problem.correlationId : undefined) ??
      response.headers['x-correlation-id'] ??
      correlationId,
    fieldErrors: Array.isArray(problem.fields ?? problem.errors) ? ((problem.fields ?? problem.errors) as FieldError[]) : [],
    violations: Array.isArray(problem.violations) ? (problem.violations as Violation[]) : [],
    pointer: typeof problem.pointer === 'string' ? problem.pointer : undefined,
    retryAfterSeconds: parseRetryAfter(response.headers['retry-after']),
  });
}

async function sendRequest(path: string, options: RequestOptions): Promise<unknown> {
  const method = options.method ?? 'GET';
  const correlationId = newId();
  // Branch clients use /v1; main's clients use /api/v1. Apply the runtime base once.
  const route = path.startsWith('/api/') ? path.slice(4) : path;
  const url = buildUrl(getRuntimeConfig().apiBaseUrl, route, options.query);
  const mockPath = buildUrl('/api', route, options.query);
  const headers: Record<string, string> = {
    Accept: 'application/json, application/problem+json',
    'X-Correlation-ID': correlationId,
  };
  if (options.body !== undefined && !(typeof FormData !== 'undefined' && options.body instanceof FormData))
    headers['Content-Type'] = 'application/json';
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
  if (options.userInitiated ?? (!options.anonymous && options.invalidateSession !== false && followsInteraction())) {
    headers[USER_INITIATED_HEADER] = 'true';
  }
  if (!options.anonymous && accessToken) headers.Authorization = `Bearer ${accessToken}`;

  const requestedSession = sessionVersion;
  const started = performance.now();
  let response: TransportResponse;
  try {
    response = await transport({
      method,
      url,
      path: mockPath,
      headers,
      body: options.body,
      signal: options.signal,
    });
  } catch (error) {
    const aborted = error instanceof Error && error.name === 'AbortError';
    throw new ApiError({
      status: 0,
      code: aborted ? 'request-aborted' : 'network-error',
      title: aborted ? 'Request cancelled' : 'Service unreachable',
      detail: aborted
        ? 'The request was cancelled before it completed.'
        : 'The request could not reach the CRM gateway. Nothing is confirmed; retry when connectivity returns.',
      correlationId,
    });
  } finally {
    lastLatencyMs = performance.now() - started;
    latencyListeners.forEach((listener) => listener());
  }

  if (response.status >= 200 && response.status < 300) return response.body;
  if (response.status === 401 && !options.anonymous && options.invalidateSession !== false && sessionVersion === requestedSession) {
    sessionInvalidListeners.forEach((listener) => listener());
  }
  throw parseProblem(response, correlationId);
}

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return (await sendRequest(path, options)) as T;
}

export function parseRetryAfter(value?: string): number | undefined {
  if (!value) return undefined;
  const seconds = /^\d+$/.test(value) ? Number(value) : Math.ceil((Date.parse(value) - Date.now()) / 1000);
  return Number.isFinite(seconds) ? Math.max(0, seconds) : undefined;
}
