import { expect, test, type Page } from '@playwright/test';

const REFERENCE = '7d450dbf-b8d5-47bd-a723-24a54e8a9aaa';
const CONFIRMATION = 'I have verified this person’s identity and authorize authenticator recovery.';

async function openRecovery(page: Page) {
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
  await page.route('**/api/v1/users/test-agent', (route) =>
    route.fulfill({
      json: {
        id: 'test-agent',
        firstName: 'Agent',
        lastName: 'One',
        email: 'agent@example.test',
        role: 'AGENT',
        status: 'ACTIVE',
      },
    }),
  );
  // The Root's team-member page also reads the promotion transition; the browser suite must never
  // reach a real backend, which would reject the synthetic bearer and end the session.
  await page.route('**/api/v1/users/test-agent/promotion-transitions/current', (route) =>
    route.fulfill({ json: { targetRole: 'AGENT', transition: null } }),
  );
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.mfa-admin',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app/team/test-agent',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=mfa-admin');
  await page.getByRole('button', { name: 'Recover', exact: true }).click();
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

// FIXME (app bug): the routed team-member page (UserDetailPage) asks for a typed "Verification reference" and sends
// { verificationReference }, but the user-management contract (MfaRecoveryRequest) accepts only
// { identityVerified: true } with additionalProperties: false, so the real service would reject it.
test.fixme('administrator confirms verification and receives the generated reference without typing one', async ({ page }) => {
  const bodies: unknown[] = [];
  await page.route('**/api/v1/users/test-agent/mfa-recoveries', (route) => {
    bodies.push(route.request().postDataJSON());
    return route.fulfill({ status: 202, json: { commandId: REFERENCE, status: 'ACCEPTED', recoveryReference: REFERENCE } });
  });
  await openRecovery(page);
  await expect(page.getByRole('textbox', { name: 'Verification reference' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Start recovery', exact: true })).toBeDisabled();
  expect(bodies).toHaveLength(0);
  await page.getByRole('checkbox', { name: CONFIRMATION, exact: true }).check();
  await page.getByRole('button', { name: 'Start recovery', exact: true }).click();
  expect(bodies).toEqual([{ identityVerified: true }]);
  await expect(page.getByRole('heading', { name: 'MFA recovery queued', exact: true })).toBeVisible();
  await expect(page.getByText(REFERENCE, { exact: true })).toBeVisible();
  await expect(page.getByText('Save this reference to track the recovery in the audit log. It is not a sign-in code.')).toBeVisible();
  await page.getByRole('button', { name: 'Done', exact: true }).click();
  await page.getByRole('button', { name: 'Recover', exact: true }).click();
  await expect(page.getByRole('checkbox', { name: CONFIRMATION, exact: true })).not.toBeChecked();
});

// Same request-body defect as above: the routed page cannot send { identityVerified: true }.
test.fixme('retry after an uncertain response keeps the same idempotency key', async ({ page }) => {
  const keys: (string | undefined)[] = [];
  await page.route('**/api/v1/users/test-agent/mfa-recoveries', (route) => {
    keys.push(route.request().headers()['idempotency-key']);
    return route.fulfill(
      keys.length === 1
        ? { status: 503, json: { code: 'DEPENDENCY_UNAVAILABLE' } }
        : { status: 202, json: { commandId: REFERENCE, status: 'ACCEPTED', recoveryReference: REFERENCE } },
    );
  });
  await openRecovery(page);
  await page.getByRole('checkbox', { name: CONFIRMATION, exact: true }).check();
  await page.getByRole('button', { name: 'Start recovery', exact: true }).click();
  await expect(page.getByText('Dependent service unavailable', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Start recovery', exact: true }).click();
  await expect(page.getByText(REFERENCE, { exact: true })).toBeVisible();
  expect(keys).toHaveLength(2);
  expect(keys[0]).toBeTruthy();
  expect(keys[1]).toBe(keys[0]);
});

async function signInAgent(page: Page, pending = true, denialStatus = 403) {
  let recoveryRequired = pending;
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
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: recoveryRequired } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill(
      recoveryRequired
        ? { status: denialStatus, json: {} }
        : {
            json: {
              id: 'agent',
              firstName: 'Agent',
              lastName: 'One',
              email: 'agent@example.test',
              role: 'AGENT',
              status: 'ACTIVE',
            },
          },
    ),
  );
  await page.route('**/api/v1/clients**', (route) =>
    route.fulfill({
      json: {
        items: [],
        page: { page: 0, size: 20, totalElements: 0, totalPages: 0 },
      },
    }),
  );
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.mfa-agent',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=mfa-agent');
  return {
    requireRecovery: () => {
      recoveryRequired = true;
    },
  };
}

test('a recovering Agent automatically completes verified recovery without repeating setup', async ({ page }) => {
  let completions = 0;
  let release: () => void = () => {};
  const wait = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route('**/api/v1/me/mfa-recovery-completions', async (route) => {
    completions += 1;
    await wait;
    return route.fulfill({ status: 204, body: '' });
  });
  await signInAgent(page);
  await expect(page.getByRole('heading', { name: 'Confirming your authenticator', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Set up authenticator', exact: true })).toHaveCount(0);
  release();
  await expect(page).toHaveURL(/\/sign-in$/);
  await expect(page.getByText('Authenticator recovery completed. Sign in with your new authenticator.')).toBeVisible();
  expect(completions).toBe(1);
});

for (const denialStatus of [401, 403]) {
  test(`an already signed-in Agent is moved to recovery after a ${denialStatus} denial`, async ({ page }) => {
    await page.route('**/api/v1/me/mfa-recovery-completions', (route) =>
      route.fulfill({
        status: 409,
        json: { code: 'MFA_RECOVERY_REAUTHENTICATION_REQUIRED' },
      }),
    );
    const state = await signInAgent(page, false, denialStatus);
    await expect(page).toHaveURL(/\/app$/);
    await expect(page.getByText('Agent workspace · Singapore legal entity', { exact: true })).toBeVisible();
    state.requireRecovery();
    await expect(page.getByRole('heading', { name: 'Sign in to continue recovery', exact: true })).toBeVisible({ timeout: 12_000 });
    await expect(page).toHaveURL(/\/mfa-recovery$/);
  });
}

test('an old sign-in is asked to authenticate freshly rather than assume setup is missing', async ({ page }) => {
  await page.route('**/api/v1/me/mfa-recovery-completions', (route) =>
    route.fulfill({ status: 409, json: { code: 'MFA_RECOVERY_REAUTHENTICATION_REQUIRED' } }),
  );
  await signInAgent(page);
  await expect(page).toHaveURL(/\/mfa-recovery$/);
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => route.fulfill({ body: 'Provider setup' }));
  const request = page.waitForRequest('https://provider.example.test/oauth2/authorize**');
  await page.getByRole('button', { name: 'Continue to sign in', exact: true }).click();
  const authorize = new URL((await request).url());
  expect(authorize.searchParams.get('prompt')).toBe('login');
});

test('unverified recovery stays blocked with actionable setup guidance', async ({ page }) => {
  await page.route('**/api/v1/me/mfa-recovery-completions', (route) =>
    route.fulfill({
      status: 409,
      json: { code: 'MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED' },
    }),
  );
  await signInAgent(page);
  await expect(page.getByRole('heading', { name: 'Authenticator setup could not be confirmed', exact: true })).toBeVisible();
  await expect(page).toHaveURL(/\/mfa-recovery$/);
  await expect(page.getByRole('button', { name: 'Continue authenticator setup', exact: true })).toBeEnabled();
});

test('a pending provider reset asks the Agent to wait without repeating authenticator setup', async ({ page }) => {
  await page.route('**/api/v1/me/mfa-recovery-completions', (route) =>
    route.fulfill({ status: 409, json: { code: 'MFA_RECOVERY_RESET_PENDING' } }),
  );
  await signInAgent(page);
  await expect(page.getByRole('heading', { name: 'Recovery is being prepared', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: /authenticator setup/ })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Check again', exact: true })).toBeEnabled();
});

test('a provider outage offers retry and does not claim the authenticator needs setup', async ({ page }) => {
  let checks = 0;
  await page.route('**/api/v1/me/mfa-recovery-completions', (route) => {
    checks += 1;
    return route.fulfill(checks === 1 ? { status: 503, json: { code: 'IDENTITY_PROVIDER_UNAVAILABLE' } } : { status: 204, body: '' });
  });
  await signInAgent(page);
  await expect(page.getByRole('heading', { name: 'Recovery could not be confirmed', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: /authenticator setup/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Check again', exact: true }).click();
  await expect(page).toHaveURL(/\/sign-in$/);
  expect(checks).toBe(2);
});
