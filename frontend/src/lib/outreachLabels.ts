export const labels: Record<string, string> = {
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
  DECEASED: 'Deceased',
  ACCOUNT_CLOSED: 'Account closed',
  CLIENT_DELETED: 'Client deleted',
  CALLBACK: 'Callback',
  CLOSED: 'Closed',
  CALLBACK_PENDING: 'Callback pending',
  COOLDOWN: 'Cooldown',
  ROLLING_LIMIT: 'Rolling limit',
  DAILY_LIMIT: 'Daily limit',
  AGENT: 'Agent',
  ADMIN: 'Admin',
  ROOT_ADMIN: 'Root admin',
};
export type OutreachTone = 'emerald' | 'amber' | 'rose' | 'slate';
export const accents: Record<string, OutreachTone> = Object.fromEntries(
  Object.keys(labels).map((key) => [
    key,
    ['CONNECTED', 'INTERESTED', 'CONVERTED'].includes(key)
      ? 'emerald'
      : ['CALLBACK_REQUESTED', 'COOLDOWN'].includes(key)
        ? 'amber'
        : ['CLOSED', 'DO_NOT_CONTACT'].includes(key)
          ? 'rose'
          : 'slate',
  ]),
);
export const label = (value?: string | null) => (value ? (labels[value] ?? value) : '—');
