import assert from 'node:assert/strict';
import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { beforeEach, test } from 'node:test';
import { createSeed, MOCK_USER_IDS as ids } from '../src/mock/seed.ts';
import { AuditRecordChanges, AuditRecordTable, splitAuditField } from '../src/components/audit/AuditRecord.tsx';

const storage = new Map();
globalThis.localStorage = { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) };
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');
beforeEach(() => resetMockDb());

function call(method, path, user = ids.alex) {
  return mockTransport({
    method,
    path,
    body: undefined,
    headers: { Authorization: `Bearer ${mockOpenSession(user)}`, 'X-Correlation-ID': 'audit-record-test' },
  });
}

const record = (operation, attributeName, beforeValue, afterValue) => ({
  operation,
  attributeName,
  beforeValue,
  afterValue,
  agentId: ids.maya,
  clientId: 'c1',
  dateTime: '2026-11-02T01:00:00Z',
  reason: null,
});
const table = (r) => renderToStaticMarkup(createElement(AuditRecordTable, { record: r }));

for (const [operation, before, after] of [
  ['CREATE', '|', 'Amelia|amelia@example.com'],
  ['UPDATE', 'Amelia|a@example.com', 'Amy|amelia@example.com'],
  ['DELETE', 'Amelia|amelia@example.com', '|'],
  ['VERIFY', 'UNVERIFIED|INACTIVE', 'APPROVED|ACTIVE'],
]) {
  test(`${operation} entries show each field's before and after value`, () => {
    const html = table(record(operation, 'First Name|Email Address', before, after));
    assert.match(html, /<th scope="row"[^>]*>First Name<\/th>/);
    assert.match(html, /<th scope="row"[^>]*>Email Address<\/th>/);
    assert.doesNotMatch(html, /No field values were recorded/);
  });
}

test('an older change entry without field values says so, and a read shows no table', () => {
  assert.match(table(record('CREATE', '', '', '')), /No field values were recorded for this event\./);
  const read = table(record('READ', '', '', ''));
  assert.doesNotMatch(read, /<table/);
  assert.doesNotMatch(read, /No field values/);
});

test('client activity lists verify changes inline, and keeps a create to one line', () => {
  const changes = (r) => renderToStaticMarkup(createElement(AuditRecordChanges, { record: r }));
  assert.match(changes(record('VERIFY', 'Verification Status', 'UNVERIFIED', 'APPROVED')), /Verification Status/);
  assert.match(changes(record('CREATE', 'First Name', '', 'Amelia')), />Client record</);
  assert.match(changes(record('UPDATE', '', '', '')), />Client record</);
});

test('a mock create entry carries the client fields with empty before values', async () => {
  const events = (await call('GET', '/api/v1/audit-events?page=0&size=100')).body.items;
  const created = events.find((e) => e.action === 'CLIENT_CREATED');
  const response = await call('GET', `/api/v1/audit-records/${created.eventId}`);
  assert.equal(response.status, 200);
  const r = response.body;
  assert.equal(r.operation, 'CREATE');
  const names = splitAuditField(r.attributeName);
  assert.ok(names.includes('First Name') && names.includes('Email Address'));
  assert.ok(splitAuditField(r.beforeValue).every((v) => v === ''));
  assert.equal(splitAuditField(r.afterValue).length, names.length);
  assert.ok(splitAuditField(r.afterValue).some((v) => v !== ''));

  const verified = events.find((e) => e.action === 'CLIENT_VERIFIED');
  assert.equal((await call('GET', `/api/v1/audit-records/${verified.eventId}`)).body.operation, 'VERIFY');
});

test('a mock delete entry keeps the before values and empties the after values', async () => {
  const seed = createSeed();
  const busy = new Set(seed.accounts.filter((a) => !a.deleted).map((a) => a.clientId));
  const target = seed.clients.find((c) => c.owningAgentId === ids.maya && c.lifecycle === 'ACTIVE' && !busy.has(c.clientId));
  assert.ok(target, 'an active client without accounts');
  const removed = await mockTransport({
    method: 'DELETE',
    path: `/api/v1/clients/${target.clientId}`,
    body: undefined,
    headers: { Authorization: `Bearer ${mockOpenSession(ids.maya)}`, 'X-Correlation-ID': 'audit-record-test' },
  });
  assert.equal(removed.status, 204);
  const events = (await call('GET', '/api/v1/audit-events?page=0&size=100')).body.items;
  const deleted = events.find((e) => e.action === 'CLIENT_DELETED' && e.clientId === target.clientId);
  const r = (await call('GET', `/api/v1/audit-records/${deleted.eventId}`)).body;
  assert.equal(r.operation, 'DELETE');
  assert.ok(splitAuditField(r.afterValue).every((v) => v === ''));
  assert.ok(splitAuditField(r.beforeValue).includes(target.firstName));
});

test('reads and other events have no audit record, and agents may not ask', async () => {
  const events = (await call('GET', '/api/v1/audit-events?page=0&size=100')).body.items;
  const denied = events.find((e) => e.action === 'CLIENT_READ');
  assert.equal((await call('GET', `/api/v1/audit-records/${denied.eventId}`)).status, 404);
  const account = events.find((e) => e.sourceService === 'ACCOUNT_MANAGEMENT');
  assert.equal((await call('GET', `/api/v1/audit-records/${account.eventId}`)).status, 404);

  const client = (await call('GET', '/api/v1/clients?page=0&size=1', ids.maya)).body.items[0];
  await call('GET', `/api/v1/clients/${client.clientId}`, ids.maya);
  const read = (await call('GET', '/api/v1/audit-events?page=0&size=1')).body.items[0];
  assert.equal(read.action, 'CLIENT_READ');
  assert.equal((await call('GET', `/api/v1/audit-records/${read.eventId}`)).status, 404);

  const created = events.find((e) => e.action === 'CLIENT_CREATED');
  assert.equal((await call('GET', `/api/v1/audit-records/${created.eventId}`, ids.maya)).status, 403);
});
