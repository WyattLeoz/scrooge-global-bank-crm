export const labels: Record<string, string> = {
  ACTIVE: 'Active',
  QUIET: 'Quiet',
  DORMANT: 'Dormant',
  UNREACHABLE: 'Unreachable',
  CLOSED: 'Closed',
  PHONE: 'Phone',
  SMS: 'SMS',
  EMAIL: 'Email',
  BRANCH: 'Branch',
  OUTBOUND: 'Outbound',
  INBOUND: 'Inbound',
  CAMPAIGN: 'Campaign',
  RELATIONSHIP: 'Relationship',
  SERVICE: 'Service',
  CONNECTED: 'Connected',
  NO_ANSWER: 'No answer',
  CALLBACK_REQUESTED: 'Callback requested',
  NOT_INTERESTED: 'Not interested',
  INTERESTED: 'Interested',
  CONVERTED: 'Converted',
  DO_NOT_CONTACT: 'Do not contact',
  SALES: 'Sales',
  LIFECYCLE: 'Lifecycle',
  DRAFT: 'Draft',
  PAUSED: 'Paused',
  ENDED: 'Ended',
  FIXED_DEPOSIT: 'Fixed deposit',
  SAVINGS_ACCOUNT: 'Savings account',
  CHECKING_ACCOUNT: 'Checking account',
  BUSINESS_ACCOUNT: 'Business account',
  ELIGIBLE: 'Eligible',
  CALLBACK_HELD: 'Callback held',
  LIMITED: 'Limited',
  CAPPED: 'Capped',
  DECLINED: 'Declined',
  SUPPRESSED: 'Suppressed',
  INELIGIBLE: 'Not eligible',
  CONTROL: 'Control',
  HIGH: 'High',
  MEDIUM: 'Medium',
  LOW: 'Low',
  UNSCORED: 'Unscored',
  BELOW_10K: 'Below SGD 10,000',
  SGD_10K_50K: 'SGD 10,000–49,999',
  SGD_50K_PLUS: 'SGD 50,000+',
  DECEASED: 'Deceased',
  ACCOUNT_CLOSED: 'Account closed',
  CLIENT_DELETED: 'Client deleted',
  CALLBACK: 'Callback',
  CAMPAIGN_CALL: 'Campaign call',
  REACTIVATION: 'Reactivation',
  CHECK_IN: 'Check-in',
  ATTEMPT: 'Attempt',
  TRANSITION: 'State change',
  CLOSURE: 'Closure',
  CLIENT_NOT_ACTIVE: 'Client not active',
  ALL_CHANNELS_SUPPRESSED: 'All channels suppressed',
  CHANNEL_SUPPRESSED: 'Channel suppressed',
  CRITERIA_NOT_MET: 'Criteria not met',
  ALREADY_CONVERTED: 'Already converted',
  CAMPAIGN_CAP: 'Campaign cap',
  CALLBACK_PENDING: 'Callback pending',
  COOLDOWN: 'Cooldown',
  ROLLING_LIMIT: 'Rolling limit',
  DAILY_LIMIT: 'Daily limit',
  INACTIVE: 'Inactive',
  DELETED: 'Deleted',
  UNVERIFIED: 'Unverified',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  AGENT: 'Agent',
  ADMIN: 'Admin',
  ROOT_ADMIN: 'Root admin',
};
export type OutreachTone = 'emerald' | 'amber' | 'rose' | 'slate';
export const accents: Record<string, OutreachTone> = Object.fromEntries(
  Object.keys(labels).map((key) => [
    key,
    ['ACTIVE', 'ELIGIBLE', 'CONVERTED', 'HIGH', 'CONNECTED', 'INTERESTED', 'APPROVED'].includes(key)
      ? 'emerald'
      : ['DORMANT', 'MEDIUM', 'CALLBACK_HELD', 'LIMITED', 'CAPPED', 'PAUSED', 'CALLBACK_REQUESTED', 'COOLDOWN', 'UNVERIFIED'].includes(key)
        ? 'amber'
        : ['UNREACHABLE', 'CLOSED', 'DECLINED', 'SUPPRESSED', 'DO_NOT_CONTACT', 'REJECTED'].includes(key)
          ? 'rose'
          : 'slate',
  ]),
);
export const label = (value?: string | null) => (value ? (labels[value] ?? value) : '—');
export const options = (values: readonly string[]) => values.map((value) => ({ value, label: label(value) }));
export const outcomes = [
  'CONNECTED',
  'NO_ANSWER',
  'CALLBACK_REQUESTED',
  'NOT_INTERESTED',
  'INTERESTED',
  'CONVERTED',
  'DO_NOT_CONTACT',
] as const;
export const channels = ['PHONE', 'SMS', 'EMAIL', 'BRANCH'] as const;
export const states = ['ACTIVE', 'QUIET', 'DORMANT', 'UNREACHABLE', 'CLOSED'] as const;
export const membershipStatuses = [
  'ELIGIBLE',
  'CALLBACK_HELD',
  'LIMITED',
  'CAPPED',
  'CONVERTED',
  'DECLINED',
  'SUPPRESSED',
  'INELIGIBLE',
  'CONTROL',
] as const;
export const products = ['FIXED_DEPOSIT', 'SAVINGS_ACCOUNT', 'CHECKING_ACCOUNT', 'BUSINESS_ACCOUNT'] as const;
export const formatRate = (value?: number | null) => (value == null ? '—' : `${(value * 100).toFixed(1)}%`);
export const formatScore = (value?: number | null) => (value == null ? '—' : String(value));
export const formatDuration = (value?: number | null) =>
  value == null ? '—' : `${Math.floor(value / 60)}:${String(value % 60).padStart(2, '0')}`;
