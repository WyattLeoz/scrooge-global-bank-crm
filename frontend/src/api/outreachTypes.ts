/** Wire contracts from engagement-outreach-v1.yaml. Business decisions belong to the service. */
export type Role = 'AGENT' | 'ADMIN' | 'ROOT_ADMIN';
export type EngagementState = 'ACTIVE' | 'QUIET' | 'DORMANT' | 'UNREACHABLE' | 'CLOSED';
export type Channel = 'PHONE' | 'SMS' | 'EMAIL' | 'BRANCH';
export type Direction = 'OUTBOUND' | 'INBOUND';
export type Purpose = 'CAMPAIGN' | 'RELATIONSHIP' | 'SERVICE';
export type Outcome = 'CONNECTED' | 'NO_ANSWER' | 'CALLBACK_REQUESTED' | 'NOT_INTERESTED' | 'INTERESTED' | 'CONVERTED' | 'DO_NOT_CONTACT';
export type CampaignKind = 'SALES' | 'LIFECYCLE';
export type CampaignStatus = 'DRAFT' | 'ACTIVE' | 'PAUSED' | 'ENDED';
export type Product = 'FIXED_DEPOSIT' | 'SAVINGS_ACCOUNT' | 'CHECKING_ACCOUNT' | 'BUSINESS_ACCOUNT';
export type MembershipStatus =
  | 'ELIGIBLE'
  | 'CALLBACK_HELD'
  | 'LIMITED'
  | 'CAPPED'
  | 'CONVERTED'
  | 'DECLINED'
  | 'SUPPRESSED'
  | 'INELIGIBLE'
  | 'CONTROL';
export type PriorityTier = 'HIGH' | 'MEDIUM' | 'LOW';
export type DepositBand = 'BELOW_10K' | 'SGD_10K_50K' | 'SGD_50K_PLUS';
export type ClosureReason = 'DECEASED' | 'ACCOUNT_CLOSED' | 'DO_NOT_CONTACT' | 'CLIENT_DELETED';
export type ActionKind = 'CALLBACK' | 'CAMPAIGN_CALL' | 'REACTIVATION' | 'CHECK_IN';
export type TimelineType = 'ATTEMPT' | 'TRANSITION' | 'CALLBACK' | 'CLOSURE';
export type RuleCode =
  | 'CLIENT_NOT_ACTIVE'
  | 'CLOSED'
  | 'UNREACHABLE'
  | 'ALL_CHANNELS_SUPPRESSED'
  | 'CHANNEL_SUPPRESSED'
  | 'CRITERIA_NOT_MET'
  | 'ALREADY_CONVERTED'
  | 'DECLINED'
  | 'CAMPAIGN_CAP'
  | 'CALLBACK_PENDING'
  | 'COOLDOWN'
  | 'ROLLING_LIMIT'
  | 'DAILY_LIMIT';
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
export interface Priority {
  score: number;
  tier: PriorityTier;
  reasons: { code: string; text: string; points: number }[];
}
export interface QueueItem {
  itemId: string;
  kind: ActionKind;
  client: { clientId: string; displayName: string; ageBand: string; engagementState: EngagementState; depositBand: DepositBand };
  campaign?: { campaignId: string; name: string; kind: CampaignKind } | null;
  whyInQueue: string;
  priority?: Priority | null;
  membershipStatus?: MembershipStatus | null;
  attemptsUsed: number;
  attemptCap: number;
  dueAt?: string | null;
  overdue: boolean;
  availableFrom?: string | null;
  allowedChannels: Channel[];
  alsoEligibleFor: { campaignId: string; name: string; score?: number | null }[];
  lastAttemptAt?: string | null;
}
export interface QueueResponse {
  items: QueueItem[];
}
export interface CampaignCounts {
  eligible: number;
  highTier: number;
  limited: number;
  converted: number;
  callbacksDueToday: number;
  contactedThisWeek: number;
  convertedThisWeek: number;
}
export interface Campaign {
  campaignId: string;
  name: string;
  description?: string | null;
  kind: CampaignKind;
  product?: Product | null;
  status: CampaignStatus;
  startDate: string;
  endDate?: string | null;
  attemptCap: number;
  myCounts: CampaignCounts;
}
export interface CampaignDetail {
  campaign: Campaign;
  criteria: string[];
  productFit: string[];
}
export interface AgentSummary {
  campaigns: Campaign[];
  totals: { eligibleClients: number; callbacksDueToday: number; contactedThisWeek: number; convertedThisWeek: number };
}
export interface ClientProfile {
  client: {
    clientId: string;
    displayName: string;
    ageYears: number;
    ageBand: string;
    relationshipStart: string;
    tenureMonths: number;
    accountTypes: string[];
    activeAccountCount: number;
    depositBand: DepositBand;
    clientLifecycle: 'INACTIVE' | 'ACTIVE' | 'DELETED';
    verificationStatus: 'UNVERIFIED' | 'APPROVED' | 'REJECTED';
    snapshotSyncedAt: string;
  };
  engagement: {
    state: EngagementState;
    stateSince: string;
    lastActivityAt: string;
    lastSuccessfulContactAt?: string | null;
    lastAttemptAt?: string | null;
    failedAttemptsSinceDormant: number;
    unreachableAfter: number;
    cooldownUntil?: string | null;
    closure?: { closureId: string; reason: ClosureReason; closedAt: string } | null;
  };
  channels: { channel: Channel; allowed: boolean; reason?: string | null }[];
  limits: {
    outboundInWindow: number;
    rollingLimit: number;
    rollingWindowDays: number;
    contactedToday: boolean;
    nextAllowedAt?: string | null;
  };
  openCallback?: { callbackId: string; dueAt: string; overdue: boolean; campaignId?: string | null; campaignName?: string | null } | null;
  campaigns: {
    campaignId: string;
    name: string;
    kind: CampaignKind;
    status: MembershipStatus;
    statusReason?: string | null;
    availableFrom?: string | null;
    attemptsUsed: number;
    attemptCap: number;
    priority?: Priority | null;
  }[];
  nextBestAction?: { kind: ActionKind; campaignId?: string | null; why: string } | null;
}
export interface Attempt {
  attemptId: string;
  occurredAt: string;
  recordedAt: string;
  agentId: string;
  direction: Direction;
  channel: Channel;
  purpose: Purpose;
  campaign?: { campaignId: string; name: string } | null;
  attemptNumberInCampaign?: number | null;
  outcome: Outcome;
  durationSec?: number | null;
  notes?: string | null;
  callbackAt?: string | null;
  priorityAtContact?: { score: number; tier: string } | null;
  ruleOverrides: string[];
  backdated: boolean;
}
export interface TimelineEntry {
  type: TimelineType;
  at: string;
  refId: string;
  title: string;
  detail?: string | null;
}
export interface LogAttemptRequest {
  direction: Direction;
  channel: Channel;
  purpose: Purpose;
  outcome: Outcome;
  campaignId?: string | null;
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
    stateChange?: { from: EngagementState; to: EngagementState; reasonCode: string; reasonText: string } | null;
    callback?: { callbackId: string; dueAt: string } | null;
    resolvedCallbackId?: string | null;
    closure?: { closureId: string; reason: ClosureReason } | null;
    cooldownUntil?: string | null;
    membershipChanges: { campaignId: string; campaignName: string; from?: MembershipStatus | null; to: MembershipStatus }[];
    warnings: string[];
  };
}
export interface StatsGroup {
  key: string;
  contacted: number;
  converted: number;
  conversionRate?: number | null;
}
export interface CampaignStats {
  scope: 'ALL_AGENTS' | 'OWN_ATTEMPTS';
  targeted: number;
  eligibleNow: number;
  contacted: number;
  reached: number;
  contactRate?: number | null;
  conversions: number;
  conversionRate?: number | null;
  avgAttemptsPerConversion?: number | null;
  byTier: StatsGroup[];
  byAgent: StatsGroup[];
  byChannel: StatsGroup[];
  byAgeBand: StatsGroup[];
  limits: { capped: number; limited: number; declined: number; suppressed: number };
  ruleOverrides: Record<string, number>;
  compliance: { blockedClosedContacts: number; outboundAfterClosure: number };
  funnel: { targeted: number; contacted: number; reached: number; interested: number; converted: number };
  headline: { highRate?: number | null; lowRate?: number | null; ratio?: number | null; text?: string | null };
}
export interface Condition {
  field: string;
  op: string;
  value: string | number | (string | number)[];
}
export interface ProductFit {
  label: string;
  condition: Condition;
}
export interface CampaignDefinition {
  name: string;
  description?: string | null;
  kind: CampaignKind;
  product?: Product | null;
  startDate: string;
  endDate?: string | null;
  attemptCap: number;
  criteria: { all: Condition[] };
  productFit?: ProductFit[] | null;
  controlShare?: number | null;
  recordVersion?: number | null;
}
export interface CampaignAdmin extends CampaignDefinition {
  campaignId: string;
  status: CampaignStatus;
  productFit: ProductFit[];
  controlShare: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
  recordVersion: number;
  membershipCounts: Record<string, number>;
}
export type CampaignPreviewRequest = Pick<CampaignDefinition, 'kind' | 'product' | 'criteria' | 'productFit'>;
export interface CampaignPreview {
  evaluated: number;
  matching: number;
  byState: Record<string, number>;
  byAgent: Record<string, number>;
  byTier: Record<string, number>;
  topExcludingCondition?: { index: number; condition: string; excluded: number } | null;
}
export interface Closure {
  closureId: string;
  clientId: string;
  reason: ClosureReason;
  closedBy: string;
  closedAt: string;
  reopenedBy?: string | null;
  reopenedAt?: string | null;
}
export interface JobRunResult {
  status: 'RAN' | 'FAILED' | 'SKIPPED_LOCKED' | 'ALREADY_DONE';
  processed: number;
  runId?: string | null;
  took?: string | number;
}
export interface AttemptQuery {
  page: number;
  size: number;
  campaignId?: string;
  outcome?: Outcome;
  channel?: Channel;
  from?: string;
  to?: string;
}
