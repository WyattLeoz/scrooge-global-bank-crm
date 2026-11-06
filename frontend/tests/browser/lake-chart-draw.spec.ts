import { expect, test, type Page } from '@playwright/test';

// Focused answer-chart coverage with stubbed sign-in and lake API responses, not authenticated acceptance evidence.
const ADMIN = '7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f';
const QUESTION = 'How many cases are open in each category right now?';

const answer = {
  id: 'answer-1',
  question: QUESTION,
  answer: 'There are 676 open cases: 450 transaction disputes, 114 personal details changes and 112 general enquiries.',
  queries: [
    {
      sql: 'SELECT category, COUNT(*) AS open_cases FROM cases GROUP BY category',
      columns: ['category', 'open_cases'],
      rows: [
        ['GENERAL_ENQUIRY', 112],
        ['PERSONAL_DETAILS_CHANGE', 114],
        ['TRANSACTION_DISPUTE', 450],
      ],
      error: null,
      chart: { type: 'bar', x: 'category', y: ['open_cases'], title: 'Open cases by category' },
    },
  ],
  followUps: [],
  flags: [],
  dataAsOf: '2026-11-05T07:30:00Z',
  model: 'test-model',
  cached: false,
};

async function openLake(page: Page) {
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
      json: { access_token: 'synthetic-admin-token', refresh_token: 'synthetic-refresh-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: { id: ADMIN, firstName: 'Ada', lastName: 'Lovelace', email: 'ada@example.test', role: 'ADMIN', status: 'ACTIVE' },
    }),
  );
  await page.route('**/api/v1/lake/popular', (route) => route.fulfill({ json: { questions: [] } }));
  await page.route('**/api/v1/lake/ask', (route) => route.fulfill({ json: answer }));

  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.case-agent',
      JSON.stringify({ verifier: 'synthetic-verifier', returnTo: '/app/lake', createdAt: Date.now() }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=case-agent');
  await expect(page).toHaveURL(/\/app\/lake$/);
}

/** The height of each bar as drawn right now. */
const barHeights = (page: Page) =>
  page.locator('.recharts-bar-rectangle path').evaluateAll((paths) => paths.map((p) => p.getBoundingClientRect().height));

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('the bars grow in after the answer is written, then stay at their full height', async ({ page }) => {
  await openLake(page);
  await page.getByRole('button', { name: QUESTION }).click();
  await expect(page.getByRole('img', { name: /Bar chart of open_cases by category/ })).toBeAttached();

  // Still mid-sentence: the bars wait for the answer's words, then grow.
  await expect.poll(async () => (await barHeights(page)).length).toBe(3);
  const early = await barHeights(page);
  await page.waitForTimeout(3000);
  const full = await barHeights(page);
  expect(full[2]).toBeGreaterThan(early[2]);
  expect(full[2]).toBeGreaterThan(full[0] * 3);
  await page.waitForTimeout(300);
  expect(await barHeights(page)).toEqual(full);
});

test('with reduced motion the bars are drawn at their full height straight away', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await openLake(page);
  await page.getByRole('button', { name: QUESTION }).click();

  await expect.poll(async () => (await barHeights(page)).length).toBe(3);
  const first = await barHeights(page);
  expect(first[2]).toBeGreaterThan(first[0] * 3);
  await page.waitForTimeout(1500);
  expect(await barHeights(page)).toEqual(first);
});
