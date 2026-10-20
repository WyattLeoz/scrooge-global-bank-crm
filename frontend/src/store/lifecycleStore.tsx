import { useCurrentUser } from '../auth/session';
import { createContext, useContext, useState, type ReactNode } from 'react';
import type { Campaign, CampaignStats, Client, Interaction, Outcome, QueueItem, Score, StateTransition } from '../lifecycleTypes';
import { applyOutcome, outreachBlock } from './rules';
import { AGENTS, CAMPAIGNS, CAMPAIGN_STATS, CLIENTS, INTERACTIONS, NOW, SCORES, TRANSITIONS } from '../mock/lifecycleData';

export const DEMO_NOW = NOW;
const compare = (a: string, b: string) => new Date(b).getTime() - new Date(a).getTime();
const latest = (xs: Interaction[]) => [...xs].sort((a, b) => compare(a.timestamp, b.timestamp))[0];
const monthsSince = (date: string) => {
  const a = new Date(date),
    b = new Date(NOW);
  return Math.max(0, (b.getFullYear() - a.getFullYear()) * 12 + b.getMonth() - a.getMonth() - (b.getDate() < a.getDate() ? 1 : 0));
};

export interface RecordInteractionInput {
  clientId: string;
  agentId: string;
  campaignId?: string;
  channel: Interaction['channel'];
  purpose: string;
  durationSec?: number;
  outcome: Outcome;
  notes?: string;
  callbackAt?: string;
}
export interface RecordInteractionResult {
  interaction: Interaction;
  transition?: StateTransition;
  summary: string;
}
interface StoreValue {
  clients: Client[];
  campaigns: Campaign[];
  campaignStats: CampaignStats[];
  interactions: Interaction[];
  scores: Score[];
  agents: typeof AGENTS;
  getClient: (id: string) => Client | undefined;
  getQueue: (agentId: string) => QueueItem[];
  getClientTimeline: (
    id: string,
  ) => ({ type: 'transition'; timestamp: string; data: StateTransition } | { type: 'interaction'; timestamp: string; data: Interaction })[];
  getScoreFor: (clientId: string, campaignId: string) => Score | undefined;
  getOutreachBlock: (clientId: string, campaignId?: string) => string | undefined;
  recordInteraction: (input: RecordInteractionInput) => RecordInteractionResult;
  createCampaign: (input: Omit<Campaign, 'id'>) => Campaign;
}
const StoreContext = createContext<StoreValue | null>(null);

export function StoreProvider({ children }: { children: ReactNode }) {
  const [clients, setClients] = useState<Client[]>(() =>
    CLIENTS.map((c) => ({ ...c, lastAttempt: latest(INTERACTIONS.filter((i) => i.clientId === c.id))?.timestamp })),
  );
  const [interactions, setInteractions] = useState<Interaction[]>(INTERACTIONS);
  const [transitions, setTransitions] = useState<StateTransition[]>(TRANSITIONS);
  const [campaigns, setCampaigns] = useState<Campaign[]>(CAMPAIGNS);
  const [sequence, setSequence] = useState(0);
  const campaignStats = CAMPAIGN_STATS;
  const scores = SCORES.map((score) => {
    const previous = interactions.filter((i) => i.clientId === score.clientId && i.campaignId === score.campaignId);
    const priorConversions = interactions.filter(
      (i) => i.clientId === score.clientId && i.campaignId !== score.campaignId && i.outcome === 'Converted',
    ).length;
    return {
      ...score,
      reasons: [
        {
          text: priorConversions ? 'Converted in a previous campaign' : 'No previous campaign conversion recorded',
          direction: priorConversions ? ('up' as const) : ('down' as const),
        },
        {
          text: `${previous.length} previous attempt${previous.length === 1 ? '' : 's'} in this campaign`,
          direction: previous.length >= 2 ? ('down' as const) : ('up' as const),
        },
        {
          text: previous.some((i) => ['Connected', 'Interested', 'Callback Requested', 'Converted'].includes(i.outcome))
            ? 'Previous successful campaign contact'
            : 'No successful contact in this campaign yet',
          direction: previous.some((i) => ['Connected', 'Interested', 'Callback Requested', 'Converted'].includes(i.outcome))
            ? ('up' as const)
            : ('down' as const),
        },
      ],
    };
  });
  const getClient = (id: string) => clients.find((c) => c.id === id);
  const getScoreFor = (clientId: string, campaignId: string) => scores.find((s) => s.clientId === clientId && s.campaignId === campaignId);
  const getOutreachBlock = (clientId: string, campaignId?: string) => {
    const client = getClient(clientId);
    return client ? outreachBlock(client, interactions, campaigns, NOW, campaignId) : 'Client not found';
  };
  const getQueue = (agentId: string): QueueItem[] => {
    const campaign = campaigns.find((c) => c.startDate <= NOW.slice(0, 10) && c.endDate >= NOW.slice(0, 10));
    return clients
      .filter((c) => c.assignedAgentId === agentId && !getOutreachBlock(c.id))
      .map((client): QueueItem | undefined => {
        const last = latest(interactions.filter((i) => i.clientId === client.id));
        const callback = last?.outcome === 'Callback Requested' && last.callbackAt ? last : undefined;
        const score = campaign ? getScoreFor(client.id, campaign.id) : undefined;
        let kind: QueueItem['kind'], whyInQueue: string, dueAt: string | undefined, priority: number;
        if (callback?.callbackAt) {
          kind = 'Callback';
          dueAt = callback.callbackAt;
          const overdue = new Date(dueAt) < new Date(NOW);
          whyInQueue = `Callback ${overdue ? 'overdue' : 'due'} ${formatDateTime(dueAt)}`;
          priority = overdue ? 1000 : 900;
        } else if (client.state === 'Quiet' || client.state === 'Dormant') {
          kind = 'Reactivation';
          whyInQueue = `${client.state} for ${monthsSince(client.inactivitySince)} months`;
          priority = 300 + (score?.probability ?? 0) * 100;
        } else if (score && campaign) {
          kind = 'Campaign call';
          whyInQueue = `Due campaign outreach: ${campaign.name}`;
          priority = score.probability * 100;
        } else {
          kind = 'Check-in';
          whyInQueue = 'Routine relationship check-in';
          priority = 10;
        }
        const campaignId = callback?.campaignId ?? (kind === 'Campaign call' || kind === 'Reactivation' ? campaign?.id : undefined);
        if (getOutreachBlock(client.id, campaignId)) return undefined;
        return {
          id: `q-${client.id}`,
          clientId: client.id,
          kind,
          campaignId,
          priority,
          whyInQueue,
          dueAt,
          overdue: Boolean(dueAt && new Date(dueAt) < new Date(NOW)),
          score,
        };
      })
      .filter((x): x is QueueItem => Boolean(x))
      .sort((a, b) => b.priority - a.priority || a.clientId.localeCompare(b.clientId));
  };
  const getClientTimeline = (id: string) =>
    [
      ...transitions.filter((x) => x.clientId === id).map((data) => ({ type: 'transition' as const, timestamp: data.timestamp, data })),
      ...interactions.filter((x) => x.clientId === id).map((data) => ({ type: 'interaction' as const, timestamp: data.timestamp, data })),
    ].sort((a, b) => compare(a.timestamp, b.timestamp) || (a.type === 'transition' ? -1 : 1));
  const recordInteraction = (input: RecordInteractionInput): RecordInteractionResult => {
    const client = getClient(input.clientId);
    if (!client) throw new Error('Client not found');
    const block = getOutreachBlock(client.id, input.campaignId);
    if (block) throw new Error(block);
    if (input.outcome === 'Callback Requested' && (!input.callbackAt || new Date(input.callbackAt) <= new Date(NOW)))
      throw new Error('Choose a future callback time');
    const timestamp = new Date(new Date(NOW).getTime() + (sequence + 1) * 60000).toISOString();
    const attempts = interactions.filter((i) => i.clientId === client.id && i.campaignId === input.campaignId).length;
    const interaction: Interaction = { ...input, id: `demo-int-${sequence + 1}`, attemptNumber: attempts + 1, timestamp };
    const updated = applyOutcome(client, input.outcome, timestamp, NOW);
    const transition: StateTransition | undefined =
      updated.state !== client.state
        ? {
            clientId: client.id,
            from: client.state,
            to: updated.state,
            reason: `Outcome recorded: ${input.outcome}`,
            triggeredBy: input.agentId,
            timestamp,
          }
        : undefined;
    setSequence(sequence + 1);
    setInteractions((prev) => [...prev, interaction]);
    setClients((prev) => prev.map((c) => (c.id === client.id ? updated : c)));
    if (transition) setTransitions((prev) => [...prev, transition]);
    return {
      interaction,
      transition,
      summary: transition
        ? `${client.name} moved ${client.state} → ${updated.state}`
        : input.outcome === 'Callback Requested'
          ? `Callback scheduled for ${formatDateTime(input.callbackAt!)}`
          : `${input.outcome} recorded for ${client.name}`,
    };
  };
  const createCampaign = (input: Omit<Campaign, 'id'>) => {
    if (
      !input.name.trim() ||
      !input.product.trim() ||
      !input.targetSegment.trim() ||
      !input.startDate ||
      !input.endDate ||
      input.endDate < input.startDate ||
      input.attemptCap < 1
    )
      throw new Error('Complete required fields and check the campaign dates');
    const campaign = { ...input, id: `demo-campaign-${campaigns.length + 1}` };
    setCampaigns((prev) => [...prev, campaign]);
    return campaign;
  };
  return (
    <StoreContext.Provider
      value={{
        clients,
        campaigns,
        campaignStats,
        interactions,
        scores,
        agents: AGENTS,
        getClient,
        getQueue,
        getClientTimeline,
        getScoreFor,
        getOutreachBlock,
        recordInteraction,
        createCampaign,
      }}
    >
      {children}
    </StoreContext.Provider>
  );
}
export function useStore() {
  const store = useContext(StoreContext);
  if (!store) throw new Error('StoreProvider missing');
  const readOnly = useCurrentUser().role !== 'AGENT';
  return {
    ...store,
    readOnly,
    recordInteraction: (input: RecordInteractionInput) => {
      if (readOnly) throw new Error('Administrator outreach access is read-only.');
      return store.recordInteraction(input);
    },
    createCampaign: (input: Omit<Campaign, 'id'>) => {
      if (readOnly) throw new Error('Administrator outreach access is read-only.');
      return store.createCampaign(input);
    },
  };
}
export function formatDateTime(iso: string) {
  return new Date(iso).toLocaleString('en-SG', {
    timeZone: 'Asia/Singapore',
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  });
}
export function formatDate(iso: string) {
  return new Date(iso).toLocaleDateString('en-SG', { timeZone: 'Asia/Singapore', year: 'numeric', month: 'short', day: 'numeric' });
}
