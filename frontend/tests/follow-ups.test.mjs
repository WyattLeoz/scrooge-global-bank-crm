import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildFollowUps, whenLabel } from '../src/lib/followUps.ts';

const TODAY = '2026-11-02';
const client = (id, firstName, dateOfBirth) => ({
  clientId: id,
  firstName,
  lastName: 'Tan',
  dateOfBirth,
  createdAt: '2025-03-01T02:00:00Z',
  lifecycle: 'ACTIVE',
});
const queueItem = (id, kind, clientId, overrides = {}) => ({
  itemId: id,
  kind,
  client: { clientId, displayName: `Client ${clientId}`, ageBand: '40-49', engagementState: 'ACTIVE', depositBand: 'BELOW_10K' },
  campaign: null,
  whyInQueue: `Why ${id}`,
  priority: null,
  membershipStatus: null,
  attemptsUsed: 0,
  attemptCap: 0,
  dueAt: null,
  overdue: false,
  availableFrom: null,
  allowedChannels: ['PHONE'],
  alsoEligibleFor: [],
  lastAttemptAt: null,
  ...overrides,
});
const note = (id, clientId, clientName, body, remindOn) => ({ noteId: id, clientId, clientName, body, remindOn });
const build = (overrides) => buildFollowUps({ today: TODAY, clients: [], queue: [], notes: [], states: [], ...overrides });

test('each client shows once, in the column of their most pressing reason, with every reason', () => {
  const items = build({
    clients: [client('amelia', 'Amelia', '1990-11-06'), client('ben', 'Ben', '1990-11-04')],
    notes: [note('p', 'amelia', 'Amelia Tan', 'I promised: send the FD rates by 30 Oct 2026.', '2026-10-30')],
    queue: [
      queueItem('cb-amelia', 'CALLBACK', 'amelia', { dueAt: '2026-11-02T08:00:00Z' }),
      queueItem('cb-today', 'CALLBACK', 'carl', { dueAt: '2026-11-02T08:00:00Z' }),
    ],
  });
  assert.deepEqual(
    items.map((f) => [f.clientId, f.column, f.reasons.map((r) => r.kind)]),
    [
      ['amelia', 'OVERDUE', ['PROMISE', 'CALLBACK', 'BIRTHDAY']],
      ['carl', 'TODAY', ['CALLBACK']],
      ['ben', 'WEEK', ['BIRTHDAY']],
    ],
  );
  const callback = items[0].reasons[1];
  assert.ok(callback.queueItem && !callback.reminder);
  assert.ok(items[0].reasons[0].reminder && !items[0].reasons[0].queueItem);
});

test('only callbacks come from Outreach, and only within the week', () => {
  const items = build({
    queue: [
      queueItem('late', 'CALLBACK', 'a', { dueAt: '2026-10-31T08:00:00Z', overdue: true }),
      queueItem('far', 'CALLBACK', 'b', { dueAt: '2026-11-30T02:00:00Z' }),
      queueItem('campaign', 'CAMPAIGN_CALL', 'c'),
      queueItem('quiet', 'REACTIVATION', 'd'),
      queueItem('check-in', 'CHECK_IN', 'e'),
    ],
  });
  assert.deepEqual(
    items.map((f) => [f.clientId, f.column]),
    [['a', 'OVERDUE']],
  );
});

test('done reasons are left out and snoozed ones wait for their day', () => {
  const items = build({
    notes: [
      note('done', 'c1', 'Done', 'Call back', TODAY),
      note('snoozed', 'c2', 'Snoozed', 'Ask again', TODAY),
      note('open', 'c3', 'Open', 'Still open', TODAY),
    ],
    states: [
      { clientId: 'c1', key: 'NOTE:done', status: 'DONE', snoozedUntil: null, updatedAt: '2026-11-02T00:00:00Z' },
      { clientId: 'c2', key: 'NOTE:snoozed', status: 'SNOOZED', snoozedUntil: '2026-11-04', updatedAt: '2026-11-02T00:00:00Z' },
    ],
  });
  assert.deepEqual(
    items.map((f) => f.clientName),
    ['Open'],
  );
});

test('when a reason is reads from today', () => {
  assert.equal(whenLabel({ date: TODAY }, TODAY), 'today');
  assert.equal(whenLabel({ date: '2026-10-30' }, TODAY), '3d late');
  assert.equal(whenLabel({ date: '2026-11-03' }, TODAY), 'tomorrow');
  assert.equal(whenLabel({ date: '2026-11-06' }, TODAY), 'Fri');
});

const openCase = (caseNumber, clientRef, overrides = {}) => ({
  caseNumber,
  clientRef,
  clientName: 'Amy Tan',
  category: 'TRANSACTION_DISPUTE',
  status: 'IN_REVIEW',
  dueAt: '2026-11-03T09:00:00Z',
  deadline: 'DUE_SOON',
  ...overrides,
});
const completed = (caseNumber, clientRef, completedAt) => ({
  caseNumber,
  clientRef,
  clientName: 'Ben Tan',
  category: 'PERSONAL_DETAILS_CHANGE',
  completedAt,
});

test('a completed case brings a check-in three days later, until it is done', () => {
  // Completed on 30 Oct in Singapore, so the check-in is due 2 Nov: today.
  const cases = { open: [], completed: [completed('CASE-2026-1007', 'b', '2026-10-30T03:00:00Z')] };
  const [ben] = build({ cases });
  assert.equal(ben.clientId, 'b');
  assert.equal(ben.column, 'TODAY');
  assert.equal(ben.reasons[0].kind, 'CASE_FIXED');
  assert.equal(ben.reasons[0].reminder.key, 'CASE_FIXED:CASE-2026-1007');
  assert.match(ben.reasons[0].title, /personal details change CASE-2026-1007/);

  const done = { clientId: 'b', key: 'CASE_FIXED:CASE-2026-1007', status: 'DONE', snoozedUntil: null };
  assert.deepEqual(build({ cases, states: [done] }), []);
  // Completed yesterday: not yet.
  assert.deepEqual(build({ cases: { open: [], completed: [completed('CASE-2026-1008', 'b', '2026-11-01T03:00:00Z')] } })[0].column, 'WEEK');
});

test("a client's open cases ride along with their follow-up, and none show without a reason to follow up", () => {
  const amy = note('n1', 'a', 'Amy Tan', 'Call about the fixed deposit', TODAY);
  const cases = { open: [openCase('CASE-2026-1001', 'a'), openCase('CASE-2026-1002', 'z')], completed: [] };
  const items = build({ notes: [amy], cases });
  assert.equal(items.length, 1);
  assert.deepEqual(
    items[0].openCases.map((c) => c.caseNumber),
    ['CASE-2026-1001'],
  );
  assert.deepEqual(build({ notes: [amy] })[0].openCases, []);
});
