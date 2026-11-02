import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { isValidNric, maskNric, normalizeNric, nricProblem } from '../src/lib/nric.ts';

const vectors = JSON.parse(
  readFileSync(new URL('../../services/client-management/src/test/resources/nric-vectors.json', import.meta.url), 'utf8'),
);

test('every prefix has its own check letter', () => {
  for (const nric of ['S1234567D', 'T1234567J', 'F1234567N', 'G1234567X', 'M1234567K']) {
    assert.equal(nricProblem(nric), null, nric);
  }
});

test('the M table differs from F and G only where the remainder is 8', () => {
  assert.ok(isValidNric('M0001000J'));
  assert.ok(isValidNric('F0000004M'));
  assert.ok(isValidNric('M0000005U'));
  assert.ok(isValidNric('F0000001U'));
});

test('a wrong check letter or format is named without repeating the value', () => {
  assert.equal(nricProblem('S1234567A'), 'The check letter does not match. Check each character.');
  assert.equal(nricProblem('A1234567D'), 'Enter S, T, F, G or M, then seven digits and a letter.');
  assert.equal(nricProblem('S123456D'), 'Enter S, T, F, G or M, then seven digits and a letter.');
  assert.equal(nricProblem('  '), 'Enter the client’s NRIC or FIN.');
});

test('the leading digits are not checked against a birth year', () => {
  // A T number is issued from 2000, so "00" would be a birth year only for some holders; it is valid as such.
  assert.equal(nricProblem('T0000000G'), null);
});

test('spaces and case are normalised, and the mask keeps the last four', () => {
  assert.equal(normalizeNric(' s 1234 567d '), 'S1234567D');
  assert.equal(maskNric('s1234567d'), '*****567D');
});

test('the shared Client Management vectors agree', () => {
  for (const v of vectors.vectors) {
    assert.equal(normalizeNric(v.input), v.nric);
    assert.ok(isValidNric(v.input), v.nric);
    assert.equal(maskNric(v.input), v.masked);
  }
  for (const invalid of vectors.invalid) assert.equal(isValidNric(invalid), false, invalid);
});
