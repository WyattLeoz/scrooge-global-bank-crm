export type RequestCategory =
  | 'Client onboarding'
  | 'Personal details change'
  | 'Account application'
  | 'Transaction dispute'
  | 'General enquiry';

export type CaseStatus = 'New' | 'In review' | 'Needs information' | 'Escalated' | 'Approved' | 'Rejected' | 'Completed';

export type DocumentRequirement = 'Required' | 'Optional' | 'Conditional';

export type DocumentStatus = 'Pending' | 'Processing' | 'Verified' | 'Needs replacement' | 'Rejected' | 'Failed';

export type DocumentDecision = 'Accepted' | 'Replacement requested' | 'Rejected';

export type FindingKind =
  | 'Completeness'
  | 'Consistency'
  | 'Trusted-source match'
  | 'Duplicate file'
  | 'Digital signature'
  | 'Tampering indicator'
  | 'Extraction failure'
  | 'Unavailable source';

export type FindingSeverity = 'Info' | 'Warning' | 'Critical';

export interface Finding {
  id: string;
  kind: FindingKind;
  severity: FindingSeverity;
  message: string;
  evidence: string;
  sourceLocation: string;
  limitation?: string;
}

export interface ChecklistItem {
  documentType: string;
  requirement: DocumentRequirement;
  satisfied: boolean;
  condition?: string;
  applicability?: 'Applicable' | 'Not applicable' | 'To be determined';
  applicabilityReason?: string;
}

export interface CaseDocument {
  id: string;
  caseId: string;
  documentType: string;
  fileName: string;
  version: number;
  isReplacement: boolean;
  submittedAt: string;
  status: DocumentStatus;
  extractedFields: Record<string, string>;
  findings: Finding[];
  decision?: DocumentDecision;
  decisionNotes?: string;
  decisionBy?: string;
  decisionAt?: string;
  supersededBy?: string;
}

export type TimelineEventType =
  | 'Submission'
  | 'Processing'
  | 'Verification'
  | 'Review started'
  | 'Category correction'
  | 'Document decision'
  | 'Case decision'
  | 'Follow-up requested'
  | 'Replacement received'
  | 'Execution'
  | 'Notification'
  | 'Specialist review'
  | 'Internal note';

export interface TimelineEvent {
  id: string;
  caseId: string;
  timestamp: string;
  type: TimelineEventType;
  description: string;
  actor: string;
}

export type ExecutionStatus = 'Pending' | 'Simulated success' | 'Failed' | 'Pending manual handling';
export type SpecialistReviewStatus = 'Queued' | 'In review' | 'Returned to agent' | 'Acknowledged';
export type SpecialistDisposition =
  | 'Concern confirmed'
  | 'Flag not substantiated'
  | 'More customer information needed'
  | 'Refer to fraud/compliance';

export interface CaseComment {
  id: string;
  caseId: string;
  author: string;
  authorRole: 'Agent' | 'Specialist';
  body: string;
  createdAt: string;
}

export interface RequestCase {
  id: string;
  externalRequestId: string;
  category: RequestCategory;
  clientRef: string;
  clientName: string;
  requestDetails: string;
  status: CaseStatus;
  createdAt: string;
  updatedAt: string;
  assignedAgent: string;
  checklist: ChecklistItem[];
  documents: CaseDocument[];
  timeline: TimelineEvent[];
  comments?: CaseComment[];
  decisionReason?: string;
  escalatedTo?: string;
  specialistReviewStatus?: SpecialistReviewStatus;
  specialistReviewBy?: string;
  specialistReviewOutcome?: string;
  specialistReviewDisposition?: SpecialistDisposition;
  specialistUpdatePending?: boolean;
  statusBeforeEscalation?: CaseStatus;
  missingItems: string[];
  executionStatus?: ExecutionStatus;
}

export interface Agent {
  id: string;
  name: string;
  role: string;
}

export type ClientGender = 'Male' | 'Female' | 'Non-binary' | 'Prefer not to say';
export type ClientLifecycle = 'Inactive' | 'Active' | 'Deleted';
export type ClientVerificationStatus = 'Unverified' | 'Approved';
export type AccountType = 'Savings' | 'Checking' | 'Fixed deposit' | 'Business';
export type AccountStatus = 'Active' | 'Inactive' | 'Pending';

export interface Client {
  clientId: string;
  clientRef: string;
  firstName: string;
  lastName: string;
  dateOfBirth: string;
  gender: ClientGender;
  email: string;
  phoneNumber: string;
  address: string;
  city: string;
  state: string;
  country: string;
  postalCode: string;
  lifecycle: ClientLifecycle;
  verificationStatus: ClientVerificationStatus;
  assignedAgent: string;
  createdAt: string;
}

export interface ClientAccount {
  accountId: string;
  clientId: string;
  accountType: AccountType;
  accountStatus: AccountStatus;
  openingDate: string;
  initialDeposit: number;
  currency: 'SGD';
  branchId: string;
}

export interface ClientActivity {
  id: string;
  clientId: string;
  action: 'CREATE' | 'READ' | 'UPDATE' | 'DELETE' | 'VERIFY' | 'ACCOUNT_CREATE' | 'ACCOUNT_DELETE';
  attributeName?: string;
  beforeValue?: string;
  afterValue?: string;
  actor: string;
  timestamp: string;
}

export interface SubmitDocumentInput {
  documentType: string;
  fileName: string;
  status: DocumentStatus;
  extractedFields?: Record<string, string>;
  findings?: Omit<Finding, 'id'>[];
}

export interface SubmitRequestInput {
  externalRequestId: string;
  category: RequestCategory;
  clientRef: string;
  clientName: string;
  requestDetails: string;
  documents: SubmitDocumentInput[];
  initialStatus?: CaseStatus;
}
