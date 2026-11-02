import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { labels, accents } from '../src/lib/outreachLabels.ts';
import { sgtInput, sgtInstant } from '../src/lib/outreachForm.ts';
test('all wire enum values have labels and semantic accents', () => {
  const source = readFileSync(new URL('../src/api/outreachTypes.ts', import.meta.url), 'utf8');
  const values = [...source.matchAll(/export type (?:Role|Channel|Direction|Purpose|Outcome|ClosureReason|RuleCode)\s*=([^;]+);/g)].flatMap(
    (declaration) => [...declaration[1].matchAll(/'([^']+)'/g)].map((value) => value[1]),
  );
  assert.ok(values.includes('DAILY_LIMIT') && values.includes('PHONE'), 'the declarations were found');
  for (const value of [...values, 'CALLBACK']) {
    assert.ok(labels[value], value);
    assert.ok(accents[value], value);
  }
});
test('only the five contact rules remain', () => {
  const source = readFileSync(new URL('../src/api/outreachTypes.ts', import.meta.url), 'utf8');
  const rules = source.match(/export type RuleCode\s*=([^;]+);/)[1];
  assert.deepEqual([...rules.matchAll(/'([^']+)'/g)].map((m) => m[1]).sort(), [
    'CALLBACK_PENDING',
    'CLOSED',
    'COOLDOWN',
    'DAILY_LIMIT',
    'ROLLING_LIMIT',
  ]);
});
test('SGT input roundtrips without using host timezone', () => {
  assert.equal(sgtInput('2026-10-14T01:30:00Z'), '2026-10-14T09:30');
  assert.equal(sgtInstant('2026-10-14T09:30'), '2026-10-14T01:30:00.000Z');
});
