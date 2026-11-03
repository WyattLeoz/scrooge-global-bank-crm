import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  CLIENT_MANAGEMENT_PATH_PREFIXES,
  SERVICE,
  USER_MANAGEMENT_PATH_PREFIXES,
  classifyServicePath,
  resolveServiceOrigin,
} from '../scripts/service-routing.mjs';

const ORIGINS = {
  userManagement: 'http://user:8081',
  clientManagement: 'http://client:8080',
  engagementOutreach: 'http://outreach:8086',
};

test('outreach requests bypass the consolidated Client Management fallback', () => {
  for (const pathname of ['/api/v1/outreach', '/api/v1/outreach/me', '/api/v1/outreach/clients/abc/attempts', '/api/v1/follow-ups']) {
    assert.equal(classifyServicePath(pathname), SERVICE.ENGAGEMENT_OUTREACH);
    assert.equal(resolveServiceOrigin(pathname, ORIGINS), ORIGINS.engagementOutreach);
  }
  assert.equal(classifyServicePath('/api/v1/outreach-export'), SERVICE.CLIENT_MANAGEMENT);
  assert.equal(classifyServicePath('/api/v1/follow-ups-export'), SERVICE.CLIENT_MANAGEMENT);
});

test('public identity, staff, audit and password-reset paths go to User Management', () => {
  for (const pathname of [
    '/api/v1/me',
    '/api/v1/me/logout',
    '/api/v1/me/onboarding-completions',
    '/api/v1/me/password-changes',
    '/api/v1/me/credential-transition-completions',
    '/api/v1/me/mfa-recovery-completions',
    '/api/v1/users',
    '/api/v1/users/1234',
    '/api/v1/users/1234/invitation-resends',
    '/api/v1/users/1234/promotion-transitions/5678/complete',
    '/api/v1/users/1234/email-change-requests/5678/verifications',
    '/api/v1/audit-events',
    '/api/v1/audit-events/abc',
    '/api/v1/password-reset-requests',
    '/api/v1/password-reset-completions',
  ]) {
    assert.equal(classifyServicePath(pathname), SERVICE.USER_MANAGEMENT, pathname);
    assert.equal(resolveServiceOrigin(pathname, ORIGINS), ORIGINS.userManagement, pathname);
  }
});

test('client, account and transaction paths go to Client Management', () => {
  for (const pathname of [
    '/api/v1/clients',
    '/api/v1/clients/abc',
    '/api/v1/clients/abc/accounts',
    '/api/v1/clients/abc/transactions',
    '/api/v1/accounts',
    '/api/v1/accounts/abc',
    '/api/v1/accounts/abc/transactions',
    '/api/v1/transactions/abc',
  ]) {
    assert.equal(classifyServicePath(pathname), SERVICE.CLIENT_MANAGEMENT, pathname);
    assert.equal(resolveServiceOrigin(pathname, ORIGINS), ORIGINS.clientManagement, pathname);
  }
});

test('unknown /api paths default to Client Management rather than failing open elsewhere', () => {
  assert.equal(classifyServicePath('/api/v1/unknown'), SERVICE.CLIENT_MANAGEMENT);
  assert.equal(resolveServiceOrigin('/actuator/health', ORIGINS), ORIGINS.clientManagement);
});

test('prefix matching does not misclassify lookalike paths', () => {
  assert.equal(classifyServicePath('/api/v1/users-export'), SERVICE.CLIENT_MANAGEMENT);
  assert.equal(classifyServicePath('/api/v1/medicals'), SERVICE.CLIENT_MANAGEMENT);
});

test('the prefix tables are ordered with User Management first for proxy precedence', () => {
  assert.ok(USER_MANAGEMENT_PATH_PREFIXES.length > 0);
  assert.ok(CLIENT_MANAGEMENT_PATH_PREFIXES.includes('/api/v1'));
  assert.equal(USER_MANAGEMENT_PATH_PREFIXES.at(-1), '/api/v1/password-reset-completions');
});
