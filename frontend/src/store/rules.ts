import type { Campaign, Client, Interaction, Outcome } from '../lifecycleTypes';

export const SUCCESSFUL_CONTACT: Outcome[] = ['Connected', 'Interested', 'Converted', 'Callback Requested', 'Not Interested'];

export function outreachBlock(
  client: Client,
  interactions: Interaction[],
  campaigns: Campaign[],
  now: string,
  campaignId?: string,
): string | undefined {
  if (client.state === 'Closed') return `Outreach suppressed: ${client.closedReason ?? 'Closed'}`;
  if (client.state === 'Unreachable') return 'Outreach suppressed: Unreachable';
  if (client.cooldownUntil && new Date(client.cooldownUntil) > new Date(now))
    return `Outreach cooldown until ${client.cooldownUntil.slice(0, 10)}`;
  const monthly = interactions.filter((i) => i.clientId === client.id && i.timestamp.slice(0, 7) === now.slice(0, 7)).length;
  if (monthly >= 4) return 'Monthly outbound-attempt limit reached (4)';
  if (campaignId) {
    const campaign = campaigns.find((c) => c.id === campaignId);
    const attempts = interactions.filter((i) => i.clientId === client.id && i.campaignId === campaignId).length;
    if (interactions.some((i) => i.clientId === client.id && i.campaignId === campaignId && i.outcome === 'Converted'))
      return 'Already converted in this campaign';
    if (campaign && attempts >= campaign.attemptCap) return `Campaign attempt cap reached (${campaign.attemptCap})`;
  }
  return undefined;
}

export function applyOutcome(client: Client, outcome: Outcome, timestamp: string, now: string): Client {
  const updated: Client = { ...client, lastAttempt: timestamp };
  if (SUCCESSFUL_CONTACT.includes(outcome)) {
    updated.lastSuccessfulContact = timestamp;
    updated.failedContactCount = 0;
  }
  if (['Connected', 'Interested', 'Converted'].includes(outcome)) updated.state = 'Active';
  if (outcome === 'No Answer') {
    updated.failedContactCount++;
    if (client.state === 'Dormant' && updated.failedContactCount >= 3) updated.state = 'Unreachable';
  }
  if (outcome === 'Not Interested') updated.cooldownUntil = new Date(new Date(now).getTime() + 90 * 86400000).toISOString();
  if (outcome === 'Do Not Contact') {
    updated.state = 'Closed';
    updated.closedReason = 'Do Not Contact';
  }
  return updated;
}
