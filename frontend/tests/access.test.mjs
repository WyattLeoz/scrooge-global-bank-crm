import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  assignableRoles,
  canAdminister,
  canStartPromotion,
  canUseClientArea,
  canWriteClients,
  isAdministrator,
} from '../src/lib/access.ts';
import { landingFor, sectionsFor } from '../src/lib/navigation.ts';

const user = (over = {}) => ({
  id: 'u-self',
  firstName: 'A',
  lastName: 'B',
  email: 'a@example.com',
  role: 'AGENT',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  ...over,
});

const agent = user({ id: 'u-agent', role: 'AGENT' });
const otherAgent = user({ id: 'u-agent-2', role: 'AGENT' });
const admin = user({ id: 'u-admin', role: 'ADMIN' });
const root = user({ id: 'u-root', role: 'ROOT_ADMIN' });

test('assignableRoles never offers Root and follows the hierarchy', () => {
  assert.deepEqual(assignableRoles('ROOT_ADMIN'), ['AGENT', 'ADMIN']);
  assert.deepEqual(assignableRoles('ADMIN'), ['AGENT']);
  assert.deepEqual(assignableRoles('AGENT'), []);
  assert.deepEqual(assignableRoles(null), []);
});

test('an admin administers agents but never another admin, root or themselves', () => {
  assert.equal(canAdminister(admin, agent), true);
  assert.equal(canAdminister(admin, admin), false);
  assert.equal(canAdminister(admin, root), false);
  assert.equal(canAdminister(agent, otherAgent), false);
});

test('root administers agents and non-root admins but never root or itself', () => {
  assert.equal(canAdminister(root, agent), true);
  assert.equal(canAdminister(root, admin), true);
  assert.equal(canAdminister(root, root), false);
  assert.equal(canAdminister(root, user({ id: 'u-root', role: 'ROOT_ADMIN' })), false);
  assert.equal(canAdminister(null, agent), false);
});

test('only root starts an Agent-to-Admin promotion', () => {
  assert.equal(canStartPromotion(root, agent), true);
  assert.equal(canStartPromotion(root, admin), false);
  assert.equal(canStartPromotion(admin, agent), false);
});

test('administration areas are limited to Admin and Root Admin', () => {
  assert.equal(isAdministrator('ADMIN'), true);
  assert.equal(isAdministrator('ROOT_ADMIN'), true);
  assert.equal(isAdministrator('AGENT'), false);
  assert.equal(isAdministrator(null), false);
});

test('administrators can read the client area but only Agents can write', () => {
  assert.equal(canUseClientArea('AGENT'), true);
  assert.equal(canUseClientArea('ADMIN'), true);
  assert.equal(canUseClientArea('ROOT_ADMIN'), true);
  assert.equal(canUseClientArea(null), false);
  assert.equal(canWriteClients('AGENT'), true);
  assert.equal(canWriteClients('ADMIN'), false);
  assert.equal(canWriteClients('ROOT_ADMIN'), false);
});

test('sections follow the role matrix and never fall back to Agent access', () => {
  const agentPaths = sectionsFor('AGENT').map((s) => s.to);
  assert.deepEqual(agentPaths, [
    '/app/cases/inbox',
    '/app/clients',
    '/app/meetings',
    '/app/outreach',
    '/app/outreach/clients',
    '/app/outreach/campaigns',
    '/app/profile',
    '/app/security',
  ]);

  for (const role of ['ADMIN', 'ROOT_ADMIN']) {
    const paths = sectionsFor(role).map((s) => s.to);
    assert.ok(paths.includes('/app/team'), `${role} sees Team`);
    assert.ok(paths.includes('/app/audit'), `${role} sees Audit`);
    assert.ok(paths.includes('/app/lake'), `${role} sees Ask the lake`);
    for (const path of ['/app/cases/inbox', '/app/meetings', '/app/outreach', '/app/outreach/clients', '/app/outreach/campaigns'])
      assert.ok(paths.includes(path), `${role} sees read-only ${path}`);
    assert.ok(paths.includes('/app/profile'));
    assert.ok(paths.includes('/app/security'));
    assert.ok(paths.includes('/app/clients'), `${role} sees read-only clients`);
  }

  assert.deepEqual(sectionsFor(null), []);
  assert.deepEqual(sectionsFor('UNKNOWN'), []);
});

test('landing follows the role matrix', () => {
  assert.equal(landingFor('AGENT'), '/app/clients');
  assert.equal(landingFor('ADMIN'), '/app/team');
  assert.equal(landingFor('ROOT_ADMIN'), '/app/team');
  assert.equal(landingFor(null), null);
});
