import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  USER_MANAGEMENT_OPERATION_COUNT,
  USER_MANAGEMENT_OPERATIONS,
  userOperationById,
  userOperationPath,
} from '../src/api/user-management.ts';

// The public operation ids published in services/user-management/openapi/user-management-v1.yaml
// (the /internal/v1 machine operations are not browser-reachable and are intentionally excluded).
const CANONICAL_PUBLIC = [
  'demoteUser',
  'listUsers',
  'createUser',
  'getUser',
  'updateUserName',
  'deleteUser',
  'resendInvitation',
  'initiatePasswordReset',
  'disableUser',
  'enableUser',
  'startPromotionTransition',
  'getCurrentPromotionTransition',
  'refreshPromotionTransition',
  'completePromotionTransition',
  'transferPromotionClients',
  'cancelPromotionTransition',
  'getMyProfile',
  'getMyEmailChangeRequest',
  'getMfaRecoveryStatus',
  'updateMyName',
  'completeOnboarding',
  'logoutCurrentSession',
  'markSessionPageHidden',
  'requestEmailChange',
  'verifyEmailChange',
  'changeMyPassword',
  'completeCredentialTransition',
  'completeMfaRecovery',
  'requestPasswordReset',
  'completePasswordReset',
  'startMfaRecovery',
  'listAuditEvents',
  'getAuditEvent',
];

test('manifest accounts for every public User Management operation', () => {
  assert.equal(USER_MANAGEMENT_OPERATION_COUNT, 33);
  assert.equal(USER_MANAGEMENT_OPERATIONS.length, 33);
  assert.deepEqual([...USER_MANAGEMENT_OPERATIONS.map((o) => o.operationId)].sort(), [...CANONICAL_PUBLIC].sort());
});

test('operation ids are unique and paths are surface-relative', () => {
  assert.equal(new Set(USER_MANAGEMENT_OPERATIONS.map((o) => o.operationId)).size, USER_MANAGEMENT_OPERATIONS.length);
  for (const operation of USER_MANAGEMENT_OPERATIONS) {
    assert.ok(operation.path.startsWith('/v1/'), `${operation.operationId} path must start with /v1/`);
    assert.ok(!operation.path.startsWith('/api'), `${operation.operationId} path must be surface-relative`);
  }
});

test('the contract keeps 200, 202 and 204 distinct', () => {
  const statuses = USER_MANAGEMENT_OPERATIONS.map((o) => o.successStatus);
  assert.ok(statuses.includes(200));
  assert.ok(statuses.includes(202));
  assert.ok(statuses.includes(204));
  assert.equal(userOperationById('createUser').successStatus, 202);
  assert.equal(userOperationById('logoutCurrentSession').successStatus, 204);
  assert.equal(userOperationById('getMyProfile').successStatus, 200);
});

test('idempotency requirements follow the frozen contract', () => {
  const withKey = USER_MANAGEMENT_OPERATIONS.filter((o) => o.idempotencyKey)
    .map((o) => o.operationId)
    .sort();
  assert.deepEqual(withKey, [
    'completeOnboarding',
    'createUser',
    'deleteUser',
    'demoteUser',
    'disableUser',
    'enableUser',
    'initiatePasswordReset',
    'logoutCurrentSession',
    'requestEmailChange',
    'resendInvitation',
    'startMfaRecovery',
    'startPromotionTransition',
    'updateMyName',
    'updateUserName',
  ]);
  // The controller takes no Idempotency-Key for promotion completion/cancellation.
  assert.equal(userOperationById('completePromotionTransition').idempotencyKey, false);
  assert.equal(userOperationById('cancelPromotionTransition').idempotencyKey, false);
});

test('userOperationPath substitutes and encodes path parameters', () => {
  assert.equal(userOperationPath('getUser', { userId: 'u 1' }), '/v1/users/u%201');
  assert.equal(
    userOperationPath('completePromotionTransition', { userId: 'u1', transitionId: 't1' }),
    '/v1/users/u1/promotion-transitions/t1/complete',
  );
  assert.throws(() => userOperationPath('getUser', {}), /Missing path parameter "userId"/);
});

test('userOperationById rejects unknown ids', () => {
  assert.throws(() => userOperationById('nope'), /Unknown User Management operation/);
});
