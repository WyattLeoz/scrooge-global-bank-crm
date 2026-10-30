import { request } from './http';
export interface EmailTemplate {
  subject: string;
  body: string;
}
export type StepType = 'ELIGIBILITY' | 'EMAIL' | 'WAIT' | 'CALL_TASK' | 'END';
export interface WorkflowStep {
  id: string;
  type: StepType;
  name: string;
  email?: EmailTemplate;
  businessDays?: number;
}
export interface VisualWorkflowDefinition {
  schemaVersion: 2;
  trigger: 'CHECK_IN';
  noSuccessfulContactMonths: number;
  steps: WorkflowStep[];
}
export interface LegacyWorkflowDefinition {
  schemaVersion: 1;
  trigger: 'CHECK_IN';
  noSuccessfulContactMonths: number;
  email: EmailTemplate;
  waitBusinessDays: number;
  followUp: 'CALL_TASK_IF_NO_RESPONSE_RECORDED';
}
export type WorkflowDefinition = VisualWorkflowDefinition | LegacyWorkflowDefinition;
export interface Workflow {
  id: string;
  campaignId: string;
  owner: string;
  draft: WorkflowDefinition;
  revision: number;
  publishedVersion: string | null;
  paused: boolean;
  stopped: boolean;
}
export interface Proposal {
  definition: WorkflowDefinition | null;
  notes: string[];
  provider: string;
}
export interface Audience {
  emails?: { stepId: string; name: string; subject: string; body: string }[];
  clientId: string;
  name: string;
  included: boolean;
  reasons: string[];
  subject: string;
  body: string;
}
export interface WorkflowRun {
  id: string;
  clientId: string;
  versionId: string;
  state: string;
  messageStatus: string;
  sentAt: string | null;
  dueAt: string | null;
  subject: string;
  body: string;
  taskStatus: string;
  responseAttemptId: string | null;
  clientName?: string;
  nextStep?: number;
  progress?: StepProgress[];
}
export interface StepProgress {
  stepId: string;
  type: StepType;
  name: string;
  status: string;
  at: string | null;
  dueAt: string | null;
  messageId: string | null;
  subject: string | null;
  body: string | null;
  responseAttemptId: string | null;
}
const base = '/api/v1/outreach/workflows';
const post = <T>(path: string, body?: unknown) => request<T>(`${base}${path}`, { method: 'POST', body, userInitiated: true });
export const workflowApi = {
  list: () => request<Workflow[]>(base),
  advanceDemoClock: (days: number) => post<string>('/demo/advance', { days }),
  generate: (instruction: string, current: WorkflowDefinition) => post<Proposal>('/generate', { instruction, current }),
  save: (id: string, campaignId: string, definition: WorkflowDefinition, revision: number) =>
    request<Workflow>(`${base}/${id}`, { method: 'PUT', body: { campaignId, definition, revision }, userInitiated: true }),
  publish: (w: Workflow) => post<Workflow>(`/${w.id}/publish`, { revision: w.revision }),
  control: (w: Workflow, paused: boolean, emergencyStop = false) => post<Workflow>(`/${w.id}/control`, { paused, emergencyStop }),
  preview: (campaignId: string, definition: WorkflowDefinition) => post<Audience[]>('/preview', { campaignId, definition }),
  runs: (id: string) => request<WorkflowRun[]>(`${base}/${id}/runs`),
  tick: (id: string) => post<WorkflowRun[]>(`/${id}/tick`),
  respond: (id: string, runId: string) => post<WorkflowRun>(`/${id}/runs/${runId}/response`),
};
export const defaultEmail: EmailTemplate = {
  subject: 'Checking in, {firstName}',
  body: 'Hello {firstName},\nIt has been a while since we spoke. If there is anything I can help with, please contact your agent.\n{agentName}',
};
export const checkInDefinition: VisualWorkflowDefinition = {
  schemaVersion: 2,
  trigger: 'CHECK_IN',
  noSuccessfulContactMonths: 6,
  steps: [
    { id: 'eligibility', type: 'ELIGIBILITY', name: 'Check eligibility' },
    { id: 'email-1', type: 'EMAIL', name: 'Check-in email', email: defaultEmail },
    { id: 'wait-1', type: 'WAIT', name: 'Wait before follow-up', businessDays: 5 },
    { id: 'call-1', type: 'CALL_TASK', name: 'Follow-up call' },
    { id: 'end', type: 'END', name: 'End' },
  ],
};
export const workflowExample =
  'Check in after six months without successful contact. Send an email, wait three business days, send a second email if no response is recorded, wait five business days, then create a call task if no response is recorded.';
