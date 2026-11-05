import assert from 'node:assert/strict';
import { test } from 'node:test';
import { documentChecks } from '../src/lib/onboardingChecks.ts';

const checks = [
  { rule: 'name', label: 'Name Match', outcome: 'PASS', evidence: 'Document name matches client name' },
  { rule: 'dob', label: 'Date of Birth', outcome: 'FAIL', evidence: 'Date of birth does not match' },
  { rule: 'nric', label: 'NRIC/FIN Match', outcome: 'UNKNOWN', evidence: 'No NRIC/FIN was read from the identity document' },
];

test('reads live backend checks with outcomes and reasons from the JSON envelope', () => {
  assert.deepEqual(
    documentChecks({
      checkResultsJson: JSON.stringify({ checks, summary: 'Verification requires manual review: id.nric=UNKNOWN', autoApproved: false }),
    }),
    checks,
  );
});

test('preserves mock check arrays and legacy serialized arrays', () => {
  assert.deepEqual(documentChecks({ checkResults: checks }), checks);
  assert.deepEqual(documentChecks({ checkResultsJson: JSON.stringify(checks) }), checks);
});

test('missing, malformed and summary-only results do not break the document card', () => {
  for (const checkResultsJson of [undefined, null, '', '{', 'null', '{}', '{"autoApproved":false}', '{"checks":null}']) {
    assert.deepEqual(documentChecks({ checkResultsJson }), []);
  }
});
