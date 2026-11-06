import assert from 'node:assert/strict';
import { test } from 'node:test';
import { occurredRange } from '../src/lib/transactionDates.ts';

test('one day covers the whole of that day in Singapore time', () => {
  assert.deepEqual(occurredRange('2026-10-03', '2026-10-03'), {
    from: '2026-10-02T16:00:00.000Z',
    to: '2026-10-03T15:59:59.999Z',
  });
});

test('a bank row at 10:00 SGT on the To day is inside the range', () => {
  const { from, to } = occurredRange('2026-10-01', '2026-10-03');
  const occurred = '2026-10-03T02:00:00.000Z';
  assert.ok(from <= occurred && occurred <= to);
});

test('an early-morning row on the From day is inside the range', () => {
  const { from } = occurredRange('2026-10-03', '');
  assert.ok(from <= '2026-10-02T17:30:00.000Z');
});

test('empty dates send no bound', () => {
  assert.deepEqual(occurredRange('', ''), { from: undefined, to: undefined });
});
