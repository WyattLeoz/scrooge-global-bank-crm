import assert from 'node:assert/strict';
import { test } from 'node:test';
import { describeRule, moveRule, tidyRule } from '../src/components/cases/priorityRules.ts';

const stolen = { name: 'Stolen cards', when: { categories: ['TRANSACTION_DISPUTE'], words: ['stolen', ' lost card'] } };
const waiting = { name: 'Waiting', when: { clientWaitingHours: 24, amountAtLeast: 1000, flagged: false } };

test('a rule reads as plain words an agent can check', () => {
  assert.equal(describeRule(stolen), 'Transaction dispute, and the email mentions "stolen" or "lost card"');
  assert.equal(
    describeRule(waiting),
    'the client has waited 24+ hours for a reply, and the email mentions S$1,000.00 or more, and not flagged',
  );
  assert.equal(describeRule({ name: 'Empty', when: {} }), 'No conditions yet: add at least one');
  assert.equal(describeRule({ name: 'Late', when: { dueWithinHours: 0 } }), 'overdue');
  assert.equal(describeRule({ name: 'Soon', when: { dueWithinHours: 24 } }), 'due within 24 hours, or overdue');
});

test('saving drops blank words and empty lists, as the service stores rules', () => {
  const tidied = tidyRule({ name: ' Lost ', when: { categories: [], words: ['stolen', ' ', ''], statuses: null } });
  assert.equal(tidied.name, 'Lost');
  assert.deepEqual(tidied.when.words, ['stolen']);
  assert.equal(tidied.when.categories, null);
  assert.equal(tidied.when.clientWaitingHours, null);
});

test('rules move one place at a time and never off the ends', () => {
  const rules = [stolen, waiting];
  assert.deepEqual(moveRule(rules, 1, -1), [waiting, stolen]);
  assert.equal(moveRule(rules, 0, -1), rules);
  assert.equal(moveRule(rules, 1, 1), rules);
});
