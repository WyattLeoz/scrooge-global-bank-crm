/**
 * Wire contracts of Engagement & Outreach (engagement-outreach-v1.yaml), written by hand for the calls the app makes.
 * Outreach keeps no copy of client facts: names and the rest come from Client Management. Business decisions belong to
 * the service.
 */
export type Role = 'AGENT' | 'ADMIN' | 'ROOT_ADMIN';
export type Channel = 'PHONE' | 'SMS' | 'EMAIL' | 'BRANCH';
export type Direction = 'OUTBOUND' | 'INBOUND';
export type Purpose = 'CAMPAIGN' | 'RELATIONSHIP' | 'SERVICE';
export type Outcome = 'CONNECTED' | 'NO_ANSWER' | 'CALLBACK_REQUESTED' | 'NOT_INTERESTED' | 'INTERESTED' | 'CONVERTED' | 'DO_NOT_CONTACT';
export type ClosureReason = 'DECEASED' | 'ACCOUNT_CLOSED' | 'DO_NOT_CONTACT' | 'CLIENT_DELETED';
export type RuleCode = 'CLOSED' | 'CALLBACK_PENDING' | 'COOLDOWN' | 'ROLLING_LIMIT' | 'DAILY_LIMIT';
export interface Violation {
  code: RuleCode;
  message: string;
  availableFrom?: string | null;
}
export interface PageMetadata {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}
export interface Page<T> {
  items: T[];
  page: PageMetadata;
}
/** One of the caller's open callbacks. The client is named from the Agent's own client list. */
export interface QueueItem {
  itemId: string;
  kind: 'CALLBACK';
  client: { clientId: string };
  whyInQueue: string;
  dueAt: string;
  overdue: boolean;
}
export interface QueueQuery {
  /** Callbacks due before this instant; the service defaults to the end of today, Singapore time. */
  until?: string;
  /** 1 to 200; the service defaults to 100. */
  limit?: number;
}
export interface QueueResponse {
  items: QueueItem[];
}
/** A source the Follow-ups board could not read; what it would have added is left out. */
export type FollowUpSource = 'CLIENTS' | 'REMINDERS' | 'CASES';
export type FollowUpBoardKind = 'BIRTHDAY' | 'MILESTONE' | 'ANNIVERSARY' | 'NOTE' | 'PROMISE' | 'CASE_FIXED' | 'CALLBACK';
export type FollowUpBoardColumn = 'OVERDUE' | 'TODAY' | 'WEEK';
/** One reason on the board; only the fields for its kind are present. */
export interface FollowUpBoardReason {
  id: string;
  kind: FollowUpBoardKind;
  column: FollowUpBoardColumn;
  date: string;
  /** Client memory reasons: done and snoozed in Client Management under this key. */
  reminderKey?: string;
  age?: number;
  years?: number;
  note?: { noteId: string; clientId: string; clientName: string; body: string; remindOn: string };
  completedCase?: {
    caseNumber: string;
    clientRef: string;
    clientName: string;
    category: string;
    completedAt: string;
    handedOver: boolean;
  };
  callback?: QueueItem;
}
export interface FollowUpBoardOpenCase {
  caseNumber: string;
  clientRef: string;
  clientName: string;
  category: string;
  status: string;
  dueAt: string | null;
  deadline: string | null;
}
/** GET /api/v1/follow-ups: the board merged by Engagement & Outreach from every source. */
export interface FollowUpBoardResponse {
  today: string;
  items: {
    clientId: string;
    clientName: string;
    column: FollowUpBoardColumn;
    date: string;
    reasons: FollowUpBoardReason[];
    openCases: FollowUpBoardOpenCase[];
  }[];
  openCases: FollowUpBoardOpenCase[];
  unavailable: FollowUpSource[];
}
export interface AgentSummary {
  /** contactedThisWeek counts distinct clients this Agent contacted since Monday, Singapore time. */
  totals: { callbacksDueToday: number; contactedThisWeek: number };
}
export interface Attempt {
  attemptId: string;
  occurredAt: string;
  recordedAt: string;
  agentId: string;
  direction: Direction;
  channel: Channel;
  purpose: Purpose;
  outcome: Outcome;
  durationSec?: number | null;
  notes?: string | null;
  callbackAt?: string | null;
  ruleOverrides: string[];
  backdated: boolean;
}
export interface AttemptQuery {
  page: number;
  size: number;
  outcome?: Outcome;
  channel?: Channel;
  from?: string;
  to?: string;
}
/** The service rejects fields it does not know. */
export interface LogAttemptRequest {
  direction: Direction;
  channel: Channel;
  purpose: Purpose;
  outcome: Outcome;
  callbackAt?: string | null;
  occurredAt?: string | null;
  durationSec?: number | null;
  notes?: string | null;
  acknowledgedViolations?: RuleCode[];
}
export interface LogAttemptResponse {
  attempt: Attempt;
  summary: string;
  effects: {
    callback?: { callbackId: string; dueAt: string } | null;
    resolvedCallbackId?: string | null;
    closure?: { closureId: string; reason: ClosureReason } | null;
    cooldownUntil?: string | null;
    warnings: string[];
  };
}
