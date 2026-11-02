import assert from 'node:assert/strict';
import { beforeEach, test } from 'node:test';
import { MOCK_USER_IDS } from '../src/mock/seed.ts';

const storage = new Map();
globalThis.localStorage = {
  getItem: (key) => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
};

const { mockOpenSession, mockTransport, resetMockDb } = await import('../src/mock/server.ts');

beforeEach(() => resetMockDb());

test('public onboarding info is accessible without authentication', async () => {
  const res = await mockTransport({
    method: 'GET',
    path: '/api/v1/public/onboarding/mock-token-sample',
    headers: {},
    body: undefined,
  });

  assert.equal(res.status, 200);
  assert.ok(res.body.clientFirstName);
  assert.ok(res.body.clientId);
  assert.ok(res.body.requirements);
});

test('public onboarding document submission accepts upload and sets manual review', async () => {
  const token = 'tok-test-submission';
  const submitRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/public/onboarding/${token}/documents`,
    headers: {},
    body: {},
  });

  assert.equal(submitRes.status, 202);
  assert.equal(submitRes.body.status, 'PROCESSING');

  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);
  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });

  assert.equal(listRes.status, 200);
  const reviewedClient = listRes.body.items.find((c) => c.verificationStatus === 'MANUAL_REVIEW_REQUIRED');
  assert.ok(reviewedClient, 'Client should be in MANUAL_REVIEW_REQUIRED state');

  const docsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${reviewedClient.clientId}/documents`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  assert.equal(docsRes.status, 200);
  assert.ok(Array.isArray(docsRes.body));
  assert.ok(docsRes.body.length >= 2);
});

test('agent can issue verification link and client transitions to PENDING_SUBMISSION', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });

  assert.equal(listRes.status, 200);
  const targetClient = listRes.body.items.find((c) => c.verificationStatus !== 'APPROVED');
  assert.ok(targetClient, 'Must have at least one unapproved client in mock seed');

  const linkRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/clients/${targetClient.clientId}/verification-link`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: {},
  });

  assert.equal(linkRes.status, 200);
  assert.ok(linkRes.body.token);
  assert.ok(linkRes.body.verificationUrl.includes('/onboard/verify'));
  assert.ok(linkRes.body.expiresAt);

  const updatedClientRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${targetClient.clientId}`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });

  assert.equal(updatedClientRes.status, 200);
  assert.equal(updatedClientRes.body.verificationStatus, 'PENDING_SUBMISSION');

  const activityRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${targetClient.clientId}/activity?page=0&size=20`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  const sent = activityRes.body.items.find((a) => a.action === 'VERIFICATION_LINK_SENT');
  assert.ok(sent, 'sending the link is audited');
  assert.equal(sent.description, 'Sent an identity verification link');
});

test('resending verification link invalidates previous token', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  const targetClient = listRes.body.items.find((c) => c.verificationStatus !== 'APPROVED');
  assert.ok(targetClient);

  // Issue first link
  const firstRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/clients/${targetClient.clientId}/verification-link`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: {},
  });
  assert.equal(firstRes.status, 200);
  const token1 = firstRes.body.token;

  // Verify first link works
  const check1 = await mockTransport({
    method: 'GET',
    path: `/api/v1/public/onboarding/${token1}`,
    headers: {},
  });
  assert.equal(check1.status, 200);

  // Issue second link (resend)
  const secondRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/clients/${targetClient.clientId}/verification-link`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: {},
  });
  assert.equal(secondRes.status, 200);
  const token2 = secondRes.body.token;
  assert.notEqual(token1, token2);

  // Previous token must now be invalid / rejected
  const checkOld = await mockTransport({
    method: 'GET',
    path: `/api/v1/public/onboarding/${token1}`,
    headers: {},
  });
  assert.ok(checkOld.status === 400 || checkOld.status === 410, `Expected 400/410, got ${checkOld.status}`);

  // New token must work
  const checkNew = await mockTransport({
    method: 'GET',
    path: `/api/v1/public/onboarding/${token2}`,
    headers: {},
  });
  assert.equal(checkNew.status, 200);
});

test('documents list returns checkResults with outcome pills and evidence', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);

  await mockTransport({
    method: 'POST',
    path: '/api/v1/public/onboarding/tok-check-results/documents',
    headers: {},
    body: {},
  });

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });

  const manualReviewClient = listRes.body.items.find((c) => c.verificationStatus === 'MANUAL_REVIEW_REQUIRED');
  assert.ok(manualReviewClient, 'Client should be in MANUAL_REVIEW_REQUIRED state');

  const docsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${manualReviewClient.clientId}/documents`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });

  assert.equal(docsRes.status, 200);
  assert.ok(Array.isArray(docsRes.body));
  assert.ok(docsRes.body.length >= 2, 'Should have identity and address documents');

  const idDoc = docsRes.body.find((d) => d.documentType === 'IDENTITY_DOCUMENT');
  assert.ok(idDoc);
  assert.ok(Array.isArray(idDoc.checkResults));
  assert.ok(idDoc.checkResults.length > 0);

  const outcomes = idDoc.checkResults.map((c) => c.outcome);
  assert.ok(outcomes.includes('PASS'));
  assert.ok(outcomes.includes('UNKNOWN'));
});

test('rejecting document verification via resending link resets client to PENDING_SUBMISSION', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);

  // Client uploads documents and goes to MANUAL_REVIEW_REQUIRED
  await mockTransport({
    method: 'POST',
    path: '/api/v1/public/onboarding/tok-reject-test/documents',
    headers: {},
    body: {},
  });

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  const manualReviewClient = listRes.body.items.find((c) => c.verificationStatus === 'MANUAL_REVIEW_REQUIRED');
  assert.ok(manualReviewClient, 'Client should be in MANUAL_REVIEW_REQUIRED');

  // Agent rejects and resends link
  const resendRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/clients/${manualReviewClient.clientId}/verification-link`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: {},
  });
  assert.equal(resendRes.status, 200);
  assert.ok(resendRes.body.token);

  // Client should now be in PENDING_SUBMISSION
  const updatedClientRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${manualReviewClient.clientId}`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  assert.equal(updatedClientRes.status, 200);
  assert.equal(updatedClientRes.body.verificationStatus, 'PENDING_SUBMISSION');
});

test('resending verification link marks prior uploaded documents as REJECTED', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);

  // Client uploads documents
  await mockTransport({
    method: 'POST',
    path: '/api/v1/public/onboarding/tok-doc-reject-test/documents',
    headers: {},
    body: {},
  });

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  const client = listRes.body.items.find((c) => c.verificationStatus === 'MANUAL_REVIEW_REQUIRED');
  assert.ok(client);

  const initialDocsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${client.clientId}/documents`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  assert.equal(initialDocsRes.status, 200);
  assert.ok(initialDocsRes.body.length >= 2);
  assert.ok(initialDocsRes.body.every((d) => d.status !== 'REJECTED'));

  // Agent rejects and resends link
  const resendRes = await mockTransport({
    method: 'POST',
    path: `/api/v1/clients/${client.clientId}/verification-link`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: {},
  });
  assert.equal(resendRes.status, 200);

  // Prior documents should now have status REJECTED
  const updatedDocsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${client.clientId}/documents`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  assert.equal(updatedDocsRes.status, 200);
  assert.ok(updatedDocsRes.body.length >= 2);
  assert.ok(updatedDocsRes.body.every((d) => d.status === 'REJECTED'));
});

test('agent and administrator can view documents for an approved client', async () => {
  const agentSession = mockOpenSession(MOCK_USER_IDS.maya);
  const adminSession = mockOpenSession(MOCK_USER_IDS.alex);

  const listRes = await mockTransport({
    method: 'GET',
    path: '/api/v1/clients?page=0&size=10',
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  const approvedClient = listRes.body.items.find((c) => c.verificationStatus === 'APPROVED' && c.owningAgentId === MOCK_USER_IDS.maya);
  assert.ok(approvedClient, 'Approved client owned by agent should exist');

  // Agent fetches documents
  const agentDocsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${approvedClient.clientId}/documents`,
    headers: { Authorization: `Bearer ${agentSession}` },
    body: undefined,
  });
  assert.equal(agentDocsRes.status, 200);
  assert.ok(agentDocsRes.body.length >= 2, 'Should return documents for approved client');
  assert.ok(agentDocsRes.body.some((d) => d.presignedUrl));

  // Admin fetches documents
  const adminDocsRes = await mockTransport({
    method: 'GET',
    path: `/api/v1/clients/${approvedClient.clientId}/documents`,
    headers: { Authorization: `Bearer ${adminSession}` },
    body: undefined,
  });
  assert.equal(adminDocsRes.status, 200);
  assert.ok(adminDocsRes.body.length >= 2, 'Admin should be able to view documents for approved client');
});
