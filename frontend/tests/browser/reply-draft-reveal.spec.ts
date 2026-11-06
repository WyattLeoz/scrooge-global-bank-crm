import { expect, test, type Page } from '@playwright/test';

// Focused reply-box coverage with stubbed sign-in and case API responses, not authenticated acceptance evidence.
const AGENT = '5b0f4c1e-7d1a-4f0e-9a51-2a8e3c6b9d10';
const CASE = 'CASE-2026-0002';
const TEXT = 'Dear Jane,\n\nThank you for your email. We need a copy of your photo ID to update your address.\n\nKind regards,\nAda';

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
  requirements: [],
  messages: [],
  attachments: [],
  repeatOf: null,
  mergedInto: null,
};

async function openCase(page: Page, generatedBy: 'model' | 'template') {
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
  await page.route(`**/api/v1/cases/${CASE}`, (route) => route.fulfill({ json: structuredClone(detail) }));
  await page.route(`**/api/v1/cases/${CASE}/reply-draft`, (route) =>
    route.fulfill({
      json: { text: TEXT, generatedBy, model: generatedBy === 'model' ? 'nova-lite' : null, facts: [], warnings: [] },
    }),
  );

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
  await expect(page.getByRole('button', { name: 'Draft reply' })).toBeVisible();
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test("the model's draft fades in word by word, then the reply box takes over with the same text", async ({ page }) => {
  await openCase(page, 'model');
  await page.getByRole('button', { name: 'Draft reply' }).click();

  const reveal = page.getByTestId('reply-reveal');
  await expect(reveal).toBeVisible();
  // Every word is its own fade, started a little after the one before it.
  const delays = await reveal
    .locator('span')
    .evaluateAll((spans) => spans.map((s) => Number.parseInt((s as HTMLElement).style.animationDelay, 10)));
  expect(delays.length).toBe(TEXT.split(/\s+/).length);
  expect(delays[0]).toBe(0);
  expect(delays.every((d, i) => i === 0 || d > delays[i - 1])).toBe(true);
  // Line breaks are kept, so the reveal lays out as the textarea will.
  expect(await reveal.textContent()).toBe(TEXT);
  await expect(page.getByRole('textbox', { name: 'Reply' })).toBeHidden();
  // It covers the reply box exactly, so nothing moves when the box takes over.
  expect(await reveal.boundingBox()).toEqual(await page.getByRole('textbox', { name: 'Reply' }).boundingBox());

  await expect(reveal).toBeHidden();
  await expect(page.getByRole('textbox', { name: 'Reply' })).toBeVisible();
  await expect(page.getByRole('textbox', { name: 'Reply' })).toHaveValue(TEXT);
});

test('a click on the reveal skips it and puts the cursor in the reply box', async ({ page }) => {
  await openCase(page, 'model');
  await page.getByRole('button', { name: 'Draft reply' }).click();

  await page.getByTestId('reply-reveal').click();
  await expect(page.getByTestId('reply-reveal')).toBeHidden();
  await expect(page.getByRole('textbox', { name: 'Reply' })).toBeFocused();
  await expect(page.getByRole('textbox', { name: 'Reply' })).toHaveValue(TEXT);
});

test('a template draft appears whole, with no reveal', async ({ page }) => {
  await openCase(page, 'template');
  await page.getByRole('button', { name: 'Draft reply' }).click();

  await expect(page.getByText('Template draft')).toBeVisible();
  await expect(page.getByTestId('reply-reveal')).toHaveCount(0);
  await expect(page.getByRole('textbox', { name: 'Reply' })).toHaveValue(TEXT);
});
