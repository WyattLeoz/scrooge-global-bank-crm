import { expect, test, type Page } from '@playwright/test';

const REQUEST = '8f998918-b3a8-4aab-af4f-e66910f5652a';
const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';

async function prepare(page: Page, options: { pending?: boolean; expiresAt?: string } = {}) {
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
      json: { access_token: 'synthetic-agent-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: {
        id: AGENT,
        firstName: 'Agent',
        lastName: 'One',
        email: 'old@example.test',
        role: 'AGENT',
        status: 'ACTIVE',
      },
    }),
  );
  await page.route('**/api/v1/me/email-change-request', (route) =>
    route.fulfill({
      json: {
        request:
          options.pending === false
            ? null
            : {
                requestId: REQUEST,
                status: 'PENDING',
                proposedEmail: 'new@example.test',
                expiresAt: options.expiresAt ?? '2099-10-17T00:00:00Z',
              },
      },
    }),
  );
}

async function signIn(page: Page, returnTo = '/email-change') {
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.email-agent',
        JSON.stringify({
          verifier: 'synthetic-verifier',
          returnTo: path,
          createdAt: Date.now(),
        }),
      ),
    returnTo,
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=email-agent');
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('the Agent verifies their own pending email without entering request or user IDs', async ({ page }) => {
  await prepare(page);
  const submissions: { body: unknown; authorization: string | undefined }[] = [];
  await page.route(`**/api/v1/users/${AGENT}/email-change-requests/${REQUEST}/verifications`, (route) => {
    submissions.push({ body: route.request().postDataJSON(), authorization: route.request().headers().authorization });
    return route.fulfill({ status: 202, json: { requestId: REQUEST, status: 'APPLYING', expiresAt: '2099-10-17T00:00:00Z' } });
  });
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Confirm your new email', exact: true })).toBeVisible();
  await expect(page.getByText('new@example.test', { exact: true })).toBeVisible();
  await page.getByLabel('Verification code', { exact: true }).fill('12345678');
  await page.getByRole('button', { name: 'Verify new email', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Email change submitted', exact: true })).toBeVisible();
  expect(submissions).toEqual([{ body: { code: '12345678' }, authorization: 'Bearer synthetic-agent-token' }]);
  expect(await page.evaluate(() => sessionStorage.getItem('crm.resume-session'))).toBeNull();
});

for (const code of ['VERIFICATION_CODE_INVALID', 'VERIFICATION_EXPIRED', 'VERIFICATION_ATTEMPTS_EXHAUSTED']) {
  test(`the Agent receives actionable guidance for ${code}`, async ({ page }) => {
    await prepare(page);
    await page.route(`**/api/v1/users/${AGENT}/email-change-requests/${REQUEST}/verifications`, (route) =>
      route.fulfill({ status: 409, json: { code } }),
    );
    await signIn(page);
    await page.getByLabel('Verification code', { exact: true }).fill('87654321');
    await page.getByRole('button', { name: 'Verify new email', exact: true }).click();
    if (code === 'VERIFICATION_CODE_INVALID') {
      await expect(page.getByRole('alert')).toContainText('That verification code is incorrect.');
      await expect(page.getByLabel('Verification code', { exact: true })).toHaveValue('87654321');
    } else {
      await expect(page.getByText('This code can no longer be used. Ask your administrator to send a new code.')).toBeVisible();
      await expect(page.getByRole('button', { name: 'Verify new email', exact: true })).toHaveCount(0);
    }
  });
}

test('an account without a pending request cannot enter another account’s request', async ({ page }) => {
  await prepare(page, { pending: false });
  await signIn(page);
  await expect(
    page.getByText('There is no pending email change for your account. Ask your administrator to request one if needed.'),
  ).toBeVisible();
  await expect(page.getByRole('textbox')).toHaveCount(0);
});

test('expired requests require a new code instead of accepting an unusable one', async ({ page }) => {
  await prepare(page, { expiresAt: '2000-01-01T00:00:00Z' });
  await signIn(page);
  await expect(page.getByText('This code can no longer be used. Ask your administrator to send a new code.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Verify new email', exact: true })).toHaveCount(0);
});

// FIXME (app bug): My profile no longer links to /email-change (nothing does); it asks the Agent to type the
// Request ID instead, which the pending-request page (GET /me/email-change-request) exists to avoid.
test.fixme('My profile links the Agent to their own email confirmation', async ({ page }) => {
  await prepare(page);
  await signIn(page, '/app/profile');
  await page.getByRole('link', { name: 'Confirm new email', exact: true }).click();
  await expect(page).toHaveURL(/\/email-change$/);
  await expect(page.getByLabel('Verification code', { exact: true })).toBeVisible();
});

test('an anonymous recipient must sign in before their pending request is loaded', async ({ page }) => {
  await prepare(page);
  let reads = 0;
  await page.route('**/api/v1/me/email-change-request', (route) => {
    reads += 1;
    return route.fulfill({ json: { request: null } });
  });
  await page.goto('/email-change');
  await expect(page).toHaveURL(/\/sign-in$/);
  expect(reads).toBe(0);
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => route.fulfill({ body: 'Provider sign-in' }));
  await page.getByRole('button', { name: 'Continue to sign in', exact: true }).click();
  await expect(page).toHaveURL(/^https:\/\/provider\.example\.test\/oauth2\/authorize/);
  await page.goto('/sign-in');
  const transaction = await page.evaluate(() => {
    const key = Object.keys(sessionStorage).find((value) => value.startsWith('crm.pkce.'));
    return key ? JSON.parse(sessionStorage.getItem(key)!) : null;
  });
  expect(transaction.returnTo).toBe('/email-change');
});

/** Root opens the Agent's team record with an email-change endpoint that fails once, then accepts. */
async function requestAsRoot(page: Page) {
  await prepare(page);
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: {
        id: 'root',
        firstName: 'Root',
        lastName: 'Admin',
        email: 'root@example.test',
        role: 'ROOT_ADMIN',
        status: 'ACTIVE',
      },
    }),
  );
  await page.route(`**/api/v1/users/${AGENT}`, (route) =>
    route.fulfill({
      json: {
        id: AGENT,
        firstName: 'Agent',
        lastName: 'One',
        email: 'old@example.test',
        role: 'AGENT',
        status: 'ACTIVE',
      },
    }),
  );
  const keys: (string | undefined)[] = [];
  // The Root's team-member page also reads the promotion transition; the browser suite must never
  // reach a real backend, which would reject the synthetic bearer and end the session.
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/current`, (route) =>
    route.fulfill({ json: { targetRole: 'AGENT', transition: null } }),
  );
  await page.route(`**/api/v1/users/${AGENT}/email-change-requests`, (route) => {
    keys.push(route.request().headers()['idempotency-key']);
    return route.fulfill(
      keys.length === 1
        ? {
            status: 503,
            json: {
              code: 'VERIFICATION_SERVICE_UNAVAILABLE',
              detail: 'Email verification is unavailable. Contact your administrator to check the verification service before retrying.',
            },
          }
        : { status: 202, json: { requestId: REQUEST, status: 'PENDING', expiresAt: '2099-10-17T00:00:00Z' } },
    );
  });
  await signIn(page, `/app/team/${AGENT}`);
  await page.getByRole('button', { name: 'Start', exact: true }).first().click();
  await page.getByLabel('New email', { exact: true }).fill('new@example.test');
  await page.getByRole('button', { name: 'Send verification code', exact: true }).click();
  await expect(page.getByText('Email verification unavailable', { exact: true })).toBeVisible();
  await expect(page.getByLabel('New email', { exact: true })).toHaveValue('new@example.test');
  await page.getByRole('button', { name: 'Retry: Send verification code', exact: true }).click();
  await expect(page.getByText('Verification code sent to the new address.')).toBeVisible();
  return keys;
}

test('Root requests the change and leaves confirmation to the Agent without entering their code', async ({ page }) => {
  const keys = await requestAsRoot(page);
  expect(keys).toHaveLength(2);
  expect(keys[0]).toBeTruthy();
  expect(keys[1]).toBe(keys[0]);
  await expect(page.getByLabel('Verification code', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Enter code', exact: true })).toHaveCount(0);
  await expect(page.getByText(/Agent must confirm the code from My Profile before/)).toBeVisible();
});

// FIXME (app bug): after the request the routed team page shows only the Request ID and points the Agent at
// My profile; it no longer gives Root the /email-change completion link to share.
test.fixme('Root is given the completion page to share with the Agent', async ({ page }) => {
  await requestAsRoot(page);
  await expect(page.getByRole('heading', { name: 'Email change requested', exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: /\/email-change$/ })).toHaveAttribute('href', '/email-change');
  await expect(page.getByText('The account owner must confirm the new address while signed in to their own account.')).toBeVisible();
});
