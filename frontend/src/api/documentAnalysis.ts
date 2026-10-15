import { API_MODE, ApiError, getAccessToken, newId } from './http';
import { apiUrl } from '@/runtime-config';

export type AnalysisMode = 'mock' | 'crm' | 'tester' | 'dev';
export const ANALYSIS_MODE: AnalysisMode = ['mock', 'crm', 'tester', 'dev'].includes(import.meta.env.VITE_DOCUMENT_ANALYSIS_MODE)
  ? (import.meta.env.VITE_DOCUMENT_ANALYSIS_MODE as AnalysisMode)
  : API_MODE === 'mock'
    ? 'mock'
    : 'crm';
export type AnalysisStatus = 'QUEUED' | 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'FAILED';
export type DemoOutcome = 'complete' | 'partial' | 'failed';
export interface OcrField {
  status: string;
  candidates: { value: string; lineId: string; ocrConfidence: number }[];
}
export interface AnalysisJob {
  analysisId: string;
  clientId: string;
  status: AnalysisStatus;
  createdAt: string;
  result: {
    simulated?: boolean;
    reviewRequired?: boolean;
    failures?: string[];
    ocr?: {
      provider?: string;
      simulated?: boolean;
      lines?: { id: string; text: string; confidence: number }[];
      fields?: Record<string, OcrField>;
    };
    tampering?: { maxTamperingScore: number; flaggedFraction: number; maskAvailable: boolean; modelVersion?: string };
  } | null;
}
export interface AnalysisCredentials {
  password: string;
}
const demoJobs = new Map<string, { job: AnalysisJob; outcome: DemoOutcome; readyAt: number }>();
const testingMode = () => ANALYSIS_MODE === 'tester' || ANALYSIS_MODE === 'dev';
const delay = () => new Promise<void>((resolve) => setTimeout(resolve, 250));
function path(clientId: string, analysisId?: string) {
  return `/api/v1/clients/${encodeURIComponent(clientId)}/document-analyses${analysisId ? `/${encodeURIComponent(analysisId)}` : ''}`;
}
function endpoint(route: string) {
  const base = import.meta.env.VITE_DOCUMENT_ANALYSIS_URL?.replace(/\/$/, '');
  return base ? `${base}${route}` : apiUrl(route);
}
async function send(route: string, credentials: AnalysisCredentials, init: RequestInit = {}, initiated = false) {
  const headers = new Headers(init.headers);
  if (!headers.has('Accept')) headers.set('Accept', 'application/json, application/problem+json');
  headers.set('X-Correlation-ID', newId());
  if (initiated) headers.set('X-CRM-User-Initiated', 'true');
  if (ANALYSIS_MODE === 'tester' || ANALYSIS_MODE === 'dev') {
    if (!credentials.password) throw new Error('Enter the analysis service password.');
    const user = ANALYSIS_MODE === 'tester' ? 'document-tester' : 'local-reviewer';
    const bytes = new TextEncoder().encode(`${user}:${credentials.password}`);
    headers.set('Authorization', `Basic ${btoa(Array.from(bytes, (b) => String.fromCharCode(b)).join(''))}`);
  } else {
    const token = getAccessToken();
    if (token) headers.set('Authorization', `Bearer ${token}`);
  }
  let response: Response;
  try {
    response = await fetch(endpoint(route), { ...init, headers });
  } catch {
    throw new Error('Document analysis is unreachable. Check the connection and retry.');
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    if (testingMode() && response.status === 401) throw new Error('The analysis service password was rejected. Check it and retry.');
    if (testingMode() && response.status === 403) throw new Error('This client is outside the configured analysis test scope.');
    throw new ApiError({
      status: response.status,
      title: problem.title || 'Document analysis failed',
      detail: problem.detail,
      code: problem.code,
    });
  }
  return response;
}
export const documentAnalysis = {
  async submit(
    clientId: string,
    file: File,
    idempotencyKey: string,
    credentials: AnalysisCredentials,
    outcome: DemoOutcome,
  ): Promise<AnalysisJob> {
    if (ANALYSIS_MODE === 'mock') {
      await delay();
      const existing = [...demoJobs.values()].find((entry) => entry.job.analysisId === idempotencyKey && entry.job.clientId === clientId);
      if (existing) return existing.job;
      const job: AnalysisJob = {
        analysisId: idempotencyKey,
        clientId,
        status: 'QUEUED',
        createdAt: new Date().toISOString(),
        result: null,
      };
      demoJobs.set(job.analysisId, { job, outcome, readyAt: Date.now() + 2200 });
      return job;
    }
    const body = new FormData();
    body.append('file', file);
    const response = await send(
      path(clientId),
      credentials,
      { method: 'POST', headers: { 'Idempotency-Key': idempotencyKey }, body },
      true,
    );
    return response.json();
  },
  async get(clientId: string, analysisId: string, credentials: AnalysisCredentials): Promise<AnalysisJob> {
    if (ANALYSIS_MODE === 'mock') {
      await delay();
      const entry = demoJobs.get(analysisId);
      if (!entry || entry.job.clientId !== clientId) throw new Error('Analysis was not found in this demo session.');
      if (Date.now() < entry.readyAt) return { ...entry.job, status: 'RUNNING' };
      const failed = entry.outcome === 'failed';
      const partial = entry.outcome === 'partial';
      return {
        ...entry.job,
        status: failed ? 'FAILED' : partial ? 'PARTIAL' : 'COMPLETED',
        result: {
          simulated: true,
          reviewRequired: true,
          failures: failed ? ['OCR_FAILED', 'INFERENCE_FAILED'] : partial ? ['INFERENCE_FAILED'] : [],
          ...(!failed
            ? {
                ocr: {
                  provider: 'FRONTEND_DEMO',
                  simulated: true,
                  lines: [{ id: 'demo-1', text: 'SAMPLE — not extracted from the uploaded image', confidence: 0 }],
                  fields: Object.fromEntries(
                    ['fullName', 'documentNumber', 'dateOfBirth'].map((key) => [key, { status: 'MISSING', candidates: [] }]),
                  ),
                },
              }
            : {}),
          ...(!failed && !partial
            ? { tampering: { maxTamperingScore: 0.72, flaggedFraction: 0.04, maskAvailable: true, modelVersion: 'frontend-demo' } }
            : {}),
        },
      };
    }
    return (await send(path(clientId, analysisId), credentials)).json();
  },
  async mask(clientId: string, analysisId: string, credentials: AnalysisCredentials): Promise<Blob> {
    if (ANALYSIS_MODE === 'mock') {
      // Deliberately abstract fixture: it never claims to locate tampering in the uploaded NRIC.
      const canvas = document.createElement('canvas');
      canvas.width = 480;
      canvas.height = 300;
      const ctx = canvas.getContext('2d')!;
      ctx.fillStyle = 'black';
      ctx.fillRect(0, 0, 480, 300);
      ctx.fillStyle = 'white';
      ctx.fillRect(280, 120, 48, 120);
      return new Promise((resolve, reject) =>
        canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error('Mask preview failed.'))), 'image/png'),
      );
    }
    return (await send(`${path(clientId, analysisId)}/mask`, credentials, { headers: { Accept: 'image/png' } })).blob();
  },
};
