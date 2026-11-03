import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { MOCK_USER_IDS } from '../src/mock/seed.ts';

const storage = new Map();
globalThis.localStorage = {
  getItem: (key) => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
};

const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');

beforeEach(() => resetMockDb());

async function call(user, method, path, body) {
  return mockTransport({ method, path, headers: { Authorization: `Bearer ${mockOpenSession(user)}` }, body });
}

async function newClient() {
  const created = await call(MOCK_USER_IDS.maya, 'POST', '/api/v1/clients', {
    firstName: 'Wilhelmina',
    lastName: 'Fairweather',
    dateOfBirth: '1985-03-02',
    gender: 'Female',
    email: 'wil.fairweather@example.sg',
    phoneNumber: '+6581999888',
    address: '77 Orchard Crescent',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '238801',
    nric: 'S1234567D',
  });
  assert.equal(created.status, 201);
  return created.body.clientId;
}

test('an Admin erases a client once, and the audit log names only the client ID', async () => {
  const clientId = await newClient();

  const first = await call(MOCK_USER_IDS.alex, 'POST', `/api/v1/clients/${clientId}/erasure`);
  assert.equal(first.status, 200);
  assert.equal(first.body.alreadyErased, false);
  const again = await call(MOCK_USER_IDS.alex, 'POST', `/api/v1/clients/${clientId}/erasure`);
  assert.equal(again.body.alreadyErased, true);
  assert.equal(again.body.erasedAt, first.body.erasedAt);

  const audit = await call(MOCK_USER_IDS.alex, 'GET', '/api/v1/audit-events?page=0&size=100');
  const erased = audit.body.items.filter((e) => e.action === 'CLIENT_ERASED');
  assert.equal(erased.length, 1);
  assert.equal(erased[0].clientId, clientId);
  assert.ok(!JSON.stringify(erased).includes('Fairweather'));
  assert.equal((await call(MOCK_USER_IDS.alex, 'GET', `/api/v1/clients/${clientId}`)).status, 404);
});

test('an Agent may not erase a client', async () => {
  const clientId = await newClient();
  const refused = await call(MOCK_USER_IDS.maya, 'POST', `/api/v1/clients/${clientId}/erasure`);
  assert.equal(refused.status, 403);
});
