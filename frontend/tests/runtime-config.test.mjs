import assert from 'node:assert/strict';
import { test } from 'node:test';
import { DEFAULT_RUNTIME_CONFIG, RuntimeConfigError, loadRuntimeConfig, parseRuntimeConfig } from '../src/runtime-config.ts';

test('missing fields fall back to safe defaults', () => {
  const config = parseRuntimeConfig({});
  assert.deepEqual(config, DEFAULT_RUNTIME_CONFIG);
  assert.equal(config.apiBaseUrl, '/api');
  assert.equal(config.cognitoDomain, '');
  assert.equal(config.cognitoClientId, '');
});

test('bases and the provider domain are normalized by stripping trailing slashes', () => {
  const config = parseRuntimeConfig({
    apiBaseUrl: '/api/',
    cognitoDomain: 'https://example.auth.ap-southeast-1.amazoncognito.com/',
  });
  assert.equal(config.apiBaseUrl, '/api');
  assert.equal(config.cognitoDomain, 'https://example.auth.ap-southeast-1.amazoncognito.com');
});

test('provider settings parse without dropping fields', () => {
  const config = parseRuntimeConfig({
    environment: 'staging',
    apiBaseUrl: 'https://crm.example.com/api',
    cognitoClientId: 'abc123',
    cognitoUserPoolId: 'ap-southeast-1_XYZ',
    cognitoDomain: 'https://crm.auth.ap-southeast-1.amazoncognito.com',
    cognitoScopes: 'openid email profile',
  });
  assert.equal(config.environment, 'staging');
  assert.equal(config.apiBaseUrl, 'https://crm.example.com/api');
  assert.equal(config.cognitoClientId, 'abc123');
  assert.equal(config.cognitoUserPoolId, 'ap-southeast-1_XYZ');
  assert.equal(config.cognitoScopes, 'openid email profile');
});

test('wrong field types and value shapes are rejected', () => {
  assert.throws(() => parseRuntimeConfig({ environment: 5 }), /must be a string/);
  assert.throws(() => parseRuntimeConfig({ cognitoClientId: 5 }), /must be a string/);
  assert.throws(() => parseRuntimeConfig({ environment: '' }), /must not be empty/);
  assert.throws(() => parseRuntimeConfig({ apiBaseUrl: '' }), /must not be empty/);
  assert.throws(() => parseRuntimeConfig({ apiBaseUrl: 'api' }), /origin-relative/);
});

test('non-object payloads are rejected', () => {
  assert.throws(() => parseRuntimeConfig(null), /JSON object/);
  assert.throws(() => parseRuntimeConfig([]), /JSON object/);
  assert.ok(new RuntimeConfigError('x') instanceof Error);
});

test('unknown keys are ignored so an older deployment file still loads', () => {
  const config = parseRuntimeConfig({ environment: 'local', validationWorkspaceEnabled: true, internalBaseUrl: '/internal' });
  assert.equal(config.environment, 'local');
  assert.equal(config.apiBaseUrl, '/api');
});

test('loadRuntimeConfig falls back to defaults when the file is absent or errors', async () => {
  const notFound = await loadRuntimeConfig(async () => ({ ok: false, json: async () => ({}) }));
  assert.deepEqual(notFound, DEFAULT_RUNTIME_CONFIG);

  const networkError = await loadRuntimeConfig(async () => {
    throw new Error('offline');
  });
  assert.deepEqual(networkError, DEFAULT_RUNTIME_CONFIG);
});

test('loadRuntimeConfig parses a valid file', async () => {
  const config = await loadRuntimeConfig(async () => ({
    ok: true,
    json: async () => ({ environment: 'local', cognitoClientId: 'abc', cognitoDomain: 'https://crm.auth.example.com' }),
  }));
  assert.equal(config.cognitoClientId, 'abc');
  assert.equal(config.cognitoDomain, 'https://crm.auth.example.com');
});
