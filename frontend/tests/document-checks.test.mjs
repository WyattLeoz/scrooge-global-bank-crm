import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checksSummary } from '../src/components/cases/DocumentChecks.tsx';

const check = (outcome) => ({ rule: outcome, label: outcome, outcome, evidence: '' });

test("a document's checks are summed up in plain words", () => {
  assert.equal(checksSummary({ checks: [check('PASS'), check('PASS'), check('PASS')] }), '3 of 3 checks passed');
  assert.equal(
    checksSummary({ checks: [check('PASS'), check('FAIL'), check('UNKNOWN'), check('PASS')] }),
    "2 of 4 checks passed, 1 failed, 1 can't tell",
  );
});
