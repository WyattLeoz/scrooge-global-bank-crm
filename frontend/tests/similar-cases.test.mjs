import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checklistHints, similarSummary, tookLabel } from '../src/lib/similarCases.ts';

const similar = (overrides = {}) => ({ completed: 2, rejected: 1, typicalHours: 40, checklist: [], closest: [], ...overrides });

test('time taken reads in hours under a day, then in rounded days', () => {
  assert.equal(tookLabel(0), 'under an hour');
  assert.equal(tookLabel(1), '1 hour');
  assert.equal(tookLabel(23), '23 hours');
  assert.equal(tookLabel(40), 'about 2 days');
  assert.equal(tookLabel(30), 'about 1 day');
});

test('the summary counts outcomes and gives the typical time of completed cases', () => {
  assert.equal(
    similarSummary(similar(), 'TRANSACTION_DISPUTE'),
    'You closed 3 transaction disputes in the last year: 2 completed, 1 rejected. Completed ones took about 2 days.',
  );
  assert.equal(
    similarSummary(similar({ completed: 0, rejected: 1, typicalHours: null }), 'GENERAL_ENQUIRY'),
    'You closed 1 general enquiry in the last year: 0 completed, 1 rejected.',
  );
  assert.equal(
    similarSummary(similar({ completed: 0, rejected: 0 }), 'PERSONAL_DETAILS_CHANGE'),
    "You haven't closed any personal details changes in the last year.",
  );
});

test('checklist hints say how often each item was received or not needed', () => {
  const hints = checklistHints(
    similar({
      checklist: [
        { code: 'STATEMENT', label: 'Statement', received: 2, notApplicable: 0, of: 2 },
        { code: 'CARD_STATUS', label: 'Card status', received: 1, notApplicable: 1, of: 2 },
        { code: 'DISPUTE_REASON', label: 'Reason for the dispute', received: 0, notApplicable: 0, of: 2 },
        { code: 'TRANSACTION_DETAILS', label: 'Transaction details', received: 0, notApplicable: 0, of: 0 },
      ],
    }),
  );
  assert.deepEqual(hints, [
    'Statement: received on all 2',
    'Card status: received on 1 of 2, not needed on 1 of 2',
    'Reason for the dispute: never marked on 2',
  ]);
});
