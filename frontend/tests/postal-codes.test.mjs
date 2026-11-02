import assert from 'node:assert/strict';
import { test } from 'node:test';
import { postalCodeProblem } from '../src/lib/postalCodes.ts';

test('a Singapore postal code is six digits', () => {
  assert.equal(postalCodeProblem('Singapore', '018983'), null);
  assert.equal(postalCodeProblem(' singapore ', ' 018983 '), null);
  assert.equal(postalCodeProblem('Singapore', '01898'), 'Singapore postal codes are six digits.');
  assert.equal(postalCodeProblem('Singapore', 'A18983'), 'Singapore postal codes are six digits.');
});

test('each country has its own pattern', () => {
  assert.equal(postalCodeProblem('Malaysia', '50450'), null);
  assert.equal(postalCodeProblem('Malaysia', '504500'), 'Malaysia postal codes are five digits.');
  assert.equal(postalCodeProblem('Australia', '2000'), null);
});

test('a country with no known format is left to the backend', () => {
  assert.equal(postalCodeProblem('Atlantis', 'anything'), null);
});
