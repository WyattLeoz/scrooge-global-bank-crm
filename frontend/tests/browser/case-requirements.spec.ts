import { expect, test, type Page } from '@playwright/test';

// Focused case-page coverage with stubbed sign-in and case API responses, not authenticated acceptance evidence.
const AGENT = '5b0f4c1e-7d1a-4f0e-9a51-2a8e3c6b9d10';
const CASE = 'CASE-2026-0001';

function requirement(code: string, label: string) {
  return { code, label, guidance: `${label}.`, status: 'PENDING', attachmentId: null, note: null, updatedBy: null, updatedAt: null };
}

/** A case whose saved requirements change only through the PUT the page sends, as the case service answers it. */
function server() {
  const detail = {
    requestCase: {
      caseNumber: CASE,
      category: 'PERSONAL_DETAILS_CHANGE',
      clientName: 'Jane Tan',
      clientRef: 'client-a',
      details: 'Jane has moved and wants her address updated.',
      status: 'NEW',
      flaggedByMe: false,
      assignedUserId: AGENT,
      nextStatuses: ['IN_REVIEW', 'ESCALATED', 'REJECTED'],
      version: 1,
      createdAt: '2026-11-02T02:00:00Z',
      updatedAt: '2026-11-02T02:00:00Z',
      source: 'MANUAL',
      clientEmail: null,
      subject: null,
      receivedAt: null,
      classifiedBy: null,
      classificationConfidence: null,
      classificationReason: null,
      categoryNeedsReview: false,
      requirementsOutstanding: true,
      replyByEmail: false,
      priority: null,
      dueAt: '2026-11-09T02:00:00Z',
      deadline: 'ON_TRACK',
    },
    timeline: [],
    requirements: [
      requirement('NEW_DETAILS_STATED', 'New details stated'),
      requirement('IDENTITY_DOCUMENT', 'Identity document'),
      requirement('PROOF_OF_NEW_DETAILS', 'Proof of the new details'),
    ],
    messages: [],
    attachments: [],
    repeatOf: null,
    mergedInto: null,
  };
  const saves: Array<{ code: string; body: Record<string, unknown> }> = [];
  return {
    saves,
    // A fresh copy each time, as a real response is: no row keeps the object it was given before.
    detail: () => structuredClone(detail),
    save(code: string, body: Record<string, unknown>) {
      saves.push({ code, body });
      const saved = detail.requirements.find((r) => r.code === code)!;
      Object.assign(saved, { status: body.status, note: body.note ?? null, updatedBy: AGENT, updatedAt: '2026-11-02T02:05:00Z' });
      detail.requestCase.version += 1;
      return structuredClone(detail);
    },
  };
}

async function prepare(page: Page) {
  const state = server();
  await page.route('**/runtime-config.json', (route) =>
    route.fulfill({
      json: {
        environment: 'test',
        apiBaseUrl: '/api',
        awsRegion: 'ap-southeast-1',
        cognitoUserPoolId: 'test-pool',
        cognitoClientId: 'test-client',
        cognitoDomain: 'https://provider.example.test',
        cognitoScopes: 'openid email',
      },
    }),
  );
  await page.route('https://provider.example.test/oauth2/token', (route) =>
    route.fulfill({
      headers: { 'access-control-allow-origin': '*' },
      json: { access_token: 'synthetic-agent-token', refresh_token: 'synthetic-refresh-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: { id: AGENT, firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.test', role: 'AGENT', status: 'ACTIVE' },
    }),
  );
  await page.route(`**/api/v1/cases/${CASE}`, (route) => route.fulfill({ json: state.detail() }));
  await page.route(`**/api/v1/cases/${CASE}/requirements/*`, (route) => {
    const code = decodeURIComponent(new URL(route.request().url()).pathname.split('/').pop()!);
    return route.fulfill({ json: state.save(code, route.request().postDataJSON() as Record<string, unknown>) });
  });
  return state;
}

async function openCase(page: Page) {
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.case-agent',
        JSON.stringify({ verifier: 'synthetic-verifier', returnTo: path, createdAt: Date.now() }),
      ),
    `/app/cases/${CASE}`,
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=case-agent');
  await expect(page).toHaveURL(new RegExp(`/app/cases/${CASE}$`));
  await expect(page.getByText('0 of 3 done')).toBeVisible();
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('saving one requirement keeps an unsaved change on another', async ({ page }) => {
  const state = await prepare(page);
  await openCase(page);

  await page.getByLabel('Proof of the new details status').selectOption('NOT_APPLICABLE');
  await page.getByLabel('Proof of the new details note').fill('Phone change only');
  await page.getByLabel('New details stated status').selectOption('RECEIVED');
  await page.getByRole('button', { name: 'Save' }).first().click();

  await expect(page.getByText('1 of 3 done')).toBeVisible();
  await expect(page.getByLabel('New details stated status')).toHaveValue('RECEIVED');
  await expect(page.getByLabel('Proof of the new details status')).toHaveValue('NOT_APPLICABLE');
  await expect(page.getByLabel('Proof of the new details note')).toHaveValue('Phone change only');
  await expect(page.getByRole('button', { name: 'Save' })).toHaveCount(1);
  expect(state.saves.map((s) => s.code)).toEqual(['NEW_DETAILS_STATED']);
});

test('Undo returns a row to what was last saved', async ({ page }) => {
  await prepare(page);
  await openCase(page);

  await page.getByLabel('New details stated status').selectOption('RECEIVED');
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('1 of 3 done')).toBeVisible();

  await page.getByLabel('New details stated status').selectOption('NOT_APPLICABLE');
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(page.getByLabel('New details stated status')).toHaveValue('RECEIVED');
  await expect(page.getByRole('button', { name: 'Save' })).toHaveCount(0);
});
