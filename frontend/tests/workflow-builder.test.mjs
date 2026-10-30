import { test } from 'node:test';
import assert from 'node:assert/strict';
import { shapeErrors, insertAction, reorderStep, removeStep, toVisual } from '../src/lib/workflowBuilder.ts';
import { workflowDemoCatalogPath, workflowDemoCampaign } from '../src/mock/outreach/workflowDemo.ts';

test('sandbox workflow catalog is separate from ordinary campaign fixtures and includes complete counts', () => {
  assert.notEqual(workflowDemoCatalogPath, '/api/v1/outreach/campaigns');
  const campaign = workflowDemoCampaign('local-campaign');
  assert.equal(campaign.campaignId, 'local-campaign');
  assert.equal(campaign.kind, 'LIFECYCLE');
  assert.equal(campaign.status, 'ACTIVE');
  assert.deepEqual(campaign.myCounts, {
    eligible: 2,
    highTier: 0,
    limited: 0,
    converted: 0,
    callbacksDueToday: 0,
    contactedThisWeek: 0,
    convertedThisWeek: 0,
  });
});
const email = { subject: 'Hello {firstName}', body: 'Please contact {agentName}.' };
const start = () => ({
  schemaVersion: 2,
  trigger: 'CHECK_IN',
  noSuccessfulContactMonths: 6,
  steps: [
    { id: 'eligibility', type: 'ELIGIBILITY', name: 'Eligibility' },
    { id: 'email-1', type: 'EMAIL', name: 'First email', email },
    { id: 'end', type: 'END', name: 'End' },
  ],
});
test('supported actions insert with waits and preserve stable IDs through reorder/remove', () => {
  let d = insertAction(start(), 'EMAIL', 2, 'second');
  d = insertAction(d, 'CALL_TASK', 4, 'call');
  assert.deepEqual(
    d.steps.map((s) => s.type),
    ['ELIGIBILITY', 'EMAIL', 'WAIT', 'EMAIL', 'WAIT', 'CALL_TASK', 'END'],
  );
  assert.deepEqual(shapeErrors(d), []);
  d = reorderStep(d, 'email-second', 'email-1');
  assert.equal(d.steps[1].id, 'email-second');
  assert.equal(d.steps[3].email.subject, email.subject);
  d = removeStep(d, 'email-1');
  assert.deepEqual(
    d.steps.map((s) => s.type),
    ['ELIGIBILITY', 'EMAIL', 'WAIT', 'CALL_TASK', 'END'],
  );
  d = removeStep(d, 'call-call');
  assert.deepEqual(
    d.steps.map((s) => s.type),
    ['ELIGIBILITY', 'EMAIL', 'END'],
  );
});
test('refused operations protect bounds, first email, locked nodes and final call', () => {
  assert.throws(() => insertAction(start(), 'EMAIL', 0), /locked/);
  assert.throws(() => removeStep(start(), 'email-1'), /required/);
  assert.throws(() => reorderStep(start(), 'eligibility', 'end'), /protected/);
  let d = insertAction(start(), 'CALL_TASK', 2, 'call');
  assert.throws(() => insertAction(d, 'CALL_TASK', 4), /Only one/);
  assert.throws(() => insertAction(d, 'EMAIL', 4), /final action/);
  d = insertAction(d, 'EMAIL', 2, 'second');
  assert.throws(() => insertAction(d, 'EMAIL', 2), /one reminder/);
  assert.throws(() => reorderStep(d, 'call-call', 'email-1'), /protected/);
});
test('legacy upgrade is explicit and waits retain their values', () => {
  const d = toVisual({
    schemaVersion: 1,
    trigger: 'CHECK_IN',
    noSuccessfulContactMonths: 8,
    email,
    waitBusinessDays: 10,
    followUp: 'CALL_TASK_IF_NO_RESPONSE_RECORDED',
  });
  assert.equal(d.steps[2].businessDays, 10);
  assert.equal(d.noSuccessfulContactMonths, 8);
  assert.deepEqual(shapeErrors(d), []);
});
test('settings validation rejects excessive total duration and unsafe merge fields', () => {
  const d = insertAction(insertAction(start(), 'EMAIL', 2, 'second'), 'CALL_TASK', 4, 'call');
  d.steps[2].businessDays = 20;
  d.steps[4].businessDays = 20;
  assert.match(shapeErrors(d).join(' '), /Total wait/);
  d.steps[1].email = { subject: '{balance}', body: 'hello' };
  assert.match(shapeErrors(d).join(' '), /merge fields/);
});

test('swapping email cards preserves wait positions; swapping waits explicitly changes timing', () => {
  const d = insertAction(insertAction(start(), 'EMAIL', 2, 'second'), 'CALL_TASK', 4, 'call');
  d.steps[2].businessDays = 3;
  d.steps[4].businessDays = 7;
  const emailsSwapped = reorderStep(d, 'email-1', 'email-second');
  assert.deepEqual(
    emailsSwapped.steps.filter((s) => s.type === 'WAIT'),
    d.steps.filter((s) => s.type === 'WAIT'),
  );
  assert.equal(emailsSwapped.steps[1].id, 'email-second');
  assert.equal(emailsSwapped.steps[3].id, 'email-1');
  const waitsSwapped = reorderStep(emailsSwapped, 'wait-second', 'wait-call');
  assert.deepEqual(
    waitsSwapped.steps.filter((s) => s.type === 'WAIT').map((s) => s.businessDays),
    [7, 3],
  );
  assert.deepEqual(shapeErrors(waitsSwapped), []);
});
