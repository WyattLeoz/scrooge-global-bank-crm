import assert from 'node:assert/strict';
import { test } from 'node:test';
import { callbackMoments, clientMoments, endOfSgDay, monthGrid, noteMoments, sgDate, shiftMonth } from '../src/lib/clientCalendar.ts';

const client = (id, dateOfBirth, createdAt, extra = {}) => ({
  clientId: id,
  firstName: 'Mei Ling',
  lastName: id,
  dateOfBirth,
  createdAt,
  lifecycle: 'ACTIVE',
  ...extra,
});

test('a birthday shows on its day with the age the client turns', () => {
  const moments = clientMoments([client('a', '1988-11-05', '2024-03-01T02:00:00Z')], '2026-11-01', '2026-11-30');
  assert.deepEqual(
    moments.map((m) => [m.date, m.kind, m.title, m.href]),
    [['2026-11-05', 'BIRTHDAY', 'Turns 38', '/app/clients/a']],
  );
});

test('turning 55 or 65 is a milestone instead of a plain birthday', () => {
  const moments = clientMoments(
    [client('a', '1971-11-20', '2024-03-01T02:00:00Z'), client('b', '1961-11-21', '2024-03-01T02:00:00Z')],
    '2026-11-01',
    '2026-11-30',
  );
  assert.deepEqual(
    moments.map((m) => [m.clientId, m.kind, m.title]),
    [
      ['a', 'MILESTONE', 'Turns 55 · CPF Retirement Account is set up'],
      ['b', 'MILESTONE', 'Turns 65 · CPF LIFE payouts can start'],
    ],
  );
});

test('years with the bank count from the Singapore day the client joined, at 1, 5, 10 and every 5 after', () => {
  // 16:30 UTC on 2 Nov is already 3 Nov in Singapore.
  const joined = (years) => client(`y${years}`, '1990-01-15', `${2026 - years}-11-02T16:30:00Z`);
  const moments = clientMoments([1, 2, 5, 10, 14, 15].map(joined), '2026-11-01', '2026-11-30');
  assert.deepEqual(
    moments.map((m) => [m.clientId, m.date, m.title]),
    [
      ['y1', '2026-11-03', '1 year with the bank'],
      ['y10', '2026-11-03', '10 years with the bank'],
      ['y15', '2026-11-03', '15 years with the bank'],
      ['y5', '2026-11-03', '5 years with the bank'],
    ],
  );
});

test('a 29 February birthday falls on 28 February in other years, and deleted clients are left out', () => {
  const moments = clientMoments(
    [client('leap', '2000-02-29', '2024-06-01T00:00:00Z'), client('gone', '1990-02-10', '2024-06-01T00:00:00Z', { lifecycle: 'DELETED' })],
    '2027-02-01',
    '2027-02-28',
  );
  assert.deepEqual(
    moments.map((m) => [m.clientId, m.date]),
    [['leap', '2027-02-28']],
  );
});

test('moments in a range crossing the new year use each year', () => {
  const moments = clientMoments(
    [client('a', '1980-12-30', '2025-06-01T00:00:00Z'), client('b', '1980-01-02', '2025-06-01T00:00:00Z')],
    '2026-12-28',
    '2027-01-03',
  );
  assert.deepEqual(
    moments.map((m) => m.date),
    ['2026-12-30', '2027-01-02'],
  );
});

test("open callbacks show on their Singapore due day, named from the Agent's clients", () => {
  const item = (id, clientId, dueAt) => ({ itemId: id, kind: 'CALLBACK', client: { clientId }, whyInQueue: '', dueAt, overdue: false });
  const clients = [client('c1', '1980-06-01', '2024-03-01T02:00:00Z', { firstName: 'Arjun', lastName: 'Pillai' })];
  const moments = callbackMoments([item('cb-1', 'c1', '2026-11-04T17:00:00Z'), item('cb-2', 'not-mine', '2026-11-04T01:00:00Z')], clients);
  assert.deepEqual(
    moments.map((m) => [m.date, m.clientName, m.title, m.href]),
    [['2026-11-05', 'Arjun Pillai', 'Callback', '/app/clients/c1?tab=contacts']],
  );
});

test('a Singapore day ends at 16:00 UTC', () => {
  assert.equal(endOfSgDay('2026-11-02'), '2026-11-02T16:00:00.000Z');
  assert.equal(endOfSgDay('2026-12-31'), '2026-12-31T16:00:00.000Z');
});

test('a month is shown as whole Monday-first weeks', () => {
  const weeks = monthGrid('2026-11');
  assert.equal(weeks.length, 6);
  assert.deepEqual(weeks[0][0], { date: '2026-10-26', day: 26, inMonth: false });
  assert.deepEqual(weeks[0][6], { date: '2026-11-01', day: 1, inMonth: true });
  assert.deepEqual(weeks[5][6], { date: '2026-12-06', day: 6, inMonth: false });
  assert.ok(weeks.every((w) => w.length === 7));
  assert.equal(monthGrid('2027-02').length, 4);
});

test('months step across years, and dates are Singapore days', () => {
  assert.equal(shiftMonth('2026-12', 1), '2027-01');
  assert.equal(shiftMonth('2026-01', -1), '2025-12');
  assert.equal(sgDate('2026-11-01T16:00:00Z'), '2026-11-02');
});

test('note reminders show on their remind-me day, linking to the client', () => {
  const moments = noteMoments([
    { noteId: 'n1', clientId: 'c1', clientName: 'Amelia Tan', body: 'Send the repricing comparison', remindOn: '2026-11-04' },
  ]);
  assert.deepEqual(
    moments.map((m) => [m.date, m.kind, m.title, m.href]),
    [['2026-11-04', 'NOTE', 'Send the repricing comparison', '/app/clients/c1']],
  );
});
