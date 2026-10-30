import type { Campaign } from '@/api/outreachTypes';

/** Local sandbox selector only; surrounding CRM fixtures have their own clients and campaigns. */
export const workflowDemoCatalogPath = '/api/__workflow-demo/campaigns';

export function workflowDemoCampaign(campaignId: string): Campaign {
  return {
    campaignId,
    name: 'Synthetic Check-in',
    description: 'Local workflow fixtures: Ada, Ben, Recent and Suppressed. Separate from other CRM sample data.',
    kind: 'LIFECYCLE',
    status: 'ACTIVE',
    startDate: '2026-01-01',
    attemptCap: 3,
    myCounts: {
      eligible: 2,
      highTier: 0,
      limited: 0,
      converted: 0,
      callbacksDueToday: 0,
      contactedThisWeek: 0,
      convertedThisWeek: 0,
    },
  };
}
