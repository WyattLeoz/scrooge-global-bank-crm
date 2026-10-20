import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import {
  ApiError,
  USER_INITIATED_HEADER,
  configureTransport,
  onSessionInvalid,
  request,
  requestBinary,
  subscribeLatency,
  setAccessToken,
  setTransport,
} from '../src/api/http.ts';

let sent;
let scripted;

function respond(resolver) {
  scripted = resolver;
}

beforeEach(() => {
  sent = undefined;
  configureTransport({ apiBaseUrl: '/api' });
  setAccessToken(null);
  setTransport(async (req) => {
    sent = req;
    return scripted(req);
  });
});

test('success returns the parsed body and composes the public base once', async () => {
  respond(() => ({ status: 200, headers: {}, body: { items: [] } }));
  const result = await request('/v1/clients', { query: { page: 0, size: 20 } });
  assert.deepEqual(result, { items: [] });
  assert.equal(sent.url, '/api/v1/clients?page=0&size=20');
  assert.equal(sent.method, 'GET');
});

test('a 204 response resolves with no body', async () => {
  respond(() => ({ status: 204, headers: {}, body: undefined }));
  assert.equal(await request('/v1/clients/1', { method: 'DELETE' }), undefined);
});

test('an RFC 9457 problem becomes an ApiError with safe fields', async () => {
  respond(() => ({
    status: 400,
    headers: {},
    body: {
      code: 'validation-error',
      title: 'Bad request',
      detail: 'nope',
      correlationId: 'server-cid',
      errors: [{ field: 'email', message: 'invalid' }],
    },
  }));
  await assert.rejects(
    () => request('/v1/clients', { method: 'POST', body: {} }),
    (error) => {
      assert.ok(error instanceof ApiError);
      assert.equal(error.status, 400);
      assert.equal(error.code, 'validation-error');
      assert.equal(error.correlationId, 'server-cid');
      assert.deepEqual(error.fieldErrors, [{ field: 'email', message: 'invalid' }]);
      assert.equal(error.isUncertain, false);
      return true;
    },
  );
});

test('a transport failure is status 0 and uncertain', async () => {
  setTransport(async () => {
    throw new TypeError('failed to fetch');
  });
  await assert.rejects(
    () => request('/v1/clients'),
    (error) => error instanceof ApiError && error.status === 0 && error.code === 'network-error' && error.isUncertain === true,
  );
});

test('an aborted request is reported distinctly', async () => {
  setTransport(async () => {
    const error = new Error('aborted');
    error.name = 'AbortError';
    throw error;
  });
  await assert.rejects(
    () => request('/v1/clients'),
    (error) => error instanceof ApiError && error.code === 'request-aborted',
  );
});

test('a 5xx is uncertain, a 4xx is not', async () => {
  respond(() => ({ status: 503, headers: {}, body: { code: 'dependency-unavailable' } }));
  await assert.rejects(
    () => request('/v1/clients'),
    (error) => error.isUncertain === true,
  );
  respond(() => ({ status: 409, headers: {}, body: { code: 'stale-version' } }));
  await assert.rejects(
    () => request('/v1/clients/1', { method: 'PUT', body: {} }),
    (error) => error.isUncertain === false,
  );
});

test('a bearer token is attached to authenticated requests and never to anonymous ones', async () => {
  respond(() => ({ status: 200, headers: {}, body: {} }));
  setAccessToken('token-123');
  await request('/v1/me');
  assert.equal(sent.headers.Authorization, 'Bearer token-123');

  await request('/v1/password-reset-requests', { method: 'POST', body: {}, anonymous: true });
  assert.equal(sent.headers.Authorization, undefined);
});

test('no Authorization header is sent when there is no access token', async () => {
  respond(() => ({ status: 200, headers: {}, body: {} }));
  await request('/v1/clients');
  assert.equal(sent.headers.Authorization, undefined);
});

test('idempotency and user-initiated headers are attached', async () => {
  respond(() => ({ status: 201, headers: {}, body: {} }));
  await request('/v1/accounts', { method: 'POST', body: {}, idempotencyKey: 'key-1', userInitiated: true });
  assert.equal(sent.headers['Idempotency-Key'], 'key-1');
  assert.equal(sent.headers[USER_INITIATED_HEADER], 'true');
  assert.equal(sent.headers['Content-Type'], 'application/json');
});

test('a 401 from a signed-in session notifies session-invalid listeners, an anonymous 401 does not', async () => {
  let notified = 0;
  const unsubscribe = onSessionInvalid(() => notified++);
  respond(() => ({ status: 401, headers: {}, body: { code: 'session-not-authorized' } }));
  await assert.rejects(() => request('/v1/clients'));
  assert.equal(notified, 1);

  respond(() => ({ status: 401, headers: {}, body: { code: 'authentication-required' } }));
  await assert.rejects(() => request('/v1/password-reset-requests', { method: 'POST', body: {}, anonymous: true }));
  assert.equal(notified, 1);
  unsubscribe();
});

test('legacy API paths use the configured base once and keep the canonical mock path', async () => {
  configureTransport({ apiBaseUrl: 'https://crm.example/api' });
  respond(() => ({ status: 200, headers: {}, body: {} }));
  await request('/api/v1/meetings', { query: { page: 0 } });
  assert.equal(sent.url, 'https://crm.example/api/v1/meetings?page=0');
  assert.equal(sent.path, '/api/v1/meetings?page=0');
});

test('session probes do not invalidate access when they handle their own denial', async () => {
  let notified = 0;
  const unsubscribe = onSessionInvalid(() => notified++);
  try {
    respond(() => ({ status: 401, headers: {}, body: {} }));
    await assert.rejects(() => request('/v1/me', { invalidateSession: false }));
    assert.equal(notified, 0);
  } finally {
    unsubscribe();
  }
});

test('late unauthorized responses cannot invalidate a newer session or logout', async () => {
  let notified = 0;
  const unsubscribe = onSessionInvalid(() => notified++);
  try {
    for (const nextToken of ['new-session', null]) {
      let finish;
      setAccessToken('old-session');
      setTransport(
        () =>
          new Promise((resolve) => {
            finish = resolve;
          }),
      );
      const pending = request('/api/v1/me');
      setAccessToken(nextToken);
      finish({ status: 401, headers: {}, body: {} });
      await assert.rejects(pending);
    }
    assert.equal(notified, 0);
  } finally {
    unsubscribe();
  }
});

test('binary downloads preserve bytes, cancellation, idempotency and anonymous headers', async () => {
  const controller = new AbortController();
  const pdf = '%PDF-1.4 test';
  setAccessToken('private-token');
  respond(() => ({ status: 200, headers: {}, body: pdf }));
  const result = await requestBinary('/api/v1/documents/1/pdf', 'application/pdf', {
    anonymous: true,
    idempotencyKey: 'export-1',
    signal: controller.signal,
    query: { version: 2 },
  });
  assert.equal(await result.text(), pdf);
  assert.equal(result.type, 'application/pdf');
  assert.equal(sent.url, '/api/v1/documents/1/pdf?version=2');
  assert.equal(sent.signal, controller.signal);
  assert.equal(sent.headers.Accept, 'application/pdf');
  assert.equal(sent.headers['Idempotency-Key'], 'export-1');
  assert.equal(sent.headers.Authorization, undefined);
});

test('binary failures retain the server problem and correlation header', async () => {
  respond(() => ({ status: 403, headers: { 'x-correlation-id': 'export-cid' }, body: { code: 'FORBIDDEN' } }));
  await assert.rejects(
    () => requestBinary('/api/v1/documents/1/pdf', 'application/pdf'),
    (error) => error instanceof ApiError && error.code === 'FORBIDDEN' && error.correlationId === 'export-cid',
  );
});

test('network failure publishes latency exactly once', async () => {
  let updates = 0;
  const unsubscribe = subscribeLatency(() => updates++);
  try {
    setTransport(async () => {
      throw new TypeError('offline');
    });
    await assert.rejects(() => request('/v1/clients'));
    assert.equal(updates, 1);
  } finally {
    unsubscribe();
  }
});
