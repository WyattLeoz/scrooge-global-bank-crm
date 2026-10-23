import type { ClientProfile, Condition, LogAttemptRequest } from '../api/outreachTypes';
import { products, states } from './outreachLabels';
export const sgtInput = (instant = new Date().toISOString()) => new Date(Date.parse(instant) + 8 * 3600000).toISOString().slice(0, 16);
export const sgtInstant = (input: string) => (input ? new Date(`${input}:00+08:00`).toISOString() : undefined);
export function validateAttempt(body: LogAttemptRequest, profile: ClientProfile, now = Date.now()) {
  const errors: Record<string, string> = {};
  if (!body.direction) errors.direction = 'Choose a direction';
  if (!body.channel) errors.channel = 'Choose a channel';
  if (!body.purpose) errors.purpose = 'Choose a purpose';
  if (!body.outcome) errors.outcome = 'Choose an outcome';
  if (!profile.channels.some((c) => c.channel === body.channel && c.allowed)) errors.channel = 'This channel is unavailable';
  const campaign = profile.campaigns.find((c) => c.campaignId === body.campaignId);
  if (body.direction === 'INBOUND' && body.campaignId) errors.campaignId = 'Inbound contacts cannot have a campaign';
  if (body.purpose === 'SERVICE' && body.campaignId) errors.campaignId = 'Service contacts cannot have a campaign';
  if (body.purpose === 'CAMPAIGN' && campaign?.kind !== 'SALES') errors.campaignId = 'Choose a sales campaign';
  if (body.purpose === 'RELATIONSHIP' && body.campaignId && campaign?.kind !== 'LIFECYCLE')
    errors.campaignId = 'Choose a lifecycle campaign';
  if (body.outcome === 'NO_ANSWER' && (body.direction === 'INBOUND' || body.channel === 'BRANCH'))
    errors.outcome = 'No answer is unavailable for inbound or branch contacts';
  if (
    body.outcome === 'CALLBACK_REQUESTED' &&
    (!body.callbackAt ||
      !Number.isFinite(Date.parse(body.callbackAt)) ||
      Date.parse(body.callbackAt) <= now ||
      Date.parse(body.callbackAt) > now + 30 * 86400000)
  )
    errors.callbackAt = 'Choose a future callback within 30 days';
  // The contract permits five minutes of clock skew into the future.
  if (
    body.occurredAt &&
    (!Number.isFinite(Date.parse(body.occurredAt)) ||
      Date.parse(body.occurredAt) < now - 30 * 86400000 ||
      Date.parse(body.occurredAt) > now + 300000)
  )
    errors.occurredAt = 'Choose a time within the past 30 days (at most five minutes ahead)';
  if (body.durationSec != null && (!Number.isInteger(body.durationSec) || body.durationSec < 0 || body.durationSec > 14400))
    errors.durationSec = 'Enter a duration from 0:00 to 240:00';
  if ((body.notes?.length ?? 0) > 2000) errors.notes = 'Use at most 2000 characters';
  return errors;
}
export const criteriaFields: Record<string, { ops: string[]; values?: readonly string[] }> = {
  ageYears: { ops: ['gte', 'lte', 'between'] },
  tenureMonths: { ops: ['gte', 'lte', 'between'] },
  activeAccountCount: { ops: ['gte', 'lte'] },
  monthsSinceLastContact: { ops: ['gte', 'lte'] },
  depositBand: { ops: ['gte', 'lte', 'eq'], values: ['BELOW_10K', 'SGD_10K_50K', 'SGD_50K_PLUS'] },
  engagementState: { ops: ['in', 'notIn'], values: states },
  accountTypes: { ops: ['includes', 'excludes'], values: ['Savings', 'Checking', 'Business'] },
  convertedProducts: { ops: ['includes', 'excludes'], values: products },
};
export const newCondition = (): Condition => ({ field: 'ageYears', op: 'gte', value: 18 });
export function criteriaPointer(pointer?: string) {
  if (!pointer) return null;
  const parts = pointer
    .split('/')
    .slice(1)
    .map((s) => s.replace(/~1/g, '/').replace(/~0/g, '~'));
  if (parts[0] === 'criteria' || parts[0] === 'productFit') parts.shift();
  const productFit = parts[0] !== 'all';
  if (!productFit) parts.shift();
  if (!/^\d+$/.test(parts[0] ?? '')) return null;
  const index = Number(parts.shift());
  if (parts[0] === 'condition') parts.shift();
  return { productFit, index, control: parts[0] ?? 'value' };
}
