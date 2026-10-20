import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { createSeed, MOCK_USER_IDS } from '../src/mock/seed.ts';
const storage = new Map();
globalThis.localStorage = { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) };
const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');
beforeEach(() => resetMockDb());
const request = (userId, method, path, body) =>
  mockTransport({ method, path, headers: { Authorization: `Bearer ${mockOpenSession(userId)}` }, body });
for (const admin of [MOCK_USER_IDS.alex, MOCK_USER_IDS.root]) {
  test(`${admin} reads meeting history across owners without opening workspaces or changing conversations`, async () => {
    const seed = createSeed();
    const meeting = seed.meetings[0];
    const chats = seed.chats.filter((c) => c.meetingId === meeting.id);
    mockOpenSession(admin);
    const before = JSON.stringify(JSON.parse(storage.get('precision-ledger-mock-db-v2')).meetings);
    for (const path of [
      '/api/v1/meetings',
      `/api/v1/meetings/${meeting.id}`,
      `/api/v1/meetings/${meeting.id}/chats`,
      `/api/v1/meetings/${meeting.id}/context-snapshots/latest`,
      ...chats.map((c) => `/api/v1/meetings/${meeting.id}/chats/${c.id}/messages`),
    ]) {
      assert.equal((await request(admin, 'GET', path)).status, 200, path);
    }
    for (const [method, path, body] of [
      ['POST', '/api/v1/meetings', { clientId: meeting.clientId }],
      ['POST', `/api/v1/meetings/${meeting.id}/chats`, {}],
      ['POST', `/api/v1/meetings/${meeting.id}/conversation/messages`, { content: 'prepare' }],
      ['POST', '/api/v1/connectors/gmail/connect', {}],
      ['POST', '/api/v1/connectors/gmail/disconnect', {}],
    ]) {
      assert.equal((await request(admin, method, path, body)).status, 403, path);
    }
    const saved = JSON.parse(storage.get('precision-ledger-mock-db-v2'));
    assert.equal(JSON.stringify(saved.meetings), before);
  });
}
test('an unassigned Agent still cannot read another Agent’s meeting', async () => {
  const meeting = createSeed().meetings.find((m) => m.agentId === MOCK_USER_IDS.maya);
  assert.equal((await request(MOCK_USER_IDS.wei, 'GET', `/api/v1/meetings/${meeting.id}`)).status, 403);
});
