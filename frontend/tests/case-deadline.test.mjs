import assert from 'node:assert/strict';
import { test } from 'node:test';
import { deadlineLabel } from '../src/lib/caseDeadline.ts';

const now = new Date('2026-11-04T02:00:00Z');

test('an overdue case says how late it is, in hours and then days', () => {
  assert.deepEqual(
    { ...deadlineLabel({ dueAt: '2026-11-03T22:00:00Z', deadline: 'OVERDUE' }, now), title: undefined },
    { text: 'Overdue 4h', tone: 'rose', title: undefined },
  );
  assert.equal(deadlineLabel({ dueAt: '2026-11-01T02:00:00Z', deadline: 'OVERDUE' }, now).text, 'Overdue 3d');
});

test('a case due soon counts down, and one on track names its day in Singapore', () => {
  assert.equal(deadlineLabel({ dueAt: '2026-11-04T07:30:00Z', deadline: 'DUE_SOON' }, now).text, 'Due in 5h');
  assert.equal(deadlineLabel({ dueAt: '2026-11-04T02:30:00Z', deadline: 'DUE_SOON' }, now).text, 'Due in 1h');
  // 20:00 UTC on 6 Nov is already 7 Nov in Singapore.
  const later = deadlineLabel({ dueAt: '2026-11-06T20:00:00Z', deadline: 'ON_TRACK' }, now);
  assert.equal(later.text, 'Due 7 Nov');
  assert.equal(later.tone, 'slate');
});

test('a closed case or one with no deadline shows nothing', () => {
  assert.equal(deadlineLabel({ dueAt: '2026-11-04T07:30:00Z', deadline: null }, now), null);
  assert.equal(deadlineLabel({ dueAt: null, deadline: null }, now), null);
});
