import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { labels, accents, formatRate, formatScore } from '../src/lib/outreachLabels.ts';
import { validateAttempt, sgtInput, sgtInstant, criteriaPointer } from '../src/lib/outreachForm.ts';
const data = JSON.parse(readFileSync(new URL('../src/mock/outreach/fixtures/captured.json', import.meta.url), 'utf8'));
const tan = '5e1e0000-0000-4000-8000-000000000001';
const profile = data.reads[`agent:/clients/${tan}`];
const body = { direction: 'OUTBOUND', channel: 'PHONE', purpose: 'RELATIONSHIP', outcome: 'CONNECTED' };
test('all wire enum values have labels and semantic accents', () => {
  const source = readFileSync(new URL('../src/api/outreachTypes.ts', import.meta.url), 'utf8');
  for (const declaration of source.matchAll(
    /export type (?:Role|EngagementState|Channel|Direction|Purpose|Outcome|CampaignKind|CampaignStatus|Product|MembershipStatus|PriorityTier|DepositBand|ClosureReason|ActionKind|TimelineType|RuleCode)\s*=([^;]+);/g,
  ))
    for (const value of declaration[1].matchAll(/'([^']+)'/g)) {
      assert.ok(labels[value[1]], value[1]);
      assert.ok(accents[value[1]], value[1]);
    }
});
test('rates and priority scores remain distinct', () => {
  assert.equal(formatRate(null), '—');
  assert.equal(formatRate(0.1153), '11.5%');
  assert.equal(formatScore(85), '85');
  assert.equal(formatScore(null), '—');
});
test('SGT input roundtrips without using host timezone', () => {
  assert.equal(sgtInput('2026-10-14T01:30:00Z'), '2026-10-14T09:30');
  assert.equal(sgtInstant('2026-10-14T09:30'), '2026-10-14T01:30:00.000Z');
});
test('criteria pointers identify criteria and product fit rows', () => {
  assert.deepEqual(criteriaPointer('/all/2/op'), { productFit: false, index: 2, control: 'op' });
  assert.deepEqual(criteriaPointer('/0/condition/value'), { productFit: true, index: 0, control: 'value' });
  assert.deepEqual(criteriaPointer('/criteria/all/0/field'), { productFit: false, index: 0, control: 'field' });
  assert.equal(criteriaPointer('/all'), null);
});
test('attempt prevalidation respects campaign, channel, outcome and text constraints', () => {
  assert.deepEqual(validateAttempt(body, profile), {});
  for (const patch of [
    { purpose: 'CAMPAIGN' },
    { direction: 'INBOUND', outcome: 'NO_ANSWER' },
    { channel: 'BRANCH', outcome: 'NO_ANSWER' },
    { notes: 'a'.repeat(2001) },
    { durationSec: 14401 },
    { durationSec: -1 },
    { durationSec: 1.5 },
    { outcome: 'CALLBACK_REQUESTED' },
  ])
    assert.ok(Object.keys(validateAttempt({ ...body, ...patch }, profile)).length, JSON.stringify(patch));
  assert.deepEqual(validateAttempt({ ...body, durationSec: 14400 }, profile), {});
});
test('timestamps enforce the documented boundaries', () => {
  const now = Date.parse('2026-10-14T00:00:00Z');
  assert.ok(validateAttempt({ ...body, occurredAt: new Date(now - 31 * 86400000).toISOString() }, profile, now).occurredAt);
  assert.ok(validateAttempt({ ...body, occurredAt: new Date(now + 300001).toISOString() }, profile, now).occurredAt);
  assert.deepEqual(
    validateAttempt({ ...body, outcome: 'CALLBACK_REQUESTED', callbackAt: new Date(now + 86400000).toISOString() }, profile, now),
    {},
  );
  assert.ok(
    validateAttempt({ ...body, outcome: 'CALLBACK_REQUESTED', callbackAt: new Date(now + 31 * 86400000).toISOString() }, profile, now)
      .callbackAt,
  );
});
test('fixture captures actual service success and failure responses', () => {
  assert.equal(data.problems.soft.status, 409);
  assert.equal(data.problems.hard.status, 422);
  assert.equal(
    data.scenarios.find((s) => s.name === 'tan-converted').response.summary,
    'Tan Wei Ling converted in 12-month Fixed Deposit Promo',
  );
  assert.equal(data.scenarios.find((s) => s.name === 'rajesh-unreachable').response.effects.stateChange.to, 'UNREACHABLE');
});
