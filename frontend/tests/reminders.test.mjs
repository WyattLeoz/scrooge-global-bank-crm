import assert from 'node:assert/strict';
import { test } from 'node:test';
import { addDays, buildReminders, draftFor, reminderWindow } from '../src/lib/reminders.ts';

const TODAY = '2026-11-02';
const client = (id, firstName, dateOfBirth, createdAt = '2025-03-01T02:00:00Z') => ({
  clientId: id,
  firstName,
  lastName: 'Tan',
  dateOfBirth,
  createdAt,
  lifecycle: 'ACTIVE',
});
const build = (overrides) => buildReminders({ today: TODAY, clients: [], queue: [], notes: [], states: [], ...overrides });

test('birthdays show 3 days ahead, milestones 14, years with the bank 7', () => {
  const reminders = build({
    clients: [
      client('soon', 'Amelia', '1990-11-05'),
      client('later', 'Ben', '1990-11-06'),
      client('fifty-five', 'Nadia', '1971-11-15'),
      client('sixty-five', 'Hafiz', '1961-11-17'),
      client('anniversary', 'Grace', '1990-01-01', '2021-11-08T02:00:00Z'),
      client('anniversary-later', 'Kenji', '1990-01-01', '2021-11-10T02:00:00Z'),
    ],
  });
  assert.deepEqual(
    reminders.map((r) => [r.clientId, r.kind, r.key, r.section]),
    [
      ['soon', 'BIRTHDAY', 'BIRTHDAY:2026-11-05', 'UPCOMING'],
      ['anniversary', 'ANNIVERSARY', 'ANNIVERSARY:2026-11-08', 'UPCOMING'],
      ['fifty-five', 'MILESTONE', 'MILESTONE:2026-11-15', 'UPCOMING'],
    ],
  );
});

test('note reminders and callbacks are due on their day and stay overdue until done', () => {
  const reminders = build({
    notes: [
      { noteId: 'n-today', clientId: 'c1', clientName: 'Marcus Tan', body: 'Check the card terminal', remindOn: TODAY },
      { noteId: 'n-late', clientId: 'c2', clientName: 'Amelia Tan', body: 'Send the comparison', remindOn: '2026-10-10' },
      { noteId: 'n-future', clientId: 'c3', clientName: 'Ben Tan', body: 'Later', remindOn: '2026-11-05' },
    ],
    clients: [{ ...client('c4', 'Arjun', '1980-06-01'), lastName: 'Pillai' }],
    queue: [
      { itemId: 'cb-7', kind: 'CALLBACK', dueAt: '2026-11-02T02:00:00Z', overdue: false, whyInQueue: '', client: { clientId: 'c4' } },
      { itemId: 'cb-8', kind: 'CALLBACK', dueAt: '2026-11-02T02:00:00Z', overdue: false, whyInQueue: '', client: { clientId: 'not-mine' } },
    ],
  });
  assert.deepEqual(
    reminders.map((r) => [r.key, r.section, r.draftable]),
    [
      ['NOTE:n-late', 'OVERDUE', true],
      ['CALLBACK:cb-7', 'TODAY', false],
      ['NOTE:n-today', 'TODAY', true],
    ],
  );
});

test('a passed birthday stays overdue for two weeks, then drops off', () => {
  const recent = build({ clients: [client('a', 'Amelia', '1990-10-25')] });
  assert.deepEqual(
    recent.map((r) => [r.key, r.section]),
    [['BIRTHDAY:2026-10-25', 'OVERDUE']],
  );
  assert.equal(build({ clients: [client('b', 'Ben', '1990-10-12')] }).length, 0);
});

test('done reminders are hidden, snoozed ones until their day', () => {
  const clients = [client('a', 'Amelia', '1990-11-03'), client('b', 'Ben', '1990-11-04'), client('c', 'Chloe', '1990-11-02')];
  const states = [
    { clientId: 'a', key: 'BIRTHDAY:2026-11-03', status: 'DONE', snoozedUntil: null, updatedAt: '2026-11-01T00:00:00Z' },
    { clientId: 'b', key: 'BIRTHDAY:2026-11-04', status: 'SNOOZED', snoozedUntil: '2026-11-03', updatedAt: '2026-11-01T00:00:00Z' },
    { clientId: 'c', key: 'BIRTHDAY:2026-11-02', status: 'SNOOZED', snoozedUntil: TODAY, updatedAt: '2026-11-01T00:00:00Z' },
  ];
  assert.deepEqual(
    build({ clients, states }).map((r) => r.clientId),
    ['c'],
  );
});

test('the load window covers overdue items and the longest lead time', () => {
  assert.deepEqual(reminderWindow(TODAY), { from: '2026-10-03', to: '2026-11-16' });
  assert.equal(addDays('2026-12-30', 3), '2027-01-02');
});

test('drafts are fixed starting points in the client’s name and signed by the agent', () => {
  const [birthday] = build({ clients: [client('a', 'Amelia', '1990-11-05')] });
  const draft = draftFor(birthday, { firstName: 'Amelia' }, 'Maya Lim');
  assert.equal(draft.subject, 'Happy birthday, Amelia!');
  assert.match(draft.body, /^Hi Amelia,/);
  assert.match(draft.body, /Maya Lim$/);
  const [milestone] = build({ clients: [client('n', 'Nadia', '1971-11-10')] });
  assert.match(draftFor(milestone, { firstName: 'Nadia' }, 'Maya Lim').body, /CPF Retirement Account/);
});

test('a check-in after a handover introduces the new agent instead of saying they sorted it out', () => {
  const fixed = { caseNumber: 'CASE-2026-1007', clientRef: 'b', clientName: 'Ben Tan', category: 'TRANSACTION_DISPUTE' };
  const completedAt = '2026-10-30T03:00:00Z';
  const [own] = build({ completedCases: [{ ...fixed, completedAt }] });
  const [handed] = build({ completedCases: [{ ...fixed, completedAt, handedOver: true }] });
  assert.equal(draftFor(own, { firstName: 'Ben' }, 'Maya Lim').subject, 'Checking in');
  const draft = draftFor(handed, { firstName: 'Ben' }, 'Maya Lim');
  assert.equal(draft.subject, 'Your new relationship manager');
  assert.match(draft.body, /^Hi Ben,\n\nI'm Maya Lim, and I'm now your relationship manager\./);
  assert.equal(handed.key, own.key);
});
