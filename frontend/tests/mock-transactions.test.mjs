import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { createSeed, MOCK_USER_IDS } from '../src/mock/seed.ts';
const storage = new Map();
globalThis.localStorage = {
  getItem: (key) => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
};
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');

beforeEach(() => resetMockDb());

async function get(path, userId = MOCK_USER_IDS.maya) {
  return mockTransport({
    method: 'GET',
    path,
    headers: { Authorization: `Bearer ${mockOpenSession(userId)}`, 'X-Correlation-ID': 'transaction-test' },
    body: undefined,
  });
}

test('assigned Agent gets seeded client transactions', async () => {
  const client = createSeed().clients.find((c) => c.owningAgentId === MOCK_USER_IDS.maya);
  const response = await get(`/api/v1/clients/${client.clientId}/transactions?page=0&size=50&sort=occurredAt,desc`);
  assert.equal(response.status, 200);
  assert.equal(response.body.items.length, 36);
  assert.ok(response.body.items.every((transaction) => transaction.clientId === client.clientId));
  assert.deepEqual(response.body.page, { page: 0, size: 50, totalElements: 36, totalPages: 1, hasNext: false, hasPrevious: false });
  assert.equal(response.headers['x-correlation-id'], 'transaction-test');
});

test('each existing account has seeded transaction history', async () => {
  const seed = createSeed();
  const client = seed.clients.find((c) => c.owningAgentId === MOCK_USER_IDS.maya);
  const account = seed.accounts.find((a) => a.clientId === client.clientId);
  const response = await get(`/api/v1/accounts/${account.accountId}/transactions`);
  assert.equal(response.status, 200);
  assert.equal(response.body.items.length, 12);
});

test('another Agent cannot read client transaction history', async () => {
  const client = createSeed().clients.find((c) => c.owningAgentId === MOCK_USER_IDS.maya);
  const response = await get(`/api/v1/clients/${client.clientId}/transactions`, MOCK_USER_IDS.wei);
  assert.equal(response.status, 404);
  assert.equal(response.headers['x-correlation-id'], 'transaction-test');
});

test('administrators can read client transactions', async () => {
  const client = createSeed().clients[0];
  const response = await get(`/api/v1/clients/${client.clientId}/transactions`, MOCK_USER_IDS.root);
  assert.equal(response.status, 200);
});

for (const userId of [MOCK_USER_IDS.alex, MOCK_USER_IDS.root]) {
  test(`administrator ${userId} reads across Agents but cannot change client business data`, async () => {
    const seed = createSeed();
    const tx = seed.transactions[0];
    const client = seed.clients.find((c) => c.clientId === tx.clientId);
    const list = await get('/api/v1/clients?size=100', userId);
    assert.equal(list.status, 200);
    assert.equal(
      list.body.items.length,
      seed.clients.filter((c) => c.lifecycle !== 'DELETED' && c.legalEntityId === client.legalEntityId).length,
    );
    for (const path of [
      `/api/v1/clients/${client.clientId}`,
      `/api/v1/clients/${client.clientId}/activity`,
      `/api/v1/clients/${client.clientId}/accounts`,
      `/api/v1/accounts/${tx.accountId}`,
      `/api/v1/clients/${client.clientId}/transactions`,
      `/api/v1/accounts/${tx.accountId}/transactions`,
      `/api/v1/transactions/${tx.transactionId}`,
    ]) {
      assert.equal((await get(path, userId)).status, 200, path);
    }
    for (const [method, path] of [
      ['POST', '/api/v1/clients'],
      ['PUT', `/api/v1/clients/${client.clientId}`],
      ['DELETE', `/api/v1/clients/${client.clientId}`],
      ['POST', `/api/v1/clients/${client.clientId}/verification-reviews`],
      ['POST', '/api/v1/accounts'],
      ['DELETE', `/api/v1/accounts/${tx.accountId}`],
    ]) {
      const response = await mockTransport({ method, path, headers: { Authorization: `Bearer ${mockOpenSession(userId)}` }, body: {} });
      assert.equal(response.status, 403, `${method} ${path}`);
    }
  });
}

test('a genuinely missing transaction still has a safe 404 and reference', async () => {
  const response = await get('/api/v1/transactions/00000000-0000-0000-0000-000000000001');
  assert.equal(response.status, 404);
  assert.equal(response.headers['x-correlation-id'], 'transaction-test');
});

test('fixtures have stable IDs, valid account links and varied read-only banking history', () => {
  const seed = createSeed();
  assert.equal(seed.transactions.length, 144);
  assert.deepEqual(
    seed.transactions.map((transaction) => transaction.transactionId),
    createSeed().transactions.map((transaction) => transaction.transactionId),
  );
  assert.equal(new Set(seed.transactions.map((transaction) => transaction.transactionId)).size, seed.transactions.length);
  for (const transaction of seed.transactions) {
    const account = seed.accounts.find((candidate) => candidate.accountId === transaction.accountId);
    assert.equal(transaction.clientId, account.clientId);
    assert.equal(transaction.currency, account.currency);
    assert.ok(transaction.amount > 0);
    assert.equal(account.hasTransactionReferences, true);
    assert.ok(Date.parse(transaction.occurredAt) >= Date.parse(account.openingDate));
    assert.ok(Date.parse(transaction.importedAt) >= Date.parse(transaction.occurredAt));
  }
  assert.deepEqual(new Set(seed.transactions.map((transaction) => transaction.type)), new Set(['DEPOSIT', 'WITHDRAWAL']));
  assert.deepEqual(new Set(seed.transactions.map((transaction) => transaction.status)), new Set(['COMPLETED', 'PENDING', 'FAILED']));
});

test('seeded transactions support account listing and authorized detail links', async () => {
  const transaction = createSeed().transactions[0];
  const account = await get(`/api/v1/accounts/${transaction.accountId}/transactions`);
  assert.equal(account.status, 200);
  assert.equal(account.body.items.length, 12);
  const detail = await get(`/api/v1/transactions/${transaction.transactionId}`);
  assert.equal(detail.status, 200);
  assert.equal(detail.body.transactionId, transaction.transactionId);
  assert.equal((await get(`/api/v1/transactions/${transaction.transactionId}`, MOCK_USER_IDS.wei)).status, 404);
  assert.equal((await get(`/api/v1/accounts/${transaction.accountId}/transactions`, MOCK_USER_IDS.wei)).status, 404);
});

test('status, direction, inclusive dates and transaction ID filters match the seeded history', async () => {
  const transaction = createSeed().transactions[0];
  const path = `/api/v1/clients/${transaction.clientId}/transactions`;
  const filtered = await get(`${path}?status=COMPLETED&type=DEPOSIT`);
  assert.equal(filtered.status, 200);
  assert.ok(filtered.body.items.length > 0);
  assert.ok(filtered.body.items.every((item) => item.status === 'COMPLETED' && item.type === 'DEPOSIT'));
  const instant = encodeURIComponent(transaction.occurredAt);
  const exact = await get(`${path}?transactionId=${transaction.transactionId}&from=${instant}&to=${instant}`);
  assert.deepEqual(
    exact.body.items.map((item) => item.transactionId),
    [transaction.transactionId],
  );
  const empty = await get(`${path}?transactionId=00000000-0000-0000-0000-000000000001`);
  assert.deepEqual(empty.body.items, []);
  assert.equal(empty.body.page.totalPages, 0);
});

test('sorting and pagination have no duplicate page boundaries', async () => {
  const transaction = createSeed().transactions[0];
  const path = `/api/v1/clients/${transaction.clientId}/transactions`;
  const first = await get(`${path}?page=0&size=5&sort=occurredAt,asc`);
  const second = await get(`${path}?page=1&size=5&sort=occurredAt,asc`);
  assert.deepEqual(first.body.page, { page: 0, size: 5, totalElements: 36, totalPages: 8, hasNext: true, hasPrevious: false });
  assert.equal(second.body.page.hasPrevious, true);
  const items = [...first.body.items, ...second.body.items];
  assert.equal(new Set(items.map((item) => item.transactionId)).size, 10);
  assert.deepEqual(
    items.map((item) => item.occurredAt),
    items.map((item) => item.occurredAt).sort(),
  );
});

test('unsupported filters and invalid pagination are rejected', async () => {
  const path = `/api/v1/clients/${createSeed().transactions[0].clientId}/transactions`;
  for (const query of [
    'size=0',
    'page=-1',
    'sort=amount,desc',
    'type=TRANSFER',
    'status=UNKNOWN',
    'from=invalid',
    'from=2026-02-02T00:00:00Z&to=2026-02-01T00:00:00Z',
  ]) {
    assert.equal((await get(`${path}?${query}`)).status, 400, query);
  }
});

test('saved demos receive transactions without resetting client edits or restoring deleted accounts', async () => {
  const legacy = createSeed();
  const deletedAccount = legacy.transactions[0].accountId;
  delete legacy.transactions;
  legacy.clients[0].firstName = 'Saved client edit';
  legacy.accounts.find((account) => account.accountId === deletedAccount).deleted = true;
  storage.set('precision-ledger-mock-db-v2', JSON.stringify(legacy));
  const upgraded = await import('../src/mock/server.ts?transaction-backfill');
  upgraded.mockOpenSession(MOCK_USER_IDS.maya);
  const saved = JSON.parse(storage.get('precision-ledger-mock-db-v2'));
  assert.equal(saved.clients[0].firstName, 'Saved client edit');
  assert.ok(saved.transactions.length > 0);
  assert.ok(saved.transactions.every((transaction) => transaction.accountId !== deletedAccount));
  assert.equal(saved.accounts.find((account) => account.accountId === deletedAccount).deleted, true);
});

test('each existing account is covered and clients without accounts keep an empty history', async () => {
  const seed = createSeed();
  for (const account of seed.accounts) {
    assert.equal(seed.transactions.filter((transaction) => transaction.accountId === account.accountId).length, 12);
  }
  const client = seed.clients.find(
    (candidate) =>
      candidate.owningAgentId === MOCK_USER_IDS.maya && !seed.accounts.some((account) => account.clientId === candidate.clientId),
  );
  const response = await get(`/api/v1/clients/${client.clientId}/transactions`);
  assert.equal(response.status, 200);
  assert.deepEqual(response.body.items, []);
});

test('existing transaction edits survive backfill and reload never duplicates records', async () => {
  const previous = createSeed();
  const kept = previous.transactions[0];
  kept.amount = 987.65;
  previous.transactions = [kept];
  storage.set('precision-ledger-mock-db-v2', JSON.stringify(previous));
  const first = await import('../src/mock/server.ts?transaction-expand-first');
  first.mockOpenSession(MOCK_USER_IDS.maya);
  const updated = JSON.parse(storage.get('precision-ledger-mock-db-v2'));
  assert.equal(updated.transactions.find((transaction) => transaction.transactionId === kept.transactionId).amount, 987.65);
  assert.equal(updated.transactions.length, 144);
  const second = await import('../src/mock/server.ts?transaction-expand-second');
  second.mockOpenSession(MOCK_USER_IDS.maya);
  const reloaded = JSON.parse(storage.get('precision-ledger-mock-db-v2'));
  assert.equal(reloaded.transactions.length, updated.transactions.length);
  assert.equal(new Set(reloaded.transactions.map((transaction) => transaction.transactionId)).size, reloaded.transactions.length);
});

test('each account covers every Appendix 2 transaction type and status combination twice', () => {
  const seed = createSeed();
  for (const account of seed.accounts) {
    for (const type of ['DEPOSIT', 'WITHDRAWAL']) {
      for (const status of ['COMPLETED', 'PENDING', 'FAILED']) {
        assert.equal(
          seed.transactions.filter(
            (transaction) => transaction.accountId === account.accountId && transaction.type === type && transaction.status === status,
          ).length,
          2,
        );
      }
    }
  }
});
