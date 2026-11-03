import { apiUrl } from '@/runtime-config';
import { API_MODE, ApiError, getAccessToken, request, type FieldError } from './http';
import type { ClientNoteKind } from './schema';

export const CASE_STATUSES = ['NEW', 'IN_REVIEW', 'NEEDS_INFORMATION', 'ESCALATED', 'APPROVED', 'REJECTED', 'COMPLETED'] as const;
export type CaseStatus = (typeof CASE_STATUSES)[number];

export const REQUEST_CATEGORIES = ['PERSONAL_DETAILS_CHANGE', 'TRANSACTION_DISPUTE', 'GENERAL_ENQUIRY'] as const;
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
  PERSONAL_DETAILS_CHANGE: 'Personal details change',
  TRANSACTION_DISPUTE: 'Transaction dispute',
  GENERAL_ENQUIRY: 'General enquiry',
};

// Mirrors the backend rule: these moves cannot be made without a written reason.
export const REASON_REQUIRED: readonly CaseStatus[] = ['ESCALATED', 'REJECTED', 'NEEDS_INFORMATION'];

export type CaseSource = 'MANUAL' | 'GMAIL';

export interface CaseSummary {
  caseNumber: string;
  category: RequestCategory;
  clientName: string;
  clientRef: string;
  details: string;
  status: CaseStatus;
  flaggedByMe: boolean;
  /** The assigned agent's User Management id, for their name. */
  assignedUserId: string;
  nextStatuses: CaseStatus[];
  version: number;
  createdAt: string;
  updatedAt: string;
  source: CaseSource;
  clientEmail: string | null;
  subject: string | null;
  receivedAt: string | null;
  /** A model id, KEYWORD_RULES, AGENT, or null for manual cases. */
  classifiedBy: string | null;
  classificationConfidence: number | null;
  classificationReason: string | null;
  categoryNeedsReview: boolean;
  requirementsOutstanding: boolean;
  /** From the case service: Send reply can email the client in their thread; otherwise the reply is copied. */
  replyByEmail: boolean;
  /** The first of the agent's priority rules the case matches; null when none does or the case is closed. */
  priority: PriorityMatch | null;
  /** When the client is owed an answer: working days after opening, by category. Null only for a few cases opened during a rollout. */
  dueAt: string | null;
  /** How an open case stands against its deadline; null when closed or it has none. */
  deadline: DeadlineState | null;
}

/** DUE_SOON is within a day. */
export type DeadlineState = 'ON_TRACK' | 'DUE_SOON' | 'OVERDUE';

/** One of the agent's open cases, as Follow-ups needs it: no details or email text. */
export interface OpenClientCase {
  caseNumber: string;
  /** The Client Management client id. */
  clientRef: string;
  clientName: string;
  category: RequestCategory;
  status: CaseStatus;
  dueAt: string | null;
  deadline: DeadlineState | null;
}

export interface CompletedClientCase {
  caseNumber: string;
  clientRef: string;
  clientName: string;
  category: RequestCategory;
  completedAt: string;
  /** Completed by the client's previous agent, before the client moved to this one, who can't open the case. */
  handedOver?: boolean;
}

/** The agent's open cases, soonest due first, and those completed in the last 30 days. */
export interface ClientCases {
  open: OpenClientCase[];
  completed: CompletedClientCase[];
}

/** Rule number (1 is most urgent), the rule's name, and why the case matches it. */
export interface PriorityMatch {
  rank: number;
  rule: string;
  because: string[];
}

/** Every condition given must hold; one left out is not checked. */
export interface PriorityConditions {
  categories?: RequestCategory[] | null;
  statuses?: CaseStatus[] | null;
  /** The email mentions any of these words or phrases. */
  words?: string[] | null;
  clientWaitingHours?: number | null;
  openForDays?: number | null;
  noChangeForDays?: number | null;
  amountAtLeast?: number | null;
  categoryUnconfirmed?: boolean | null;
  flagged?: boolean | null;
  /** Due within this many hours or already overdue; 0 means overdue only. */
  dueWithinHours?: number | null;
}

export interface PriorityRule {
  name: string;
  when: PriorityConditions;
}

/** custom is false while the agent is using the default rules. */
export interface AgentPriorityRules {
  rules: PriorityRule[];
  custom: boolean;
}

/** Statuses a rule may use: closed cases have no priority. */
export const OPEN_STATUSES: readonly CaseStatus[] = ['NEW', 'IN_REVIEW', 'NEEDS_INFORMATION', 'ESCALATED', 'APPROVED'];

export type CaseEventType =
  | 'CREATED'
  | 'STATUS_CHANGED'
  | 'EDITED'
  | 'FLAGGED'
  | 'UNFLAGGED'
  | 'CLASSIFIED'
  | 'REQUIREMENT_UPDATED'
  | 'REPLY_SENT'
  | 'CLIENT_REPLIED'
  | 'MEETING_NOTE_ADDED'
  | 'MEETING_NOTE_REMOVED';

export interface CaseEvent {
  type: CaseEventType;
  actorId: string;
  fromStatus: CaseStatus | null;
  toStatus: CaseStatus | null;
  note: string | null;
  occurredAt: string;
}

export type RequirementStatus = 'PENDING' | 'RECEIVED' | 'NOT_APPLICABLE';

/** Profile fields an agent confirmed when completing a personal-details case; fields left out stay as they are. */
export interface ProfileChanges {
  firstName?: string;
  lastName?: string;
  email?: string;
  phoneNumber?: string;
  address?: string;
  postalCode?: string;
}

export interface CaseRequirement {
  code: string;
  label: string;
  guidance: string;
  status: RequirementStatus;
  attachmentId: string | null;
  note: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface CaseMessage {
  id: string;
  direction: 'INBOUND' | 'OUTBOUND';
  fromAddress: string;
  toAddress: string | null;
  subject: string | null;
  body: string;
  occurredAt: string;
  sentBy: string | null;
}

/** READING: sent to the document reader, no result yet. */
export type ReadingStatus = 'READING' | 'READ' | 'UNSUPPORTED' | 'UNREADABLE' | 'FAILED';
export type DocumentType = 'IDENTITY' | 'ADDRESS_PROOF' | 'STATEMENT' | 'OTHER';

/** What a document is, as the extraction model read it. */
export type DocumentKind =
  | 'ID_CARD'
  | 'PASSPORT'
  | 'UTILITY_BILL'
  | 'BANK_STATEMENT'
  | 'CARD_STATEMENT'
  | 'TELCO_STATEMENT'
  | 'TENANCY_AGREEMENT'
  | 'MARRIAGE_CERTIFICATE'
  | 'DEED_POLL'
  | 'OTHER'
  | 'UNREADABLE';

export interface AttachmentReading {
  status: ReadingStatus;
  kind: DocumentKind | null;
  documentType: DocumentType | null;
  /** The checklist item this document is evidence for; the agent decides whether to use it. */
  suggestedRequirement: string | null;
  suggestedLabel: string | null;
  detail: string | null;
  readAt: string;
  /** Why the reading should not be taken at face value; empty when there are none. */
  warnings: ReadingWarning[];
}

/** A flag the document reader set on a reading, with what it means for the agent. */
export interface ReadingWarning {
  code: 'INSTRUCTIONS' | 'ONE_SIDE' | 'DATES_CONTRADICT' | 'FUTURE_DATE';
  label: string;
}

export type CheckOutcome = 'PASS' | 'FAIL' | 'UNKNOWN';

/** One rule a document was checked against, by code, with why it came out so. */
export interface DocumentCheck {
  rule: string;
  label: string;
  outcome: CheckOutcome;
  evidence: string;
}

/** An attachment, what was read off it and, for the checklist item it is evidence for, every check. */
export interface CheckedDocument {
  attachmentId: string;
  filename: string;
  status: ReadingStatus | null;
  detail: string | null;
  kind: DocumentKind | null;
  kindLabel: string | null;
  requirement: string | null;
  requirementLabel: string | null;
  read: {
    issuer: string | null;
    names: string[];
    address: string | null;
    issueDate: string | null;
    expiryDate: string | null;
    periodFrom: string | null;
    periodTo: string | null;
    transactions: number;
    /** What the client's email asks the profile to change to, for prefilling the profile update. */
    requestedAddress: string | null;
    requestedName: string | null;
  } | null;
  checks: DocumentCheck[];
  model: string | null;
  readAt: string | null;
  warnings: ReadingWarning[];
}

export interface CaseAttachment {
  id: string;
  filename: string;
  mimeType: string;
  sizeBytes: number;
  receivedAt: string;
  reading: AttachmentReading | null;
}

export interface CaseDetail {
  requestCase: CaseSummary;
  timeline: CaseEvent[];
  requirements: CaseRequirement[];
  messages: CaseMessage[];
  attachments: CaseAttachment[];
  /** The earlier open case this one looks like a repeat of, offered only to the case's own agent. */
  repeatOf?: RepeatSuggestion | null;
  /** The case this one was merged into as a repeat. */
  mergedInto?: string | null;
}

/** How the agent's own closed cases in a case's category ended. Fixed fields only: no details, notes or email text. */
export interface SimilarCases {
  completed: number;
  rejected: number;
  /** Median hours from opening to completion; null when none was completed. */
  typicalHours: number | null;
  /** How often each checklist item was received or not needed, over the completed cases. */
  checklist: { code: string; label: string; received: number; notApplicable: number; of: number }[];
  /** The closest few: most in common with this case, then most recently closed. */
  closest: SimilarCase[];
}

export interface SimilarCase {
  caseNumber: string;
  outcome: CaseStatus;
  openedAt: string;
  closedAt: string;
  hoursTaken: number;
  checklist: { code: string; label: string; status: RequirementStatus }[];
  /** What it shares with this case; empty when it is listed for being recent. */
  inCommon: string[];
}

/** An earlier open case for the same client and category that this one seems to repeat. Nothing merges until the agent says so. */
export interface RepeatSuggestion {
  caseNumber: string;
  status: CaseStatus;
  createdAt: string;
  subject: string | null;
  /** Same client and category, when it opened, then what the two have in common. */
  reasons: string[];
}

export type ContextStatus = 'AVAILABLE' | 'NOT_LINKED' | 'NOT_VISIBLE' | 'UNAVAILABLE';
export type ObservationKind = 'AMOUNT_MENTIONED' | 'POSSIBLE_DUPLICATE' | 'FAILED_THEN_CHARGED' | 'LONG_PENDING';

/** The client beside a case, read live from Client Management as the signed-in agent. */
export interface CaseClientContext {
  status: ContextStatus;
  /** Why records are missing, when status is not AVAILABLE. */
  message: string | null;
  client: {
    clientId: string;
    firstName: string | null;
    lastName: string | null;
    email: string | null;
    phoneNumber: string | null;
    address: string | null;
    postalCode: string | null;
    lifecycle: string | null;
    verificationStatus: string | null;
    clientSince: string | null;
  } | null;
  accounts: { accountId: string; accountType: string; accountStatus: string; openingDate: string | null; currency: string }[];
  /** Found by rules over the records, not by a model. */
  observations: { kind: ObservationKind; summary: string; transactionIds: string[] }[];
  /** Transactions the observations point at, plus the most recent ones; newest first. */
  transactions: {
    transactionId: string;
    accountId: string;
    accountType: string | null;
    type: 'DEPOSIT' | 'WITHDRAWAL' | string;
    amount: number;
    currency: string;
    occurredAt: string;
    status: string;
    highlighted: boolean;
  }[];
  moreTransactions: boolean;
  pastCases: { caseNumber: string; category: RequestCategory; status: CaseStatus; subject: string | null; createdAt: string }[];
}

/** A suggested reply for the agent to edit; nothing is sent or stored. */
export interface ReplyDraft {
  text: string;
  generatedBy: 'model' | 'template';
  model: string | null;
  facts: string[];
  warnings: string[];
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

/** A case AI proposed from a Client Memory reading, opened by the Agent; its timeline says what it was proposed from. */
export interface ProposedCase extends NewCase {
  proposedFrom: MemorySource;
}

export interface CaseListQuery {
  status?: CaseStatus;
  category?: RequestCategory;
  flagged?: boolean;
  /** Only open cases due within a day or already overdue. */
  dueSoon?: boolean;
  /** A rule number, or 0 for open cases no rule matches. */
  priority?: number;
  /** Most urgent first, or most recently changed first. */
  sort?: 'priority' | 'newest';
  page?: number;
  size?: number;
}

export type MailboxState = 'NOT_CONFIGURED' | 'NOT_CONNECTED' | 'CONNECTED' | 'NEEDS_REAUTH';

export interface MailboxStatus {
  state: MailboxState;
  emailAddress: string | null;
  connectedAt: string | null;
  lastFetchedAt: string | null;
}

export interface MailboxPreferences {
  lookbackDays: number;
  label: string | null;
  skipPromotionsAndSocial: boolean;
  attachmentsOnly: boolean;
  /** Comma-separated words or phrases; any of them must appear. */
  keywords: string | null;
  /** The Gmail search these produce, before the client-sender filter is added. Read-only. */
  query?: string;
}

export interface FetchResult {
  query: string;
  scanned: number;
  alreadyImported: number;
  skippedNotClient: number;
  skippedCalendar: number;
  failed: number;
  createdCases: string[];
  updatedCases: string[];
  /** New emails put on the intake queue; they are sorted into cases in the background. Absent from older services. */
  queued?: number;
  /** Emails already queued by an earlier sync, or already sorted without becoming a case. */
  alreadyQueued?: number;
}

/**
 * Client Request & Case Management service, reached through the dev proxy or the gateway. `X-Agent-Id`
 * is honoured only by the service's `local` profile; deployed profiles identify the agent from the
 * Cognito access token instead. The token is always sent: fetching from Gmail forwards it to Client
 * Management to read the agent's client list.
 */
async function send(agentId: string, path: string, init: { method?: string; body?: unknown; accept?: string } = {}): Promise<Response> {
  const headers: Record<string, string> = { Accept: init.accept ?? 'application/json, application/problem+json', 'X-Agent-Id': agentId };
  if (init.body !== undefined) headers['Content-Type'] = 'application/json';
  const token = getAccessToken();
  if (token) headers.Authorization = `Bearer ${token}`;

  let response: Response;
  try {
    response = await fetch(apiUrl(`/api/v1${path}`), {
      method: init.method ?? 'GET',
      headers,
      credentials: 'same-origin',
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
  if (response.ok) return response;

  const text = await response.text();
  const problem = ((text ? safeParse(text) : undefined) ?? {}) as Record<string, unknown>;
  throw new ApiError({
    status: response.status,
    title: typeof problem.title === 'string' ? problem.title : undefined,
    detail: typeof problem.detail === 'string' ? problem.detail : undefined,
    fieldErrors: Array.isArray(problem.errors) ? (problem.errors as FieldError[]) : [],
  });
}

async function call<T>(agentId: string, path: string, init: { method?: string; body?: unknown } = {}): Promise<T> {
  const response = await send(agentId, path, init);
  const text = await response.text();
  return (text ? safeParse(text) : undefined) as T;
}

function safeParse(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

const cases = (caseNumber: string) => `/cases/${encodeURIComponent(caseNumber)}`;

export function createCasesApi(agentId: string) {
  return {
    list: ({ status, category, flagged, dueSoon, priority, sort, page = 0, size = 20 }: CaseListQuery = {}) => {
      const params = new URLSearchParams({ page: String(page), size: String(size) });
      if (status) params.set('status', status);
      if (category) params.set('category', category);
      if (flagged) params.set('flagged', 'true');
      if (dueSoon) params.set('dueSoon', 'true');
      if (priority !== undefined) params.set('priority', String(priority));
      if (sort) params.set('sort', sort);
      return call<CasePage>(agentId, `/cases?${params}`);
    },
    /** My open and recently completed cases, for warnings and check-ins on Follow-ups. */
    byClient: () => call<ClientCases>(agentId, '/cases/by-client'),
    /**
     * Admins, after a client transfer: each open case of the agent the clients came from goes to the agent Client
     * Management now gives its client. The mock workspace has no admin case service, so nothing moves there.
     */
    handOver: (fromAgentId: string) =>
      API_MODE === 'mock'
        ? request<CaseHandover>('/api/v1/cases/handovers', { method: 'POST', body: { fromAgentId }, userInitiated: true })
        : call<CaseHandover>(agentId, '/cases/handovers', { method: 'POST', body: { fromAgentId } }),
    priorityRules: () => call<AgentPriorityRules>(agentId, '/cases/priority-rules'),
    savePriorityRules: (rules: PriorityRule[]) =>
      call<AgentPriorityRules>(agentId, '/cases/priority-rules', { method: 'PUT', body: { rules } }),
    resetPriorityRules: () => call<AgentPriorityRules>(agentId, '/cases/priority-rules', { method: 'DELETE' }),
    /** The AI's rules for the agent to check; nothing is saved. */
    draftPriorityRules: (instruction: string, current: PriorityRule[]) =>
      call<{ rules: PriorityRule[]; notes: string }>(agentId, '/cases/priority-rules/draft', {
        method: 'POST',
        body: { instruction, current },
      }),
    get: (caseNumber: string) => call<CaseDetail>(agentId, cases(caseNumber)),
    create: (body: NewCase | ProposedCase) => call<CaseDetail>(agentId, '/cases', { method: 'POST', body }),
    edit: (caseNumber: string, body: Partial<NewCase> & { dueAt?: string }) =>
      call<CaseDetail>(agentId, cases(caseNumber), { method: 'PATCH', body }),
    changeStatus: (caseNumber: string, targetStatus: CaseStatus, reason?: string, profileChanges?: ProfileChanges) =>
      call<CaseDetail>(agentId, `${cases(caseNumber)}/status`, { method: 'POST', body: { targetStatus, reason, profileChanges } }),
    confirmCategory: (caseNumber: string) => call<CaseDetail>(agentId, `${cases(caseNumber)}/category/confirm`, { method: 'POST' }),
    updateRequirement: (
      caseNumber: string,
      code: string,
      body: { status: RequirementStatus; attachmentId?: string | null; note?: string },
    ) => call<CaseDetail>(agentId, `${cases(caseNumber)}/requirements/${encodeURIComponent(code)}`, { method: 'PUT', body }),
    clientContext: (caseNumber: string) => call<CaseClientContext>(agentId, `${cases(caseNumber)}/client-context`),
    documentChecks: (caseNumber: string) => call<{ documents: CheckedDocument[] }>(agentId, `${cases(caseNumber)}/document-checks`),
    /** Stored meeting notes; with find, also the client's meetings from the agent's Calendar and notetaker. Nothing is stored by looking. */
    meetings: (caseNumber: string, find = false) =>
      call<MeetingOverview>(agentId, `${cases(caseNumber)}/meetings${find ? '?find=true' : ''}`),
    addMeeting: (caseNumber: string, transcriptId: string) =>
      call<MeetingNote>(agentId, `${cases(caseNumber)}/meetings`, { method: 'POST', body: { transcriptId } }),
    removeMeeting: (caseNumber: string, noteId: string) =>
      call<void>(agentId, `${cases(caseNumber)}/meetings/${encodeURIComponent(noteId)}`, { method: 'DELETE' }),
    replyDraft: (caseNumber: string) => call<ReplyDraft>(agentId, `${cases(caseNumber)}/reply-draft`, { method: 'POST' }),
    reply: (caseNumber: string, body: string) =>
      call<CaseDetail>(agentId, `${cases(caseNumber)}/replies`, { method: 'POST', body: { body } }),
    attachment: async (caseNumber: string, attachmentId: string) =>
      (await send(agentId, `${cases(caseNumber)}/attachments/${encodeURIComponent(attachmentId)}`, { accept: '*/*' })).blob(),
    readAttachment: (caseNumber: string, attachmentId: string) =>
      call<CaseDetail>(agentId, `${cases(caseNumber)}/attachments/${encodeURIComponent(attachmentId)}/reading`, { method: 'POST' }),
    similar: (caseNumber: string) => call<SimilarCases>(agentId, `${cases(caseNumber)}/similar`),
    /** Merges this case into the earlier one it repeats; answers with the case that carries on. */
    merge: (caseNumber: string, into: string) =>
      call<CaseDetail>(agentId, `${cases(caseNumber)}/merge`, { method: 'POST', body: { caseNumber: into } }),
    notARepeat: (caseNumber: string, of: string) =>
      call<CaseDetail>(agentId, `${cases(caseNumber)}/not-a-repeat`, { method: 'POST', body: { caseNumber: of } }),
    flag: (caseNumber: string) => call<CaseDetail>(agentId, `${cases(caseNumber)}/flag`, { method: 'PUT' }),
    unflag: (caseNumber: string) => call<CaseDetail>(agentId, `${cases(caseNumber)}/flag`, { method: 'DELETE' }),
  };
}

export function createMailboxApi(agentId: string) {
  return {
    status: () => call<MailboxStatus>(agentId, '/mailbox'),
    connect: () => call<{ authorizationUrl: string }>(agentId, '/mailbox/connect', { method: 'POST' }),
    disconnect: () => call<MailboxStatus>(agentId, '/mailbox/disconnect', { method: 'POST' }),
    preferences: () => call<MailboxPreferences>(agentId, '/mailbox/preferences'),
    savePreferences: (body: MailboxPreferences) => call<MailboxPreferences>(agentId, '/mailbox/preferences', { method: 'PUT', body }),
    fetch: () => call<FetchResult>(agentId, '/mailbox/fetch', { method: 'POST' }),
    /** A new email from the agent's Gmail to one of their clients. The mock workspace answers it locally. */
    sendToClient: (body: { clientId: string; subject: string; body: string }) =>
      API_MODE === 'mock'
        ? request<SentClientEmail>('/api/v1/mailbox/messages', { method: 'POST', body, userInitiated: true })
        : call<SentClientEmail>(agentId, '/mailbox/messages', { method: 'POST', body }),
    /** Reads a transcript or typed notes about one client for client memory. Stores nothing; the mock workspace answers it locally. */
    readMemory: (body: ReadMemoryRequest) =>
      API_MODE === 'mock'
        ? request<MemoryReading>('/api/v1/mailbox/client-memory/readings', { method: 'POST', body, userInitiated: true })
        : call<MemoryReading>(agentId, '/mailbox/client-memory/readings', { method: 'POST', body }),
    /** Meetings with the Agent's clients from their own calendar, for the brief; the mock workspace answers it locally. */
    agenda: () =>
      API_MODE === 'mock'
        ? request<ClientAgenda>('/api/v1/mailbox/client-memory/meetings')
        : call<ClientAgenda>(agentId, '/mailbox/client-memory/meetings'),
    /** The Agent debriefed a meeting that ended, or had nothing to add, so it is not asked about again. */
    answerDebrief: (body: { eventId: string; clientId: string; outcome: 'DEBRIEFED' | 'DISMISSED' }) =>
      API_MODE === 'mock'
        ? request<void>('/api/v1/mailbox/client-memory/meetings/debriefs', { method: 'POST', body, userInitiated: true })
        : call<void>(agentId, '/mailbox/client-memory/meetings/debriefs', { method: 'POST', body }),
    /** Sends the AI notetaker into an upcoming Google Meet call with a client who agreed to it; the mock workspace answers it locally. */
    sendNotetaker: (body: { eventId: string; clientId: string; clientAgreed: boolean }) =>
      API_MODE === 'mock'
        ? request<MeetingNotetaker>('/api/v1/mailbox/client-memory/notetakers', { method: 'POST', body, userInitiated: true })
        : call<MeetingNotetaker>(agentId, '/mailbox/client-memory/notetakers', { method: 'POST', body }),
    /** Takes the notetaker out of the call; its transcript is not offered. */
    stopNotetaker: (id: string) =>
      API_MODE === 'mock'
        ? request<void>(`/api/v1/mailbox/client-memory/notetakers/${encodeURIComponent(id)}`, { method: 'DELETE', userInitiated: true })
        : call<void>(agentId, `/mailbox/client-memory/notetakers/${encodeURIComponent(id)}`, { method: 'DELETE' }),
    /** What the notetaker heard, once its meeting has ended, to read into client memory. Nothing is kept by reading it. */
    notetakerTranscript: (id: string) =>
      API_MODE === 'mock'
        ? request<NotetakerTranscript>(`/api/v1/mailbox/client-memory/notetakers/${encodeURIComponent(id)}/transcript`)
        : call<NotetakerTranscript>(agentId, `/mailbox/client-memory/notetakers/${encodeURIComponent(id)}/transcript`),
    /** Whether reading and speaking client memory are switched on; the mock workspace answers it locally. */
    memoryOptions: () =>
      API_MODE === 'mock'
        ? request<ClientMemoryOptions>('/api/v1/mailbox/client-memory')
        : call<ClientMemoryOptions>(agentId, '/mailbox/client-memory'),
    /** A short-lived address for the browser to stream the Agent's spoken notes to Amazon Transcribe. */
    startSpeech: (clientId: string) =>
      API_MODE === 'mock'
        ? request<SpeechSession>('/api/v1/mailbox/client-memory/speech-sessions', {
            method: 'POST',
            body: { clientId },
            userInitiated: true,
          })
        : call<SpeechSession>(agentId, '/mailbox/client-memory/speech-sessions', { method: 'POST', body: { clientId } }),
    /** Gmail status for the reminders draft; the mock workspace answers it locally. */
    sendingStatus: () => (API_MODE === 'mock' ? request<MailboxStatus>('/api/v1/mailbox') : call<MailboxStatus>(agentId, '/mailbox')),
  };
}

export interface SentClientEmail {
  messageId: string;
  to: string;
  sentAt: string;
}

export type MeetingStatementType = 'NEW_DETAILS' | 'DISPUTE_REASON' | 'CARD_STATUS' | 'TRANSACTION_DETAILS' | 'DOCUMENT_PROMISED' | 'OTHER';

/** What the client said, word for word, and where in the recording. Kept only if the words are in the recording. */
export interface MeetingStatement {
  type: MeetingStatementType;
  quote: string;
  atSeconds: number;
}

/** The checked facts of one meeting. The transcript is never stored. */
export interface MeetingNote {
  id: string;
  /** NOTETAKER, or FIREFLIES for a note added before Fireflies was removed. */
  provider: string;
  title: string;
  startedAt: string;
  durationSeconds: number | null;
  /** The recording's page; only a note added from Fireflies has one. */
  sourceUrl: string | null;
  summary: string;
  statements: MeetingStatement[];
  amounts: string[];
  agentCommitments: string[];
  followUps: string[];
  addedBy: string;
  addedAt: string;
}

/** A past meeting with the client. transcriptId, the notetaker's, is null when only the Calendar knows of it. */
export interface MeetingCandidate {
  transcriptId: string | null;
  title: string;
  startedAt: string;
  durationSeconds: number | null;
  hasTranscript: boolean;
  alreadyAdded: boolean;
}

export type MeetingLookupStatus = 'NOT_RUN' | 'OK' | 'PARTIAL' | 'UNAVAILABLE' | 'NO_CLIENT_EMAIL' | 'CASE_CLOSED' | 'READ_ONLY';

export interface MeetingLookup {
  status: MeetingLookupStatus;
  message: string | null;
}

export interface MeetingOverview {
  notes: MeetingNote[];
  candidates: MeetingCandidate[];
  nextMeeting: { title: string; startsAt: string } | null;
  lookup: MeetingLookup;
}

export type CalendarState = 'NOT_CONFIGURED' | 'NOT_CONNECTED' | 'RECONNECT' | 'CONNECTED';

export interface MeetingSources {
  calendar: {
    state: CalendarState;
    accountEmail: string | null;
    connectedAt: string | null;
    lastUsedAt: string | null;
    /** Connected through an older Gmail grant, so there is no separate Calendar connection to remove. */
    viaGmail: boolean;
  };
  /** True when bundled example meetings stand in for Google Calendar (CRM_MEETINGS_PROVIDER=seed). */
  builtIn: boolean;
}

/** The agent's own meeting source: Google Calendar, with its own Google consent. */
export function createMeetingSourcesApi(agentId: string) {
  return {
    status: () => call<MeetingSources>(agentId, '/mailbox/meeting-sources'),
    connectCalendar: () => call<{ authorizationUrl: string }>(agentId, '/mailbox/meeting-sources/calendar/connect', { method: 'POST' }),
    disconnectCalendar: () => call<void>(agentId, '/mailbox/meeting-sources/calendar', { method: 'DELETE' }),
  };
}

/** A meeting transcript with speakers, or the Agent's own typed notes. */
export type MemorySource = 'TRANSCRIPT' | 'DEBRIEF';

export interface MemoryMoment {
  kind: ClientNoteKind;
  about: string;
  /** The words it came from, found word for word in the text. */
  quote: string;
  atSeconds: number | null;
  happensOn: string | null;
  precision: 'DAY' | 'MONTH' | null;
  remindOn: string | null;
}

export interface MemoryPromise {
  what: string;
  quote: string;
  atSeconds: number | null;
  dueOn: string | null;
  remindOn: string;
}

/** A problem the client raised that a case could settle. Nothing is opened until the Agent opens it. */
export interface ProposedIssue {
  category: RequestCategory;
  about: string;
  quote: string;
  atSeconds: number | null;
}

/** What the case service found worth remembering. Nothing is stored until the Agent saves it as notes. */
export interface MemoryReading {
  clientId: string;
  meetingDate: string;
  speakers: string[];
  agentSpeaker: string | null;
  shortened: boolean;
  moments: MemoryMoment[];
  promises: MemoryPromise[];
  /** Absent from a case service older than case proposals. */
  issues?: ProposedIssue[];
  modelId: string;
}

/**
 * Case numbers that went with their clients to a new agent, and how many open cases stayed. Completed cases stay with
 * the agent who completed them; their check-ins go to the new agent.
 */
export interface CaseHandover {
  moved: string[];
  stayed: number;
  checkIns?: string[];
}

/**
 * The AI notetaker the Agent sent to a meeting. `WAITING` is in the call's lobby, or stuck and needing someone in the call
 * to look; `STOPPED` is taken out by the Agent. `transcript` is true once it left on its own and its transcript is kept.
 */
export interface MeetingNotetaker {
  id: string;
  status: 'JOINING' | 'WAITING' | 'IN_CALL' | 'ENDED' | 'FAILED' | 'STOPPED';
  transcript: boolean;
  /** Set when the bot dropped out of the call before the meeting was due to end: upload the call's transcript instead. */
  note?: string | null;
}

/** What the notetaker heard, as WebVTT, and the speaker taken to be the Agent when that is clear. */
export interface NotetakerTranscript {
  notetakerId: string;
  clientId: string;
  text: string;
  speakers: string[];
  agentSpeaker: string | null;
}

/** One of the Agent's clients at a meeting in their own Google Calendar. */
export interface ClientMeeting {
  eventId: string;
  title: string;
  startsAt: string;
  endsAt: string | null;
  clientId: string;
  clientName: string;
  /** On Google Meet, so the notetaker can join. Absent from a case service older than the notetaker. */
  googleMeet?: boolean;
  /** The notetaker the Agent sent to this meeting for this client, if any. */
  notetaker?: MeetingNotetaker | null;
}

/**
 * The Agent's meetings with their clients: `upcoming` in the next 7 days, and `toDebrief` ended in the last 48 hours and
 * not yet debriefed or dismissed. `message` says why the calendar couldn't be read.
 */
export interface ClientAgenda {
  calendar: 'OK' | 'NOT_CONNECTED' | 'UNAVAILABLE';
  message: string | null;
  /** The notetaker can be sent from here. Absent from a case service older than the notetaker. */
  notetaker?: boolean;
  upcoming: ClientMeeting[];
  toDebrief: ClientMeeting[];
}

export interface ReadMemoryRequest {
  clientId: string;
  source: MemorySource;
  text: string;
  agentSpeaker?: string | null;
  meetingDate?: string | null;
}

export interface ClientMemoryOptions {
  reading: boolean;
  speaking: boolean;
}

/** Where the browser streams 16-bit mono PCM at {@code sampleRate}; it must be opened before {@code expiresAt}. */
export interface SpeechSession {
  url: string;
  languageCode: string;
  sampleRate: number;
  expiresAt: string;
}
