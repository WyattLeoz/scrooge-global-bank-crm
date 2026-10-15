import { apiUrl } from '@/runtime-config';
import { ApiError, getAccessToken, type FieldError } from './http';

export const CASE_STATUSES = ['NEW', 'IN_REVIEW', 'NEEDS_INFORMATION', 'ESCALATED', 'APPROVED', 'REJECTED', 'COMPLETED'] as const;
export type CaseStatus = (typeof CASE_STATUSES)[number];

export const REQUEST_CATEGORIES = [
  'CLIENT_ONBOARDING',
  'PERSONAL_DETAILS_CHANGE',
  'ACCOUNT_APPLICATION',
  'TRANSACTION_DISPUTE',
  'GENERAL_ENQUIRY',
] as const;
export type RequestCategory = (typeof REQUEST_CATEGORIES)[number];

export const STATUS_LABEL: Record<CaseStatus, string> = {
  NEW: 'New',
  IN_REVIEW: 'In review',
  NEEDS_INFORMATION: 'Needs information',
  ESCALATED: 'Escalated',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  COMPLETED: 'Completed',
};

export const CATEGORY_LABEL: Record<RequestCategory, string> = {
  CLIENT_ONBOARDING: 'Client onboarding',
  PERSONAL_DETAILS_CHANGE: 'Personal details change',
  ACCOUNT_APPLICATION: 'Account application',
  TRANSACTION_DISPUTE: 'Transaction dispute',
  GENERAL_ENQUIRY: 'General enquiry',
};

// Mirrors the backend rule: these moves cannot be made without a written reason.
export const REASON_REQUIRED: readonly CaseStatus[] = ['ESCALATED', 'REJECTED', 'NEEDS_INFORMATION'];

export interface CaseSummary {
  caseNumber: string;
  category: RequestCategory;
  clientName: string;
  clientRef: string;
  details: string;
  status: CaseStatus;
  flaggedByMe: boolean;
  assignedAgentId: string;
  nextStatuses: CaseStatus[];
  version: number;
  createdAt: string;
  updatedAt: string;
}

export type CaseEventType = 'CREATED' | 'STATUS_CHANGED' | 'EDITED' | 'FLAGGED' | 'UNFLAGGED';

export interface CaseEvent {
  type: CaseEventType;
  actorId: string;
  fromStatus: CaseStatus | null;
  toStatus: CaseStatus | null;
  note: string | null;
  occurredAt: string;
}

export interface CaseDetail {
  requestCase: CaseSummary;
  timeline: CaseEvent[];
}

export interface CasePage {
  items: CaseSummary[];
  page: { number: number; size: number; totalElements: number; totalPages: number };
}

export interface NewCase {
  category: RequestCategory;
  clientName: string;
  clientRef: string;
  details: string;
}

export interface CaseListQuery {
  status?: CaseStatus;
  flagged?: boolean;
  page?: number;
  size?: number;
}

/**
 * Client Request & Case Management service. Cases are always read from and written to the real
 * service (through the dev proxy or the gateway), even while the rest of the app runs on sample
 * data. `X-Agent-Id` is honoured only by the service's `local` profile; deployed profiles
 * identify the agent from the Cognito access token instead.
 */
async function call<T>(agentId: string, path: string, init: { method?: string; body?: unknown } = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json, application/problem+json', 'X-Agent-Id': agentId };
  if (init.body !== undefined) headers['Content-Type'] = 'application/json';
  const token = getAccessToken();
  if (token) headers.Authorization = `Bearer ${token}`;

  let response: Response;
  try {
    response = await fetch(apiUrl(`/api/v1/cases${path}`), {
      method: init.method ?? 'GET',
      headers,
      body: init.body === undefined ? undefined : JSON.stringify(init.body),
    });
  } catch {
    throw new ApiError({
      status: 0,
      code: 'network-error',
      title: 'Case service unreachable',
      detail: 'The client request service could not be reached. Check that it is running and try again.',
    });
  }
  const text = await response.text();
  const body = text ? safeParse(text) : undefined;
  if (response.ok) return body as T;

  const problem = (body ?? {}) as Record<string, unknown>;
  throw new ApiError({
    status: response.status,
    title: typeof problem.title === 'string' ? problem.title : undefined,
    detail: typeof problem.detail === 'string' ? problem.detail : undefined,
    fieldErrors: Array.isArray(problem.errors) ? (problem.errors as FieldError[]) : [],
  });
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

export function createCasesApi(agentId: string) {
  return {
    list: ({ status, flagged, page = 0, size = 20 }: CaseListQuery = {}) => {
      const params = new URLSearchParams({ page: String(page), size: String(size) });
      if (status) params.set('status', status);
      if (flagged) params.set('flagged', 'true');
      return call<CasePage>(agentId, `?${params}`);
    },
    get: (caseNumber: string) => call<CaseDetail>(agentId, `/${encodeURIComponent(caseNumber)}`),
    create: (body: NewCase) => call<CaseDetail>(agentId, '', { method: 'POST', body }),
    edit: (caseNumber: string, body: Partial<NewCase>) =>
      call<CaseDetail>(agentId, `/${encodeURIComponent(caseNumber)}`, { method: 'PATCH', body }),
    changeStatus: (caseNumber: string, targetStatus: CaseStatus, reason?: string) =>
      call<CaseDetail>(agentId, `/${encodeURIComponent(caseNumber)}/status`, { method: 'POST', body: { targetStatus, reason } }),
    flag: (caseNumber: string) => call<CaseDetail>(agentId, `/${encodeURIComponent(caseNumber)}/flag`, { method: 'PUT' }),
    unflag: (caseNumber: string) => call<CaseDetail>(agentId, `/${encodeURIComponent(caseNumber)}/flag`, { method: 'DELETE' }),
  };
}
