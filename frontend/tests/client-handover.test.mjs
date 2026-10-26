import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { createSeed, MOCK_USER_IDS as ids } from '../src/mock/seed.ts';

const storage = new Map();
globalThis.localStorage = { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) };
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');
beforeEach(() => resetMockDb());

function call(method, path, body, user = ids.alex, key = crypto.randomUUID(), bearer) {
  return mockTransport({
    method,
    path,
    body,
    headers: { Authorization: `Bearer ${bearer ?? mockOpenSession(user)}`, 'Idempotency-Key': key, 'X-Correlation-ID': 'handover-test' },
  });
}
const owned = () => createSeed().clients.filter((c) => c.owningAgentId === ids.maya && c.lifecycle !== 'DELETED');
const command = (clientIds, allClients = false) => ({ sourceAgentId: ids.maya, targetAgentId: ids.wei, clientIds, allClients });

test('Admin transfers selected clients, preserves history, and retries once', async () => {
  const client = owned()[0];
  const key = crypto.randomUUID();
  const body = command([client.clientId]);
  assert.equal((await call('POST', '/api/v1/client-reassignments', body, ids.alex, key)).status, 200);
  assert.equal((await call('POST', '/api/v1/client-reassignments', body, ids.alex, key)).status, 200);
  const moved = await call('GET', `/api/v1/clients/${client.clientId}`, undefined, ids.wei);
  assert.equal(moved.body.owningAgentId, ids.wei);
  assert.equal(moved.body.verificationStatus, client.verificationStatus);
  assert.equal((await call('GET', `/api/v1/clients/${client.clientId}`, undefined, ids.maya)).status, 404);
  const db = JSON.parse(storage.get('precision-ledger-mock-db-v2'));
  assert.equal(db.audit.filter((e) => e.clientId === client.clientId && e.action === 'UPDATE').length, 1);
  assert.equal(
    db.accounts.filter((a) => a.clientId === client.clientId).length,
    createSeed().accounts.filter((a) => a.clientId === client.clientId).length,
  );
});

test('disabled and soft-deleted owners remain discoverable and can have all clients reassigned', async () => {
  await call('POST', `/api/v1/users/${ids.maya}/disable`);
  await call('DELETE', `/api/v1/users/${ids.maya}`);
  const owners = await call('GET', '/api/v1/client-reassignments/owners');
  assert.ok(owners.body.includes(ids.maya));
  const result = await call('POST', '/api/v1/client-reassignments', command([], true));
  assert.equal(result.body.transferredCount, owned().length);
});

test('Agent reassignment and Admin role changes are denied', async () => {
  assert.equal((await call('POST', '/api/v1/client-reassignments', command([], true), ids.maya)).status, 403);
  assert.equal((await call('POST', `/api/v1/users/${ids.alex}/demotions`, undefined, ids.alex)).status, 403);
  assert.equal((await call('POST', `/api/v1/users/${ids.maya}/promotion-transitions`, undefined, ids.alex)).status, 403);
});

test('stale selections reject the entire transfer', async () => {
  const a = owned()[0];
  const result = await call('POST', '/api/v1/client-reassignments', command([a.clientId, crypto.randomUUID()]));
  assert.equal(result.status, 409);
  assert.equal((await call('GET', `/api/v1/clients/${a.clientId}`, undefined, ids.maya)).status, 200);
});

test('Root promotion survives refresh and requires transfer before completion; demotion revokes sessions', async () => {
  const started = await call('POST', `/api/v1/users/${ids.maya}/promotion-transitions`, undefined, ids.root);
  const id = started.body.transitionId;
  const current = await call('GET', `/api/v1/users/${ids.maya}/promotion-transitions/current`, undefined, ids.root);
  assert.equal(current.body.transition.transitionId, id);
  assert.equal((await call('POST', `/api/v1/users/${ids.maya}/promotion-transitions/${id}/complete`, undefined, ids.root)).status, 409);
  assert.equal((await call('POST', '/api/v1/client-reassignments', command([], true))).status, 409);
  await call('POST', `/api/v1/users/${ids.maya}/promotion-transitions/${id}/client-transfers`, { targetAgentId: ids.wei }, ids.root);
  assert.equal((await call('POST', `/api/v1/users/${ids.maya}/promotion-transitions/${id}/complete`, undefined, ids.root)).status, 200);
  const oldSession = mockOpenSession(ids.maya);
  const key = crypto.randomUUID();
  assert.equal((await call('POST', `/api/v1/users/${ids.maya}/demotions`, undefined, ids.root, key)).status, 204);
  assert.equal((await call('POST', `/api/v1/users/${ids.maya}/demotions`, undefined, ids.root, key)).status, 204);
  assert.equal((await call('GET', '/api/v1/me', undefined, ids.maya, undefined, oldSession)).status, 401);
});
