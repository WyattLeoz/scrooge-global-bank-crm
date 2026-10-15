export type LifecycleState = 'Active' | 'Quiet' | 'Dormant' | 'Unreachable' | 'Closed';
export type ClosedReason = 'Deceased' | 'Account Closed' | 'Do Not Contact';
export type Channel = 'Phone' | 'Email' | 'SMS' | 'Branch';
export type Outcome = 'Connected' | 'No Answer' | 'Callback Requested' | 'Not Interested' | 'Interested' | 'Converted' | 'Do Not Contact';

export interface Client {
  id: string; // e.g. CLI-SG-92841
  name: string;
  ageBand: string; // '30-39'
  initialDepositBand: 'Below SGD 10,000' | 'SGD 10,000–49,999' | 'SGD 50,000+' | 'Unknown';
  assignedAgentId: string;
  state: LifecycleState;
  closedReason?: ClosedReason;
  failedContactCount: number;
  inactivitySince: string; // fictional source date for lifecycle reasons
  lastSuccessfulContact?: string;
  lastAttempt?: string;
  cooldownUntil?: string; // set by Not Interested (90 days)
}

export interface ScoreReason {
  text: string;
  direction: 'up' | 'down';
}

export interface Score {
  clientId: string;
  campaignId: string;
  modelVersion: string;
  probability: number; // 0..1
  reasons: ScoreReason[]; // top 3
  estimated: boolean;
}

export type QueueItemKind = 'Callback' | 'Campaign call' | 'Check-in' | 'Reactivation' | 'Birthday' | 'Anniversary';

export interface QueueItem {
  id: string;
  clientId: string;
  kind: QueueItemKind;
  campaignId?: string;
  priority: number; // higher = earlier in queue
  whyInQueue: string; // 'Callback due 18:00', 'Quiet for 7 months'
  dueAt?: string;
  overdue: boolean;
  score?: Score;
}

export interface Interaction {
  id: string;
  clientId: string;
  agentId: string;
  campaignId?: string;
  channel: Channel;
  purpose: string;
  attemptNumber: number;
  durationSec?: number;
  outcome: Outcome;
  notes?: string;
  callbackAt?: string;
  timestamp: string;
}

export interface StateTransition {
  clientId: string;
  from: LifecycleState;
  to: LifecycleState;
  reason: string;
  triggeredBy: 'evaluator' | string;
  timestamp: string;
}

export interface Campaign {
  id: string;
  name: string;
  product: string;
  startDate: string;
  endDate: string;
  targetSegment: string;
  attemptCap: number;
}

export interface CampaignStats {
  campaignId: string;
  gains: { pctCalled: number; pctConversionsModel: number }[]; // 0..100 in steps of 10
}

export interface Agent {
  id: string;
  name: string;
  role: string;
}
