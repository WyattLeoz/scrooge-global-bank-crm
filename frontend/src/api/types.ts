// Mirrors the public /api/v1 contracts in services/*/openapi.
import type { components as UserManagementComponents } from './generated/user-management';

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

export type PromotionStatus = 'PENDING' | 'BLOCKED' | 'READY' | 'TRANSFERRING' | 'COMPLETING' | 'CANCELLING' | 'COMPLETED' | 'CANCELLED';

export interface PromotionTransition {
  transitionId: string;
  status: PromotionStatus;
  remainingAssignmentCount?: number;
  blockActive?: boolean;
  transferTargetAgentId?: string | null;
}

export interface EmailChangeRequest {
  requestId: string;
  status: 'PENDING' | 'APPLYING' | 'COMPLETED' | 'FAILED' | 'EXPIRED';
  expiresAt: string;
}

export type SourceService = UserManagementComponents['schemas']['AuditEventResponse']['sourceService'];
export type AuditOutcome = 'SUCCEEDED' | 'DENIED' | 'FAILED';

export interface AuditEvent {
  eventId: string;
  sourceService: SourceService;
  legalEntityId: string;
  actorId: string;
  userId: string | null;
  clientId: string | null;
  accountId: string | null;
  transactionId?: string | null;
  caseId?: string | null;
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
export type VerificationStatus = 'UNVERIFIED' | 'PENDING_SUBMISSION' | 'PROCESSING' | 'MANUAL_REVIEW_REQUIRED' | 'APPROVED' | 'REJECTED';
export type VerificationFailureReason = 'NRIC_CHECKSUM_INVALID' | 'NRIC_BIRTH_YEAR_MISMATCH';

export interface PublicOnboardingInfoResponse {
  clientId: string;
  clientFirstName: string;
  expiresAt: string;
  firstName?: string;
  requirements?: Record<string, string>;
}

export interface CreateVerificationLinkResponse {
  token: string;
  verificationUrl: string;
  expiresAt: string;
}

export interface OnboardingCheckItem {
  rule: string;
  label: string;
  outcome: 'PASS' | 'FAIL' | 'UNKNOWN';
  evidence: string;
}

export type ClientDocumentStatus = 'PENDING' | 'READ' | 'PROCESSED' | 'FAILED' | 'UNSUPPORTED' | 'REJECTED';

export interface ClientDocumentResponse {
  id: string;
  clientId: string;
  documentType: string;
  filename: string;
  mimeType: string;
  sizeBytes: number;
  status: ClientDocumentStatus | string;
  presignedUrl?: string | null;
  downloadUrl?: string | null;
  checkResults?: OnboardingCheckItem[] | null;
  checkResultsJson?: string | null;
  extractionJson?: string | null;
  uploadedAt: string;
}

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
  action: 'CREATE' | 'READ' | 'UPDATE' | 'VERIFY' | 'DELETE' | 'NOTE_ADDED' | 'NOTE_UPDATED' | 'NOTE_DELETED';
  outcome: string;
  description: string;
  occurredAt: string;
  correlationId?: string;
  auditRecord: ClientAuditRecord | null;
}

/**
 * Attribute names and values are "|"-joined; a literal "|" or "\" in a value is backslash-escaped. A create has every
 * before value empty and a delete every after value. Events recorded before field values were kept have no attribute names.
 */
export interface ClientAuditRecord {
  operation: 'CREATE' | 'READ' | 'UPDATE' | 'DELETE' | 'VERIFY';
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

export type ImportRunStatus = 'RUNNING' | 'SUCCEEDED' | 'PARTIALLY_SUCCESSFUL' | 'FAILED';

/** One scheduled pull of transactions from the core banking system. Kept for 30 days. */
export interface ImportRun {
  runId: string;
  sourceSystem: string;
  status: ImportRunStatus;
  startedAt: string;
  completedAt: string | null;
  processedCount: number;
  acceptedCount: number;
  rejectedCount: number;
  /** Why the run stopped; null when it finished, even if every record was rejected. pageIndex counts from 0. */
  failure: null | { stage: 'FETCH' | 'SAVE'; category: string; detail: string | null; pageIndex: number | null };
}

export interface ImportRunPage {
  items: ImportRun[];
  page: ClientPageMetadata;
}

export interface ImportRejection {
  rejectionId: string;
  sourceRecordKey: string | null;
  reasonCode: string;
  reasonDetail: string | null;
  occurredAt: string;
}

export interface ImportRejectionPage {
  items: ImportRejection[];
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
