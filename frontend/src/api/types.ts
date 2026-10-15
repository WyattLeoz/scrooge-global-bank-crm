// Mirrors the public /api/v1 contracts in services/*/openapi.

export type UserRole = 'ROOT_ADMIN' | 'ADMIN' | 'AGENT';
export type UserStatus = 'PENDING' | 'ACTIVE' | 'DISABLED' | 'DELETED';

export interface CrmUser {
  id: string;
  firstName: string;
  lastName: string;
  email: string;
  role: UserRole;
  status: UserStatus;
  createdAt: string;
  onboardingCompletedAt: string | null;
}

export interface UserPage {
  items: CrmUser[];
  page: number;
  size: number;
  totalItems: number;
}

export interface UserCommandResponse {
  commandId: string;
  status: 'ACCEPTED' | 'COMPLETED';
}

export type PromotionStatus = 'PENDING' | 'BLOCKED' | 'READY' | 'COMPLETED' | 'CANCELLED';

export interface PromotionTransition {
  transitionId: string;
  status: PromotionStatus;
}

export interface EmailChangeRequest {
  requestId: string;
  status: 'PENDING' | 'APPLYING' | 'COMPLETED' | 'FAILED' | 'EXPIRED';
  expiresAt: string;
}

export type SourceService = 'USER_MANAGEMENT' | 'CLIENT_MANAGEMENT' | 'ACCOUNT_MANAGEMENT';
export type AuditOutcome = 'SUCCEEDED' | 'DENIED' | 'FAILED';

export interface AuditEvent {
  eventId: string;
  sourceService: SourceService;
  legalEntityId: string;
  actorId: string;
  userId: string | null;
  clientId: string | null;
  accountId: string | null;
  action: string;
  outcome: AuditOutcome;
  reasonCode: string | null;
  occurredAt: string;
  correlationId: string;
}

export interface AuditEventPage {
  items: AuditEvent[];
  page: number;
  size: number;
  totalItems: number;
}

export type ClientLifecycle = 'INACTIVE' | 'ACTIVE' | 'DELETED';
export type VerificationStatus = 'UNVERIFIED' | 'APPROVED' | 'REJECTED';
export type VerificationFailureReason = 'NRIC_CHECKSUM_INVALID' | 'NRIC_BIRTH_YEAR_MISMATCH';

export interface ClientProfile {
  firstName: string;
  lastName: string;
  dateOfBirth: string;
  gender: string;
  email: string;
  phoneNumber: string;
  address: string;
  city: string;
  state: string;
  country: string;
  postalCode: string;
}

export interface Client extends ClientProfile {
  clientId: string;
  legalEntityId: string;
  owningAgentId: string;
  lifecycle: ClientLifecycle;
  verificationStatus: VerificationStatus;
  verificationFailureReason: VerificationFailureReason | null;
  nricMasked: string | null;
  recordVersion: number;
  createdAt: string;
  updatedAt: string;
}

export interface ClientPageMetadata {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface ClientPage {
  items: Client[];
  page: ClientPageMetadata;
}

export interface ClientActivity {
  eventId: string;
  clientId: string;
  actorId: string;
  action: 'CREATE' | 'READ' | 'UPDATE' | 'VERIFY' | 'DELETE';
  outcome: string;
  description: string;
  occurredAt: string;
  correlationId?: string;
  auditRecord: ClientAuditRecord | null;
}

/** Attribute names and values are "|"-joined; a literal "|" or "\" in a value is backslash-escaped. */
export interface ClientAuditRecord {
  operation: 'CREATE' | 'READ' | 'UPDATE' | 'DELETE';
  attributeName: string;
  beforeValue: string;
  afterValue: string;
  agentId: string;
  clientId: string;
  dateTime: string;
  reason: string | null;
}

export interface ClientActivityPage {
  items: ClientActivity[];
  page: ClientPageMetadata;
}

export interface CreateAccountRequest {
  clientId: string;
  accountType: string;
  accountStatus: string;
  openingDate: string;
  initialDeposit: number;
  currency: 'SGD';
  branchId: string;
}

export interface Account extends CreateAccountRequest {
  accountId: string;
  createdAt: string;
  recordVersion: number;
}

export interface AccountPage {
  items: Account[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

// --- Meeting Copilot (services/meeting-copilot) ---

export type MeetingOrigin = 'CRM' | 'CALENDAR';

export interface Meeting {
  id: string;
  title: string;
  scheduledStart: string;
  scheduledEnd: string;
  origin: MeetingOrigin;
  // Optional: a service that does not report them (the real one today) simply omits them.
  clientId?: string;
  clientName?: string;
  /** A prep workspace opened without a scheduled meeting; it has no real time to show. */
  prepOnly?: boolean;
}

export interface MeetingPage {
  items: Meeting[];
}

export type ConnectorId = 'gmail' | 'calendar' | 'zoom' | 'drive';

export interface ConnectorState {
  status?: 'CONNECTED' | 'NOT_CONNECTED' | 'NEEDS_REAUTH' | 'NOT_CONFIGURED';
  revocationConfirmed?: boolean | null;
  id: ConnectorId;
  connected: boolean;
  account: string | null;
  lastSyncedAt: string | null;
}

/** `items` is only present when the service reports per-connector state; the flags are always there. */
export interface ConnectorStatus {
  gmailEnabled: boolean;
  calendarEnabled: boolean;
  items?: ConnectorState[];
}

export type DocumentKind =
  | 'MEETING_BRIEF'
  | 'TALKING_POINTS'
  | 'FOLLOW_UP_EMAIL'
  | 'CLIENT_RECAP'
  | 'ACTION_ITEM_SUMMARY'
  | 'PROPOSAL_OUTLINE';
export type DocumentStatus = 'NOT_GENERATED' | 'GENERATING' | 'READY_FOR_REVIEW' | 'NEEDS_REVIEW' | 'APPROVED' | 'GENERATION_FAILED';

export interface DocumentReadiness {
  documentId: string;
  kind: DocumentKind;
  status: DocumentStatus;
  version: number;
}

export interface MeetingDetail extends Meeting {
  readiness: DocumentReadiness[];
}

export type SourceKind =
  | 'CRM_PROFILE'
  | 'CRM_GOAL'
  | 'CRM_NOTE'
  | 'CRM_DOCUMENT_STATUS'
  | 'CRM_INTERACTION'
  | 'BANK_TRANSACTION_SUMMARY'
  | 'GMAIL_THREAD'
  | 'CALENDAR_EVENT'
  | 'ZOOM_MEETING_NOTE'
  | 'DRIVE_DOCUMENT';

/** What a source's preview shows beyond its text. The real service does not send these yet, so every part is optional. */
export interface SourceDetail {
  heading: string;
  subheading?: string;
  /** Already formatted for display, for example "1 Oct 2026 · 2:00 PM". */
  when?: string;
  where?: string;
}

export interface ContextItem {
  id: string;
  sourceKind: SourceKind;
  sourceRef: string;
  occurredAt: string;
  content: string;
  ordinal: number;
  title: string | null;
  sourceUrl: string | null;
  detail?: SourceDetail;
}

/** "Everything gathered so far" - never a live view of every source, and empty (itemCount 0) before the first message. */
export interface ContextSnapshot {
  id: string | null;
  meetingId: string;
  builtAt: string | null;
  itemCount: number;
  budgetUsed: number;
  items: ContextItem[];
}

export type MessageRole = 'AGENT' | 'ASSISTANT';

/** A clean citation chip - never a raw `[SOURCE_KIND ref]` tag. `sourceUrl` is null unless the source genuinely has a deep link. */
export interface SourceCitation {
  sourceType: SourceKind;
  sourceId: string;
  title: string | null;
  timestamp: string;
  sourceUrl: string | null;
}

export interface ConversationMessage {
  id: string;
  role: MessageRole;
  content: string;
  createdAt: string;
  sources: SourceCitation[];
}

export interface ConversationMessagePage {
  items: ConversationMessage[];
}

/** One conversation in a client's prep. A client accumulates many, like a chat history; each keeps growing. */
export interface ChatSummary {
  id: string;
  title: string;
  createdAt: string;
  updatedAt: string;
  messageCount: number;
  preview: string;
}

export interface ChatPage {
  items: ChatSummary[];
}

export interface GeneratedDocument {
  id: string;
  meetingId: string;
  packId: string;
  kind: DocumentKind;
  status: DocumentStatus;
  version: number;
  body: string;
  createdAt: string;
  updatedAt: string;
}

export interface SourceReference {
  id: string;
  documentId: string;
  sourceKind: SourceKind;
  sourceRef: string;
  occurredAt: string;
  title: string | null;
  sourceUrl: string | null;
}

export interface SourceReferencePage {
  items: SourceReference[];
}
