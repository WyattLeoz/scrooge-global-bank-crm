import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { MOCK_USER_IDS, seedNric } from '../src/mock/seed.ts';

const storage = new Map();
globalThis.localStorage = {
  getItem: (key) => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
};

const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');

beforeEach(() => resetMockDb());

let sequence = 0;
function profile(overrides = {}) {
  sequence += 1;
  return {
    firstName: 'Jane',
    lastName: 'Tan',
    dateOfBirth: '1990-01-15',
    gender: 'Female',
    email: `jane.tan.${sequence}@example.sg`,
    phoneNumber: `+6581${String(100000 + sequence).padStart(6, '0')}`,
    address: '10 Marina Boulevard',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '018983',
    ...overrides,
  };
}

async function call(method, path, body) {
  return mockTransport({
    method,
    path,
    headers: { Authorization: `Bearer ${mockOpenSession(MOCK_USER_IDS.maya)}` },
    body,
  });
}

test('create requires a valid NRIC/FIN and returns only its mask', async () => {
  const missing = await call('POST', '/api/v1/clients', profile());
  assert.equal(missing.status, 400);
  assert.deepEqual(
    missing.body.errors.filter((e) => e.field === 'nric').map((e) => e.message),
    ['nric is required'],
  );

  const badLetter = await call('POST', '/api/v1/clients', profile({ nric: 'S1234567A' }));
  assert.equal(badLetter.status, 400);
  assert.ok(badLetter.body.errors.some((e) => e.field === 'nric'));
  assert.ok(!JSON.stringify(badLetter.body).includes('1234567'));

  const created = await call('POST', '/api/v1/clients', profile({ nric: ' s1234567d ' }));
  assert.equal(created.status, 201);
  assert.equal(created.body.nricMasked, '*****567D');
  assert.ok(!JSON.stringify(created.body).includes('1234567'));
});

test('an NRIC/FIN already held in the legal entity is a 409, deleted clients included', async () => {
  const seeded = await call('POST', '/api/v1/clients', profile({ nric: seedNric(0) }));
  assert.equal(seeded.status, 409);
  assert.match(seeded.body.detail, /NRIC\/FIN already exists/);

  const first = await call('POST', '/api/v1/clients', profile({ nric: 'T1234567J' }));
  assert.equal(first.status, 201);
  const review = await call('POST', `/api/v1/clients/${first.body.clientId}/verification-reviews`, {
    profileVersion: first.body.recordVersion,
  });
  assert.equal(review.status, 201);
  assert.equal((await call('DELETE', `/api/v1/clients/${first.body.clientId}`)).status, 204);

  const again = await call('POST', '/api/v1/clients', profile({ nric: 'T1234567J' }));
  assert.equal(again.status, 409);
});

test('an edit keeps the NRIC/FIN unless one is sent, and audits only masks', async () => {
  const created = await call('POST', '/api/v1/clients', profile({ nric: 'S1234567D' }));
  const id = created.body.clientId;

  const kept = await call('PUT', `/api/v1/clients/${id}`, { ...profile(), recordVersion: created.body.recordVersion });
  assert.equal(kept.status, 200);
  assert.equal(kept.body.nricMasked, '*****567D');

  const changed = await call('PUT', `/api/v1/clients/${id}`, {
    ...profile(),
    nric: 'F1234567N',
    recordVersion: kept.body.recordVersion,
  });
  assert.equal(changed.status, 200);
  assert.equal(changed.body.nricMasked, '*****567N');

  // The old number is free again; the new one is taken.
  assert.equal((await call('POST', '/api/v1/clients', profile({ nric: 'S1234567D' }))).status, 201);
  assert.equal((await call('POST', '/api/v1/clients', profile({ nric: 'F1234567N' }))).status, 409);

  const activity = await call('GET', `/api/v1/clients/${id}/activity?page=0&size=50`);
  const records = activity.body.items.map((item) => item.auditRecord).filter(Boolean);
  const text = JSON.stringify(records);
  assert.ok(text.includes('NRIC/FIN'));
  assert.ok(text.includes('*****567D') && text.includes('*****567N'));
  assert.ok(!text.includes('1234567'));
});

test('every seeded client has a well-formed masked NRIC/FIN', async () => {
  const list = await call('GET', '/api/v1/clients?page=0&size=100');
  for (const client of list.body.items) assert.match(client.nricMasked, /^\*{5}\d{3}[A-Z]$/);
});
