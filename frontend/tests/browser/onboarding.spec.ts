import { expect, test, type Page } from '@playwright/test';

// Synthetic OAuth and API responses exercise the real session/router boundary.
// Backend/provider acceptance is verified separately; these tests never use real credentials.
async function signIn(
  page: Page,
  options: { status?: number; code?: string; role?: 'AGENT' | 'ROOT_ADMIN'; wait?: Promise<void>; profileStatus?: string } = {},
) {
  let completed = false;
  let completionCalls = 0;
  let completionStatus = options.status ?? 200;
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
      json: { access_token: 'synthetic-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill(
      completed
        ? {
            json: {
              id: 'test-user',
              firstName: 'Test',
              lastName: 'User',
              email: 'user@example.test',
              role: options.role ?? 'AGENT',
              status: options.profileStatus ?? 'ACTIVE',
            },
          }
        : { status: 403, json: { detail: 'The caller is not permitted to use this resource.' } },
    ),
  );
  await page.route('**/api/v1/me/onboarding-completions', async (route) => {
    completionCalls += 1;
    await options.wait;
    completed = completionStatus === 200;
    await route.fulfill({ status: completionStatus, json: completed ? {} : { code: options.code ?? 'NOT_PERMITTED' } });
  });
  await page.route('**/api/v1/clients**', (route) =>
    route.fulfill({ json: { items: [], page: { page: 0, size: 20, totalElements: 0, totalPages: 0 } } }),
  );
  // The Agent's reminders sit under /clients too; added later, so this route wins over the client list above.
  await page.route('**/api/v1/clients/reminders**', (route) => route.fulfill({ json: { notes: [], states: [] } }));
  await page.route('**/api/v1/users**', (route) => route.fulfill({ json: { items: [], totalItems: 0, totalPages: 0 } }));
  await page.addInitScript(() => {
    sessionStorage.setItem(
      'crm.pkce.synthetic-state',
      JSON.stringify({ verifier: 'synthetic-verifier', returnTo: '/app', createdAt: Date.now() }),
    );
  });
  await page.goto('/sign-in/callback?code=synthetic-code&state=synthetic-state');
  return {
    calls: () => completionCalls,
    respondWith: (status: number) => {
      completionStatus = status;
    },
  };
}

test.afterEach(async ({ page }) => {
  expect(await page.pageErrors()).toEqual([]);
});

// Every role lands on the overview; the role line proves the authoritative profile was loaded.
async function expectOverview(page: Page, role: 'Agent' | 'Root Admin') {
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByText(`${role} workspace · Singapore legal entity`, { exact: true })).toBeVisible();
}

test('completed setup automatically activates and opens the Agent workspace', async ({ page }) => {
  const { calls } = await signIn(page);
  await expectOverview(page, 'Agent');
  expect(calls()).toBe(1);
});

test('Root Admin opens the Root Admin overview after backend activation and authoritative profile loading', async ({ page }) => {
  const { calls } = await signIn(page, { role: 'ROOT_ADMIN' });
  await expectOverview(page, 'Root Admin');
  expect(calls()).toBe(1);
});

test('a pending check shows neutral progress without asking for authenticator setup', async ({ page }) => {
  let release = () => {};
  const wait = new Promise<void>((resolve) => {
    release = resolve;
  });
  const { calls } = await signIn(page, { wait });
  await expect(page.getByRole('status')).toHaveText('Checking your account…');
  await expect(page.getByRole('button', { name: /setup|again/i })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeDisabled();
  expect(calls()).toBe(1);
  release();
  await expectOverview(page, 'Agent');
  expect(calls()).toBe(1);
});

test('disabled or unknown account remains blocked without being offered authenticator recovery', async ({ page }) => {
  await signIn(page, { status: 403 });
  await expect(page.getByRole('alert')).toHaveText('Your account cannot be activated. Contact your administrator.');
  await expect(page.getByRole('button', { name: /setup|again/i })).toHaveCount(0);
  await page.evaluate(() => {
    history.pushState(null, '', '/app/team');
    window.dispatchEvent(new PopStateEvent('popstate'));
  });
  await expect(page).toHaveURL(/\/onboarding$/);
  await expect(page.getByRole('navigation')).toHaveCount(0);
});

test('only confirmed incomplete setup offers a fresh provider sign-in with PKCE', async ({ page }) => {
  const { calls } = await signIn(page, { status: 409, code: 'ONBOARDING_INCOMPLETE' });
  await expect(page.getByRole('alert')).toContainText('Your account setup is not complete yet.');
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => route.fulfill({ body: 'Provider setup' }));
  const request = page.waitForRequest('https://provider.example.test/oauth2/authorize**');
  await page.getByRole('button', { name: 'Continue account setup' }).click();
  const url = new URL((await request).url());
  expect(url.searchParams.get('prompt')).toBe('login');
  expect(url.searchParams.get('code_challenge_method')).toBe('S256');
  expect(calls()).toBe(1);
});

test('an outage can be retried without repeating authenticator setup', async ({ page }) => {
  const { calls, respondWith } = await signIn(page, { status: 503, code: 'IDENTITY_PROVIDER_UNAVAILABLE' });
  await expect(page.getByRole('alert')).toHaveText('We could not check your account right now. Please try again.');
  await expect(page.getByRole('button', { name: 'Continue account setup' })).toHaveCount(0);
  respondWith(200);
  await page.getByRole('button', { name: 'Try again' }).click();
  await expectOverview(page, 'Agent');
  expect(calls()).toBe(2);
});

test('an unrelated conflict never claims authenticator setup is incomplete', async ({ page }) => {
  await signIn(page, { status: 409, code: 'OTHER_CONFLICT' });
  await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Continue account setup' })).toHaveCount(0);
});

test('a successful completion without an active authoritative profile grants no access', async ({ page }) => {
  await signIn(page, { profileStatus: 'PENDING' });
  await expect(page.getByRole('alert')).toHaveText('Your account cannot be activated. Contact your administrator.');
  await expect(page).toHaveURL(/\/onboarding$/);
  await expect(page.getByRole('navigation')).toHaveCount(0);
});

test('client documents show live-service check outcomes and evidence', async ({ page }) => {
  await signIn(page);
  await expectOverview(page, 'Agent');
  await page.route('**/api/v1/clients/client-checks', (route) =>
    route.fulfill({
      json: {
        clientId: 'client-checks',
        owningAgentId: 'test-user',
        legalEntityId: 'SG',
        firstName: 'Monica',
        lastName: 'Yahu',
        dateOfBirth: '1994-08-23',
        gender: 'Female',
        email: 'monica@example.test',
        phoneNumber: '+6582345678',
        address: '412 Bedok North Ave 2',
        city: 'Singapore',
        state: 'Singapore',
        country: 'Singapore',
        postalCode: '460412',
        verificationStatus: 'MANUAL_REVIEW_REQUIRED',
        lifecycle: 'INACTIVE',
        createdAt: '2026-11-05T08:25:07Z',
        updatedAt: '2026-11-05T08:25:07Z',
      },
    }),
  );
  await page.route('**/api/v1/clients/client-checks/documents', (route) =>
    route.fulfill({
      json: [
        {
          id: 'identity-checks',
          clientId: 'client-checks',
          documentType: 'ID_DOCUMENT',
          filename: 'identity-card.pdf',
          mimeType: 'application/pdf',
          sizeBytes: 2048,
          status: 'READ',
          uploadedAt: '2026-11-05T08:25:07Z',
          checkResultsJson: JSON.stringify({
            autoApproved: false,
            summary: 'Verification requires manual review',
            checks: [
              { rule: 'name', label: 'Name Match', outcome: 'PASS', evidence: 'Document name matches client name: Monica Yahu' },
              { rule: 'dob', label: 'Date of Birth', outcome: 'FAIL', evidence: 'Document date of birth does not match client' },
              { rule: 'nric', label: 'NRIC/FIN Match', outcome: 'UNKNOWN', evidence: 'No NRIC/FIN was read from the identity document' },
            ],
          }),
        },
      ],
    }),
  );
  await page.evaluate(() => {
    history.pushState(null, '', '/app/clients/client-checks?tab=documents');
    window.dispatchEvent(new PopStateEvent('popstate'));
  });
  await page.getByRole('tab', { name: /Documents/ }).click();
  await expect(page.getByText('Automated verification checks', { exact: true })).toBeVisible();
  for (const [label, outcome, evidence] of [
    ['Name Match', 'Pass', 'Document name matches client name: Monica Yahu'],
    ['Date of Birth', 'Fail', 'Document date of birth does not match client'],
    ['NRIC/FIN Match', 'Unknown', 'No NRIC/FIN was read from the identity document'],
  ]) {
    const row = page.getByText(label, { exact: true }).locator('../..');
    await expect(row).toContainText(evidence);
    await expect(row.getByText(outcome, { exact: true })).toBeVisible();
  }
});
