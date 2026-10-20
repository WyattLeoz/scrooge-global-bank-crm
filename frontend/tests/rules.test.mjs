import assert from 'node:assert/strict';
import { test } from 'node:test';
import { applyOutcome, outreachBlock } from '../src/store/rules.ts';
const now = '2026-09-24T09:00:00+08:00';
const client = {
  id: 'demo-1',
  name: 'Demo Client',
  state: 'Dormant',
  failedContactCount: 2,
  initialDepositBand: 'Unknown',
  assignedAgentId: 'agent-7',
  ageBand: '40-49',
  inactivitySince: '2025-08-01',
};
const campaign = {
  id: 'campaign-1',
  name: 'Demo',
  product: 'Savings',
  startDate: '2026-09-01',
  endDate: '2026-10-01',
  targetSegment: 'Demo',
  attemptCap: 3,
};
const attempt = (id, outcome = 'No Answer', campaignId = 'campaign-1', timestamp = '2026-09-24T01:00:00.000Z') => ({
  id,
  clientId: client.id,
  campaignId,
  outcome,
  timestamp,
});

test('third consecutive No Answer while Dormant becomes Unreachable', () => {
  const result = applyOutcome(client, 'No Answer', '2026-09-24T01:01:00.000Z', now);
  assert.equal(result.failedContactCount, 3);
  assert.equal(result.state, 'Unreachable');
  assert.match(outreachBlock(result, [], [campaign], now), /Unreachable/);
});

test('confirmed contact resets failures and applies cooldown', () => {
  const callback = applyOutcome(client, 'Callback Requested', '2026-09-24T01:01:00.000Z', now);
  assert.equal(callback.failedContactCount, 0);
  assert.equal(callback.lastSuccessfulContact, '2026-09-24T01:01:00.000Z');
  const declined = applyOutcome(client, 'Not Interested', '2026-09-24T01:01:00.000Z', now);
  assert.equal(declined.failedContactCount, 0);
  assert.match(outreachBlock(declined, [], [campaign], now), /cooldown/);
});

test('Do Not Contact closes outreach profile', () => {
  const closed = applyOutcome(client, 'Do Not Contact', '2026-09-24T01:01:00.000Z', now);
  assert.equal(closed.state, 'Closed');
  assert.equal(closed.closedReason, 'Do Not Contact');
  assert.match(outreachBlock(closed, [], [campaign], now), /suppressed/);
});

test('campaign and monthly caps override eligibility', () => {
  const three = [attempt('1'), attempt('2'), attempt('3')];
  assert.match(outreachBlock(client, three, [campaign], now, campaign.id), /Campaign attempt cap/);
  assert.match(outreachBlock(client, [...three, attempt('4', 'No Answer', undefined)], [campaign], now), /Monthly outbound-attempt limit/);
  assert.match(outreachBlock(client, [attempt('1', 'Converted')], [campaign], now, campaign.id), /Already converted/);
});
