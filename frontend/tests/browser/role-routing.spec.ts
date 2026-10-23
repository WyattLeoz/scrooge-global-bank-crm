import { expect, test, type Page } from '@playwright/test';

const roleLabel = { ROOT_ADMIN: 'Root Admin', ADMIN: 'Admin', AGENT: 'Agent' } as const;

async function signedIn(page: Page, role: 'ROOT_ADMIN' | 'ADMIN' | 'AGENT') {
  let clientRequests = 0;
  let profileStatus = 200;
  let providerRequests = 0;
  let providerSessionActive = true;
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
      json: { access_token: 'synthetic-access-token', refresh_token: 'synthetic-refresh-token', expires_in: 3600 },
    }),
  );
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => {
    providerRequests += 1;
    const url = new URL(route.request().url());
    expect(url.searchParams.get('prompt')).toBe('none');
    const callback = new URL(url.searchParams.get('redirect_uri')!);
    callback.searchParams.set(
      providerSessionActive ? 'code' : 'error',
      providerSessionActive ? 'synthetic-restored-code' : 'login_required',
    );
    callback.searchParams.set('state', url.searchParams.get('state')!);
    return route.fulfill({ status: 302, headers: { location: callback.toString() } });
  });
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill(
      profileStatus === 200
        ? {
            json: { id: 'test-user', firstName: 'Test', lastName: 'User', email: 'test@example.test', role, status: 'ACTIVE' },
          }
        : { status: profileStatus, json: { code: 'SESSION_TERMINATED' } },
    ),
  );
  await page.route('**/api/v1/users**', (route) => route.fulfill({ json: { items: [], totalItems: 0, totalPages: 0 } }));
  await page.route('**/api/v1/clients**', (route) => {
    clientRequests += 1;
    return route.fulfill({ json: { items: [], page: { page: 0, size: 20, totalElements: 0, totalPages: 0 } } });
  });
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.role-routing',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=role-routing');
  // Every role lands on its own overview; the role line proves the authoritative profile was used.
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByText(`${roleLabel[role]} workspace · Singapore legal entity`, { exact: true })).toBeVisible();
  // The signed-in shell counts clients for its sidebar; later checks count only requests made after it.
  await expect.poll(() => clientRequests).toBeGreaterThan(0);
  const shellClientRequests = clientRequests;
  return {
    clientRequests: () => clientRequests - shellClientRequests,
    providerRequests: () => providerRequests,
    rejectProfile: () => {
      profileStatus = 401;
    },
    expireProviderSession: () => {
      providerSessionActive = false;
    },
  };
}

function navigateWithinApp(page: Page, path: string) {
  return page.evaluate((target) => {
    history.pushState(null, '', target);
    window.dispatchEvent(new PopStateEvent('popstate'));
  }, path);
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

for (const role of ['ROOT_ADMIN', 'ADMIN'] as const) {
  test(`${role} is kept out of Agent-only client creation within the app`, async ({ page }) => {
    const state = await signedIn(page, role);
    await navigateWithinApp(page, '/app/clients/new');
    await expect(page.getByRole('heading', { name: 'This area is not available to your role', exact: true })).toBeVisible();
    await expect(page.getByRole('textbox')).toHaveCount(0);
    expect(state.clientRequests()).toBe(0);
    expect(state.providerRequests()).toBe(0);
  });

  test(`${role} opening a Client URL restores the provider session and gets read-only oversight`, async ({ page }) => {
    const state = await signedIn(page, role);
    await page.goto('/app/clients');
    await expect(page).toHaveURL(/\/app\/clients$/);
    await expect(page.getByText('Read-only view of clients and accounts across agents in your legal entity.')).toBeVisible();
    await expect(page.getByText('No clients yet', { exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: 'New client' })).toHaveCount(0);
    expect(state.providerRequests()).toBe(1);
  });
}

test('Agent opening Team after a full navigation is told the area is not available', async ({ page }) => {
  const state = await signedIn(page, 'AGENT');
  await page.goto('/app/team');
  await expect(page.getByRole('heading', { name: 'This area is not available to your role', exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Team', exact: true })).toHaveCount(0);
  await expect(page.getByText('No staff yet', { exact: true })).toHaveCount(0);
  await page.getByRole('link', { name: 'Back to overview' }).click();
  await expect(page).toHaveURL(/\/app$/);
  expect(state.providerRequests()).toBe(1);
});

test('an expired backend session remains blocked after provider restoration', async ({ page }) => {
  const state = await signedIn(page, 'ROOT_ADMIN');
  state.rejectProfile();
  await page.goto('/app/clients');
  await expect(page.getByText('Sign-in could not be completed', { exact: true })).toBeVisible();
  await expect(page.getByRole('navigation')).toHaveCount(0);
  expect(state.clientRequests()).toBe(0);
  expect(await page.evaluate(() => sessionStorage.getItem('crm.resume-session'))).toBeNull();
});

test('an expired provider session shows app sign-in once without a login redirect loop', async ({ page }) => {
  const state = await signedIn(page, 'ROOT_ADMIN');
  state.expireProviderSession();
  await page.goto('/app/clients');
  await expect(page).toHaveURL(/\/sign-in$/);
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
  expect(state.providerRequests()).toBe(1);
  expect(state.clientRequests()).toBe(0);
  expect(await page.evaluate(() => sessionStorage.getItem('crm.resume-session'))).toBeNull();
});

test('a signed-in Root opening the sign-in route returns to the overview', async ({ page }) => {
  const state = await signedIn(page, 'ROOT_ADMIN');
  await navigateWithinApp(page, '/sign-in');
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByText('Root Admin workspace · Singapore legal entity', { exact: true })).toBeVisible();
  expect(state.providerRequests()).toBe(0);
});

test('the resume hint stores no tokens or role', async ({ page }) => {
  await signedIn(page, 'ROOT_ADMIN');
  const stored = await page.evaluate(() => JSON.stringify(sessionStorage));
  expect(stored).toContain('crm.resume-session');
  expect(stored).not.toContain('synthetic-access-token');
  expect(stored).not.toContain('synthetic-refresh-token');
  expect(stored).not.toContain('ROOT_ADMIN');
});

test('an anonymous visitor is sent to the app sign-in page without a provider redirect', async ({ page }) => {
  await page.goto('/app/clients');
  await expect(page).toHaveURL(/\/sign-in$/);
});
