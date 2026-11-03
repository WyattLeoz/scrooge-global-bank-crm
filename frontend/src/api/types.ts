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
export type AuditOutcome = 'SUCCEEDED' | 'DENIED' | 'FAILED' | 'PARTIALLY_SUCCESSFUL';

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
  /** Where the action came from when the actor alone does not say, such as AI_PROPOSED. */
  origin?: string | null;
  /** Non-personal facts some sources record with the action, such as the lake's data version and row counts. */
  details?: Record<string, string | number | boolean>;
}

export interface AuditEventPage {
  items: AuditEvent[];
  page: number;
  size: number;
  totalItems: number;
}

export type ClientLifecycle = 'INACTIVE' | 'ACTIVE' | 'DELETED';
export type VerificationStatus = 'UNVERIFIED' | 'PENDING_SUBMISSION' | 'PROCESSING' | 'MANUAL_REVIEW_REQUIRED' | 'APPROVED' | 'REJECTED';

export interface PublicOnboardingInfoResponse {
  clientId: string;
  clientFirstName: string;
  expiresAt: string;
  firstName?: string;
  requirements?: Record<string, string>;
}

/** POST /api/v1/clients/{clientId}/erasure (Admin only). */
export interface ClientErasure {
  clientId: string;
  erasedAt: string;
  alreadyErased: boolean;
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

/**
 * What the create and edit forms send. `nric` is required on create and sent on an edit only when it
 * changes; the API never returns it, so it is not part of {@link ClientProfile}.
 */
export interface ClientProfileInput extends ClientProfile {
  nric?: string;
}

export interface Client extends ClientProfile {
  clientId: string;
  legalEntityId: string;
  owningAgentId: string;
  lifecycle: ClientLifecycle;
  verificationStatus: VerificationStatus;
  /** `*****567A`, or null when no NRIC/FIN is recorded. The full value is never returned. */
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
  action:
    | 'CREATE'
    | 'READ'
    | 'UPDATE'
    | 'VERIFY'
    | 'DELETE'
    | 'NOTE_ADDED'
    | 'NOTE_UPDATED'
    | 'NOTE_DELETED'
    | 'VERIFICATION_LINK_SENT'
    | 'REMINDER_COMPLETED'
    | 'REMINDER_SNOOZED'
    | 'REMINDER_REOPENED';
  outcome: string;
  description: string;
  occurredAt: string;
  correlationId?: string;
  auditRecord: ClientAuditRecord | null;
}

/**
 * One client audit event in the Appendix 2 shape. Attribute names and values are "|"-joined; a literal "|" or "\" in a
 * value is backslash-escaped. An update or verification lists each changed attribute; a create, read or delete has the
 * one attribute "Client ID". Updates recorded before field values were kept have no attribute names.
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

/** SKIPPED: the bank sent a file already imported, so nothing was written. */
export type ImportRunStatus = 'RUNNING' | 'SUCCEEDED' | 'PARTIALLY_SUCCESSFUL' | 'FAILED' | 'SKIPPED';

/**
 * The bank file a run imported. The name and size come from the file server's listing; the SHA-256, the detected
 * format (CSV_V1, XLSX, XML, JSON, BINARY, TEXT or EMPTY) and the trailer's record count are known only once the file
 * has been read, so a run that is still running or failed early may not have them.
 */
export interface ImportRunFile {
  name: string;
  sizeBytes: number;
  sha256: string | null;
  format: string | null;
  expectedRecordCount: number | null;
}

/**
 * Why the run stopped. FETCH is reading from the file server, VALIDATE is checking the whole file before anything is
 * written, SAVE is storing the records. lineNumber counts from 1; pageIndex (from 0) is only set by the older API import.
 */
export interface ImportRunFailure {
  stage: 'FETCH' | 'VALIDATE' | 'SAVE';
  category: string;
  detail: string | null;
  lineNumber: number | null;
  pageIndex: number | null;
}

/** One bank transaction file picked up by the scheduled import. Kept for 30 days. */
export interface ImportRun {
  runId: string;
  sourceSystem: string;
  status: ImportRunStatus;
  startedAt: string;
  completedAt: string | null;
  processedCount: number;
  acceptedCount: number;
  rejectedCount: number;
  /** null when the file server couldn't be listed, so no file was picked up. */
  file: ImportRunFile | null;
  /** Why the run stopped, or why a SKIPPED file was skipped; null when it finished, even if every record was rejected. */
  failure: ImportRunFailure | null;
}

export interface ImportRunPage {
  items: ImportRun[];
  page: ClientPageMetadata;
}

/** One rejected line, ordered by line number. fieldName names the CSV column, never its value. */
export interface ImportRejection {
  rejectionId: string;
  lineNumber: number | null;
  fieldName: string | null;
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
