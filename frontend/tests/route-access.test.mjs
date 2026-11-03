import assert from 'node:assert/strict';
import { test } from 'node:test';
import { canOpenPath, HOME_PATH, returnPathFor } from '../src/lib/routeAccess.ts';

test('an Admin signing in after an Agent left Follow-ups lands on the overview', () => {
  assert.equal(returnPathFor('ADMIN', '/app/follow-ups'), HOME_PATH);
  assert.equal(returnPathFor('ROOT_ADMIN', '/app/follow-ups'), HOME_PATH);
  assert.equal(returnPathFor('AGENT', '/app/follow-ups'), '/app/follow-ups');
});

test('an Agent signing in after an Admin left an admin page lands on the overview', () => {
  assert.equal(returnPathFor('AGENT', '/app/team/u-1'), HOME_PATH);
  assert.equal(returnPathFor('AGENT', '/app/audit?actor=u-1'), HOME_PATH);
  assert.equal(returnPathFor('ADMIN', '/app/audit?actor=u-1'), '/app/audit?actor=u-1');
});

test('static pages rank above the parameterised page they resemble', () => {
  assert.equal(canOpenPath('ADMIN', '/app/cases/new'), false);
  assert.equal(canOpenPath('ADMIN', '/app/cases/c-1'), true);
  assert.equal(canOpenPath('ADMIN', '/app/clients/new'), false);
  assert.equal(canOpenPath('ADMIN', '/app/clients/transfers'), true);
  assert.equal(canOpenPath('AGENT', '/app/clients/transfers'), false);
  assert.equal(canOpenPath('ADMIN', '/app/clients/c-1/edit'), false);
});

test('pages open to every role, and paths outside the table, are kept', () => {
  for (const role of ['AGENT', 'ADMIN', 'ROOT_ADMIN']) {
    for (const path of ['/app', '/app/profile', '/app/security', '/app/clients/c-1#notes', '/onboarding']) {
      assert.equal(returnPathFor(role, path), path);
    }
  }
});
