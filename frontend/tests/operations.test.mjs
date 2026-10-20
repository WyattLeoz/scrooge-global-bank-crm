import assert from 'node:assert/strict';
import { test } from 'node:test';
import { OPERATIONS, OPERATION_COUNT, operationById, operationPath } from '../src/api/operations.ts';

// The public operation ids published in services/client-management/openapi/client-management-v1.json.
// The `/internal/v1` machine operations are service-to-service and are intentionally excluded: the
// browser application must never call them.
const CANONICAL_PUBLIC = [
  'listClients',
  'createClient',
  'getClient',
  'updateClient',
  'deleteClient',
  'getClientActivity',
  'submitVerificationReview',
  'listVerificationReviews',
  'listClientAccounts',
  'openAccount',
  'getAccount',
  'deleteAccount',
  'listClientTransactions',
  'listAccountTransactions',
  'getTransaction',
];

test('manifest accounts for every public Client Management operation', () => {
  assert.equal(OPERATION_COUNT, 15);
  assert.equal(OPERATIONS.length, 15);
  assert.deepEqual([...OPERATIONS.map((o) => o.operationId)].sort(), [...CANONICAL_PUBLIC].sort());
});

test('no internal operation is represented in the browser manifest', () => {
  const forbidden = ['decideClientAccess', 'checkClientEligibility', 'acquireLifecycleReservation', 'resetCursor'];
  for (const id of forbidden) {
    assert.ok(!OPERATIONS.some((o) => o.operationId === id), `${id} must not be browser-reachable`);
  }
});

test('operation ids are unique', () => {
  assert.equal(new Set(OPERATIONS.map((o) => o.operationId)).size, OPERATIONS.length);
});

test('every operation has a real wrapper and a surface-relative public path', () => {
  for (const op of OPERATIONS) {
    assert.ok(op.wrapper.length > 0, `${op.operationId} needs a wrapper`);
    assert.ok(op.path.startsWith('/v1/'), `${op.operationId} path must start with /v1/`);
    assert.ok(!op.path.startsWith('/api'), `${op.operationId} path must be surface-relative`);
    assert.ok(!op.path.startsWith('/internal'), `${op.operationId} path must not target the internal surface`);
  }
});

test('operationPath substitutes and encodes path parameters', () => {
  const spec = operationById('getClient');
  assert.equal(operationPath(spec, { clientId: 'abc-123' }), '/v1/clients/abc-123');
  assert.equal(operationPath(spec, { clientId: 'a b' }), '/v1/clients/a%20b');
  assert.throws(() => operationPath(spec, {}), /Missing path parameter/);
});

test('operationById rejects unknown ids', () => {
  assert.throws(() => operationById('nope'), /Unknown/);
});
