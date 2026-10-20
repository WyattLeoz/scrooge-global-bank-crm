import assert from 'node:assert/strict';
import { test } from 'node:test';
import { buildQueryString, buildUrl, joinUrl, normalizeBase } from '../src/api/url.ts';

test('a configured /api base never doubles to /api/api', () => {
  assert.equal(joinUrl('/api', '/v1/clients'), '/api/v1/clients');
  assert.equal(joinUrl('/api/', '/v1/clients'), '/api/v1/clients');
  assert.equal(joinUrl('/api', 'v1/clients'), '/api/v1/clients');
});

test('absolute origin bases compose the same way', () => {
  assert.equal(joinUrl('https://svc.example/api', '/v1/clients'), 'https://svc.example/api/v1/clients');
  assert.equal(joinUrl('', '/v1/clients'), '/v1/clients');
  assert.equal(normalizeBase('https://svc.example/'), 'https://svc.example');
});

test('query strings drop empty values and encode the rest', () => {
  assert.equal(buildQueryString(), '');
  assert.equal(buildQueryString({ page: 0, size: 20, search: undefined, lifecycle: '' }), '?page=0&size=20');
  assert.equal(buildQueryString({ search: 'a b&c' }), '?search=a+b%26c');
});

test('buildUrl combines base, path and query', () => {
  assert.equal(buildUrl('/api', '/v1/clients', { page: 1, size: 20 }), '/api/v1/clients?page=1&size=20');
  assert.equal(buildUrl('/internal', '/v1/client-lifecycle-reservations/x/commit'), '/internal/v1/client-lifecycle-reservations/x/commit');
});
