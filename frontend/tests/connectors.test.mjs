import assert from 'node:assert/strict';
import { test } from 'node:test';
import { connectedLine, connectorRows, connectorsHint, googleReturnTarget, landingNotices } from '../src/components/cases/connectors.ts';

const gmailOn = {
  state: 'CONNECTED',
  emailAddress: 'agent@example.com',
  connectedAt: '2026-10-01T00:00:00Z',
  lastFetchedAt: '2026-10-02T00:00:00Z',
};
const gmailOff = { state: 'NOT_CONNECTED', emailAddress: null, connectedAt: null, lastFetchedAt: null };
const sources = (calendar = {}, builtIn = false) => ({
  calendar: { state: 'NOT_CONNECTED', accountEmail: null, connectedAt: null, lastUsedAt: null, viaGmail: false, ...calendar },
  builtIn,
});
const byId = (rows, id) => rows.find((r) => r.id === id);

test('the panel lists Gmail and Google Calendar with their one-line descriptions and what uses them', () => {
  const rows = connectorRows(gmailOff, sources());

  assert.deepEqual(
    rows.map((r) => [r.id, r.name, r.description, r.usedBy]),
    [
      ['gmail', 'Gmail', 'Client emails become cases.', 'Request inbox and replies to clients'],
      ['calendar', 'Google Calendar', 'Meetings with your clients.', 'Meeting briefs, the notetaker and meeting notes on cases'],
    ],
  );
});

test('a return from Google to the inbox is passed on to Connected apps with only its own result', () => {
  assert.equal(googleReturnTarget(new URLSearchParams('gmail=connected')), '/app/profile/connected-apps?gmail=connected');
  assert.equal(googleReturnTarget(new URLSearchParams('calendar=failed&page=2')), '/app/profile/connected-apps?calendar=failed');
  assert.equal(googleReturnTarget(new URLSearchParams('status=NEW')), null);
});

test('nothing connected: grey pills and a Connect button on every row', () => {
  const rows = connectorRows(gmailOff, sources());

  assert.deepEqual(
    rows.map((r) => [r.pill, r.action]),
    [
      ['NOT CONNECTED', 'Connect'],
      ['NOT CONNECTED', 'Connect'],
    ],
  );
});

test('connected rows show the account, when they were last used and a Disconnect button', () => {
  const rows = connectorRows(gmailOn, sources({ state: 'CONNECTED', accountEmail: 'cal@example.com', lastUsedAt: '2026-10-03T00:00:00Z' }));

  assert.deepEqual(
    rows.map((r) => [r.pill, r.action, r.account, r.syncedAt]),
    [
      ['CONNECTED', 'Disconnect', 'agent@example.com', '2026-10-02T00:00:00Z'],
      ['CONNECTED', 'Disconnect', 'cal@example.com', '2026-10-03T00:00:00Z'],
    ],
  );
});

test('a connection Google no longer accepts shows RECONNECT with a Reconnect button', () => {
  const rows = connectorRows({ ...gmailOn, state: 'NEEDS_REAUTH' }, sources({ state: 'RECONNECT', accountEmail: 'cal@example.com' }));

  assert.deepEqual(
    rows.map((r) => [r.pill, r.action]),
    [
      ['RECONNECT', 'Reconnect'],
      ['RECONNECT', 'Reconnect'],
    ],
  );
});

test('Calendar and Gmail are independent: one connected, the other not', () => {
  const rows = connectorRows(gmailOff, sources({ state: 'CONNECTED', accountEmail: 'cal@example.com' }));

  assert.equal(byId(rows, 'gmail').pill, 'NOT CONNECTED');
  assert.equal(byId(rows, 'calendar').pill, 'CONNECTED');
});

test('an older Gmail grant that holds Calendar shows connected but offers Connect, not a Disconnect that would do nothing', () => {
  const calendar = byId(
    connectorRows(gmailOn, sources({ state: 'CONNECTED', accountEmail: 'agent@example.com', viaGmail: true })),
    'calendar',
  );

  assert.equal(calendar.pill, 'CONNECTED');
  assert.equal(calendar.action, 'Connect');
  assert.match(calendar.note, /Gmail permission/);
});

test('a built-in example calendar counts as connected and offers nothing to change', () => {
  const calendar = byId(connectorRows(gmailOff, sources({ state: 'CONNECTED' }, true)), 'calendar');

  assert.deepEqual([calendar.pill, calendar.action], ['CONNECTED', null]);
});

test('while loading, or when a deployment is not set up, a row offers nothing', () => {
  assert.deepEqual(
    connectorRows(null, null).map((r) => [r.pill, r.action]),
    [
      ['NOT CONNECTED', null],
      ['NOT CONNECTED', null],
    ],
  );
  const unset = connectorRows({ ...gmailOff, state: 'NOT_CONFIGURED' }, sources({ state: 'NOT_CONFIGURED' }));
  assert.deepEqual(
    unset.map((r) => r.action),
    [null, null],
  );
});

test('rows carry display fields only, never a token', () => {
  const rows = connectorRows(gmailOn, sources({ state: 'CONNECTED', refreshToken: 'secret-token-123' }));

  assert.doesNotMatch(JSON.stringify(rows), /secret-token-123/);
});

test('the status line reads "Connected as <account> · Synced <relative time>"', () => {
  const relative = (iso) => `at ${iso}`;
  const row = byId(connectorRows(gmailOn, sources()), 'gmail');

  assert.equal(connectedLine(row, relative), 'Connected as agent@example.com · Synced at 2026-10-02T00:00:00Z');
  assert.equal(connectedLine({ ...row, syncedAt: null }, relative), 'Connected as agent@example.com');
  assert.equal(connectedLine({ ...row, account: null }, relative), 'Synced at 2026-10-02T00:00:00Z');
  assert.equal(connectedLine({ ...row, account: null, syncedAt: null }, relative), null);
  assert.equal(connectedLine({ ...row, pill: 'RECONNECT' }, relative), null);
});

test('the button hint counts connected sources and flags any that need attention', () => {
  assert.deepEqual(connectorsHint(connectorRows(gmailOff, sources())), {
    connected: 0,
    needsAttention: false,
    label: 'Connected apps · 0 connected',
  });

  const both = connectorsHint(connectorRows(gmailOn, sources({ state: 'CONNECTED' })));
  assert.deepEqual(both, { connected: 2, needsAttention: false, label: 'Connected apps · 2 connected' });

  const reconnect = connectorsHint(connectorRows({ ...gmailOn, state: 'NEEDS_REAUTH' }, sources({ state: 'CONNECTED' })));
  assert.deepEqual(reconnect, { connected: 1, needsAttention: true, label: 'Connected apps · 1 connected' });
});

test('coming back from Google says what happened for the source that was connected', () => {
  assert.deepEqual(landingNotices('connected', null, true), [{ tone: 'emerald', text: 'Gmail connected. Fetch to import client emails.' }]);
  assert.deepEqual(landingNotices('connected', null, false), []);
  assert.equal(landingNotices('failed', null, false)[0].tone, 'rose');
  assert.deepEqual(landingNotices(null, 'connected', false), [{ tone: 'emerald', text: 'Google Calendar connected.' }]);
  assert.match(landingNotices(null, 'failed', false)[0].text, /Google Calendar was not connected/);
  assert.deepEqual(landingNotices(null, null, true), []);
});
