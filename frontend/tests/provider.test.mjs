import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createCognitoProvider, isSafeReturnPath } from '../src/auth/hostedProvider.ts';

const CONFIG = {
  issuer: 'https://cognito-idp.ap-southeast-1.amazonaws.com/pool-1',
  domain: 'https://crm.auth.ap-southeast-1.amazoncognito.com',
  clientId: 'client-1',
  scopes: ['openid', 'email', 'profile'],
  redirectUri: 'https://crm.example/sign-in/callback',
  logoutUri: 'https://crm.example/signed-out',
};

function memoryStorage() {
  const map = new Map();
  return {
    get: (key) => map.get(key) ?? null,
    set: (key, value) => void map.set(key, value),
    remove: (key) => void map.delete(key),
    size: () => map.size,
  };
}

function tokenResponse(overrides = {}) {
  return {
    ok: true,
    json: async () => ({ access_token: 'access-1', refresh_token: 'refresh-1', expires_in: 3600, ...overrides }),
  };
}

function providerWith(overrides = {}) {
  const storage = overrides.storage ?? memoryStorage();
  const calls = [];
  const fetchImpl =
    overrides.fetchImpl ??
    (async (url, init) => {
      calls.push({ url, init });
      return tokenResponse();
    });
  const provider = createCognitoProvider({
    config: { ...CONFIG, ...(overrides.config ?? {}) },
    fetchImpl,
    storage,
    now: overrides.now ?? (() => 1_000_000),
    transactionTtlMs: overrides.transactionTtlMs,
  });
  return { provider, storage, calls };
}

async function beginAndCallback(provider, returnTo = '/app/clients') {
  const { authorizeUrl } = await provider.beginSignIn(returnTo);
  const state = new URL(authorizeUrl).searchParams.get('state');
  const challenge = new URL(authorizeUrl).searchParams.get('code_challenge');
  return { state, challenge, callback: `https://crm.example/sign-in/callback?code=the-code&state=${state}` };
}

test('beginSignIn builds an S256 authorization-code request and stores only PKCE state', async () => {
  const { provider, storage } = providerWith();
  const { authorizeUrl, challenge } = await (async () => {
    const result = await provider.beginSignIn('/app/clients');
    return { authorizeUrl: result.authorizeUrl, challenge: new URL(result.authorizeUrl).searchParams.get('code_challenge') };
  })();

  const url = new URL(authorizeUrl);
  assert.equal(url.origin + url.pathname, `${CONFIG.domain}/oauth2/authorize`);
  assert.equal(url.searchParams.get('response_type'), 'code');
  assert.equal(url.searchParams.get('client_id'), CONFIG.clientId);
  assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(url.searchParams.get('scope'), 'openid email profile');
  assert.equal(url.searchParams.get('redirect_uri'), CONFIG.redirectUri);
  assert.ok(challenge && challenge.length > 0);
  // Only the single short-lived transaction is persisted, and never the verifier itself.
  assert.equal(storage.size(), 1);
  assert.equal(url.searchParams.has('code_verifier'), false);
});

test('authenticator recovery forces provider reauthentication and returns to onboarding', async () => {
  const { provider } = providerWith();
  const { authorizeUrl } = await provider.beginSignIn('/onboarding', { reauthenticate: true });
  const url = new URL(authorizeUrl);
  assert.equal(url.searchParams.get('prompt'), 'login');
  assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(url.searchParams.get('redirect_uri'), CONFIG.redirectUri);
});

test('silent session restoration requests no interactive login page', async () => {
  const { provider } = providerWith();
  const { authorizeUrl } = await provider.beginSignIn('/app/clients', { silent: true });
  const url = new URL(authorizeUrl);
  assert.equal(url.searchParams.get('prompt'), 'none');
  assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
});

test('silent login_required consumes validated state and returns a safe sign-in destination', async () => {
  const { provider, storage, calls } = providerWith();
  const { authorizeUrl } = await provider.beginSignIn('/app/clients', { silent: true });
  const state = new URL(authorizeUrl).searchParams.get('state');
  await assert.rejects(
    () => provider.completeSignIn(`https://crm.example/sign-in/callback?error=login_required&state=${state}`),
    (error) => error.code === 'login-required' && error.returnTo === '/app/clients',
  );
  assert.equal(storage.size(), 0);
  assert.equal(calls.length, 0);
  assert.equal(provider.isAuthenticated(), false);
});

test('a forged login_required callback cannot select a redirect destination', async () => {
  const { provider } = providerWith();
  await assert.rejects(
    () => provider.completeSignIn('https://crm.example/sign-in/callback?error=login_required&state=never-issued'),
    (error) => error.code === 'state-mismatch' && error.returnTo === undefined,
  );
});

test('beginSignIn rejects unsafe return paths', async () => {
  const { provider } = providerWith();
  await assert.rejects(
    () => provider.beginSignIn('https://evil.example/steal'),
    (error) => error.code === 'invalid-return-path',
  );
  await assert.rejects(
    () => provider.beginSignIn('//evil.example'),
    (error) => error.code === 'invalid-return-path',
  );
  assert.equal(isSafeReturnPath('/app/clients'), true);
});

test('beginSignIn fails closed when the provider is unconfigured', async () => {
  const { provider } = providerWith({ config: { domain: '' } });
  await assert.rejects(
    () => provider.beginSignIn('/app/clients'),
    (error) => error.code === 'not-configured',
  );
});

test('completeSignIn exchanges the code, keeps tokens in memory and consumes the transaction', async () => {
  const { provider, storage, calls } = providerWith();
  const { callback, state } = await beginAndCallback(provider);

  const result = await provider.completeSignIn(callback);
  assert.equal(result.returnTo, '/app/clients');
  assert.equal(result.silent, false);
  assert.equal(provider.isAuthenticated(), true);
  assert.equal(provider.accessToken(), 'access-1');
  // The transaction is single-use.
  assert.equal(storage.size(), 0);

  const body = String(calls[0].init.body);
  assert.match(body, /grant_type=authorization_code/);
  assert.match(body, /code=the-code/);
  assert.match(body, /code_verifier=/);
  assert.equal(body.includes(`state=${state}`), false);
});

test('a replayed callback is rejected', async () => {
  const { provider } = providerWith();
  const { callback } = await beginAndCallback(provider);
  await provider.completeSignIn(callback);
  await assert.rejects(
    () => provider.completeSignIn(callback),
    (error) => error.code === 'state-mismatch',
  );
});

test('a callback with an unknown state is rejected', async () => {
  const { provider } = providerWith();
  await assert.rejects(
    () => provider.completeSignIn('https://crm.example/sign-in/callback?code=x&state=never-issued'),
    (error) => error.code === 'state-mismatch',
  );
});

test('a provider denial and a malformed callback are reported distinctly', async () => {
  const { provider } = providerWith();
  await assert.rejects(
    () => provider.completeSignIn('https://crm.example/sign-in/callback?error=access_denied&state=s'),
    (error) => error.code === 'denied',
  );
  await assert.rejects(
    () => provider.completeSignIn('https://crm.example/sign-in/callback?code=x'),
    (error) => error.code === 'invalid-callback',
  );
});

test('an expired transaction is rejected even though it existed', async () => {
  let clock = 1_000_000;
  const { provider } = providerWith({ now: () => clock, transactionTtlMs: 1000 });
  const { callback } = await beginAndCallback(provider);
  clock += 5000;
  await assert.rejects(
    () => provider.completeSignIn(callback),
    (error) => error.code === 'expired-transaction',
  );
});

test('a token endpoint failure does not leave credentials behind', async () => {
  const { provider } = providerWith({
    fetchImpl: async () => ({ ok: false, json: async () => ({ error: 'invalid_grant', error_description: 'bad code' }) }),
  });
  const { callback } = await beginAndCallback(provider);
  await assert.rejects(
    () => provider.completeSignIn(callback),
    (error) => error.code === 'exchange-failed',
  );
  assert.equal(provider.isAuthenticated(), false);
  assert.equal(provider.accessToken(), null);
});

test('refresh replaces the access token but keeps the refresh token', async () => {
  let clock = 1_000_000;
  const calls = [];
  const { provider } = providerWith({
    now: () => clock,
    fetchImpl: async (url, init) => {
      calls.push({ url, init });
      if (String(init.body).includes('grant_type=refresh_token')) {
        return tokenResponse({ access_token: 'access-2', refresh_token: undefined, expires_in: 3600 });
      }
      return tokenResponse();
    },
  });
  const { callback } = await beginAndCallback(provider);
  await provider.completeSignIn(callback);

  clock += 3600 * 1000 + 1; // the first access token has expired
  assert.equal(provider.isAuthenticated(), false);
  assert.equal(await provider.refresh(), true);
  assert.equal(provider.accessToken(), 'access-2');

  // A second refresh still works, proving the original refresh token was retained.
  clock += 3600 * 1000 + 1;
  assert.equal(await provider.refresh(), true);
  assert.equal(calls.filter((c) => String(c.init.body).includes('grant_type=refresh_token')).length, 2);
});

test('recover() returns false with no in-memory session (no durable credentials)', async () => {
  const { provider } = providerWith();
  assert.equal(await provider.recover(), false);
});

test('clear() drops in-memory credentials and cannot be recovered', async () => {
  const { provider } = providerWith();
  const { callback } = await beginAndCallback(provider);
  await provider.completeSignIn(callback);
  provider.clear();
  assert.equal(provider.accessToken(), null);
  assert.equal(await provider.recover(), false);
});

test('providerLogoutUrl targets the provider session with the registered logout URI', async () => {
  const { provider } = providerWith();
  const url = new URL(provider.providerLogoutUrl());
  assert.equal(url.origin + url.pathname, `${CONFIG.domain}/logout`);
  assert.equal(url.searchParams.get('client_id'), CONFIG.clientId);
  assert.equal(url.searchParams.get('logout_uri'), CONFIG.logoutUri);
});

test('authTime is decoded for display only', async () => {
  const { provider } = providerWith({
    fetchImpl: async () => {
      const payload = Buffer.from(JSON.stringify({ auth_time: 1_700_000_000 })).toString('base64url');
      return tokenResponse({ access_token: `h.${payload}.s` });
    },
  });
  const { callback } = await beginAndCallback(provider);
  await provider.completeSignIn(callback);
  assert.equal(provider.authTime(), 1_700_000_000);
});
