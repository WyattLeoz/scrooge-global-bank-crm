import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { configureTransport, setTransport } from '../src/api/http.ts';
import { clientManagement } from '../src/api/client-management.ts';
import { emptyReview, resultLabel, reviewApplies, reviewRequest } from '../src/pages/clients/verification-review.ts';

const findings = {
  ...emptyReview(),
  reviewMethod: 'IN_PERSON',
  evidenceReference: ' CHECK-001 ',
  result: 'PASSED',
  identityEvidenceReviewed: true,
  nameMatches: true,
  dateOfBirthMatches: true,
  attested: true,
};

test('an empty form or unchecked attestation cannot be submitted', () => {
  assert.equal(reviewRequest(emptyReview(), 0), null);
  assert.equal(reviewRequest({ ...findings, attested: false }, 0), null);
  assert.equal(reviewRequest({ ...findings, nameMatches: false }, 0), null);
});

test('passing requests carry explicit findings and the reviewed snapshot version', () => {
  const body = reviewRequest(findings, 7);
  assert.equal(body.profileVersion, 7);
  assert.equal(body.evidenceReference, 'CHECK-001');
  assert.equal(body.reasonCode, 'MANUAL_REVIEW_PASSED');
  assert.equal(Object.hasOwn(body, 'reviewedBy'), false);
  assert.equal(Object.hasOwn(body, 'simulationMarker'), false);
});

test('failure requires a failed finding and a failure reason', () => {
  assert.equal(reviewRequest({ ...findings, result: 'FAILED', reasonCode: 'IDENTITY_MISMATCH' }, 0), null);
  assert.equal(reviewRequest({ ...findings, result: 'FAILED', nameMatches: false }, 0), null);
  assert.equal(reviewRequest({ ...findings, result: 'FAILED', reasonCode: 'IDENTITY_MISMATCH', nameMatches: false }, 0).result, 'FAILED');
});

test('references accept opaque check ids and reject URLs and oversized input', () => {
  for (const evidenceReference of ['', 'https://example.test/case', 'x'.repeat(121)]) {
    assert.equal(reviewRequest({ ...findings, evidenceReference }, 0), null);
  }
});

test('approval advancing recordVersion does not make its review historical', () => {
  const client = { verificationStatus: 'APPROVED', recordVersion: 8, verifiedProfileVersion: 7 };
  assert.equal(reviewApplies(client, { result: 'PASSED', profileVersion: 7 }), true);
  assert.equal(reviewApplies(client, { result: 'FAILED', profileVersion: 7 }), false);
  assert.equal(reviewApplies({ ...client, verifiedProfileVersion: null }, { result: 'PASSED', profileVersion: 7 }), false);
  assert.equal(reviewApplies({ verificationStatus: 'UNVERIFIED', recordVersion: 9 }, { profileVersion: 7 }), false);
});

test('a recorded outcome is labelled from its result, never assumed', () => {
  assert.equal(resultLabel('PASSED'), 'Passed');
  assert.equal(resultLabel('FAILED'), 'Failed');
  assert.equal(resultLabel(undefined), 'Result not recorded');
});

let sent;
beforeEach(() => {
  configureTransport({ apiBaseUrl: '/api' });
  setTransport(async (request) => {
    sent = request;
    return { status: 200, headers: {}, body: {} };
  });
});

test('submission wrapper sends the idempotency key and explicit public review payload', async () => {
  const body = reviewRequest(findings, 3);
  await clientManagement.submitReview('client-a', body, 'review-key');
  assert.equal(sent.url, '/api/v1/clients/client-a/verification-reviews');
  assert.equal(sent.method, 'POST');
  assert.equal(sent.headers['Idempotency-Key'], 'review-key');
  assert.equal(sent.headers['X-CRM-User-Initiated'], 'true');
  assert.deepEqual(sent.body, body);
});

test('history wrapper uses the paginated public read operation', async () => {
  await clientManagement.reviews('client-a', 2, 10);
  assert.equal(sent.url, '/api/v1/clients/client-a/verification-reviews?page=2&size=10');
  assert.equal(sent.method, 'GET');
  assert.equal(sent.headers['X-CRM-User-Initiated'], undefined);
});
