import assert from 'node:assert/strict';
import { test } from 'node:test';
import { PAGE_HIDDEN_PATH, watchPageHide } from '../src/auth/pageHide.ts';

const URL = `/api${PAGE_HIDDEN_PATH}`;

function fakeWindow() {
  const listeners = new Map();
  return {
    addEventListener: (type, listener) => listeners.set(type, [...(listeners.get(type) ?? []), listener]),
    removeEventListener: (type, listener) =>
      listeners.set(
        type,
        (listeners.get(type) ?? []).filter((l) => l !== listener),
      ),
    fire: (type, event) => (listeners.get(type) ?? []).forEach((listener) => listener(event)),
    count: (type) => (listeners.get(type) ?? []).length,
  };
}

function recorder(result = Promise.resolve(new Response(null, { status: 204 }))) {
  const calls = [];
  const send = (url, init) => {
    calls.push({ url, init });
    return typeof result === 'function' ? result() : result;
  };
  return { calls, send };
}

test('a page that goes away sends one keepalive POST with the bearer token and nothing else', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  watchPageHide(window, () => 'access-token', URL, send);

  window.fire('pagehide', { persisted: false });

  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, '/api/v1/me/session/page-hidden');
  assert.deepEqual(calls[0].init, { method: 'POST', keepalive: true, headers: { Authorization: 'Bearer access-token' } });
});

test('a page kept in the back/forward cache comes back, so it sends nothing', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  watchPageHide(window, () => 'access-token', URL, send);

  window.fire('pagehide', { persisted: true });

  assert.equal(calls.length, 0);
});

test('without an access token nothing is sent', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  watchPageHide(window, () => null, URL, send);

  window.fire('pagehide', { persisted: false });

  assert.equal(calls.length, 0);
});

test('signing out removes the listener, so a signed-out page sends nothing', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  const stop = watchPageHide(window, () => 'access-token', URL, send);

  stop();
  window.fire('pagehide', { persisted: false });

  assert.equal(window.count('pagehide'), 0);
  assert.equal(calls.length, 0);
});

test('the token is read when the page goes away, not when the listener was added', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  let token = 'first';
  watchPageHide(window, () => token, URL, send);
  token = 'refreshed';

  window.fire('pagehide', { persisted: false });

  assert.equal(calls[0].init.headers.Authorization, 'Bearer refreshed');
});

test('a rejected or throwing send is ignored', async () => {
  const window = fakeWindow();
  const rejected = recorder(() => Promise.reject(new TypeError('Failed to fetch')));
  watchPageHide(window, () => 'access-token', URL, rejected.send);
  assert.doesNotThrow(() => window.fire('pagehide', { persisted: false }));

  const throwing = fakeWindow();
  watchPageHide(
    throwing,
    () => 'access-token',
    URL,
    () => {
      throw new TypeError('keepalive quota exceeded');
    },
  );
  assert.doesNotThrow(() => throwing.fire('pagehide', { persisted: false }));
  await new Promise((resolve) => setImmediate(resolve));
});

test('no user-initiated header: going away is not activity', () => {
  const window = fakeWindow();
  const { calls, send } = recorder();
  watchPageHide(window, () => 'access-token', URL, send);

  window.fire('pagehide', { persisted: false });

  assert.deepEqual(Object.keys(calls[0].init.headers), ['Authorization']);
});
