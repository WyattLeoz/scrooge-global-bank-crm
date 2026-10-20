import { expect, test, type Page } from '@playwright/test';

// Synthetic OAuth and API responses exercise the real session/router boundary. The service's own
// credential-transition behaviour is covered by the backend tests; this only pins the recovery UI.

const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';

async function prepare(page: Page, options: { refused?: boolean } = {}) {
  let settled = false;
  const completions: Array<string | undefined> = [];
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
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill(
      settled
        ? {
            json: {
              id: AGENT,
              firstName: 'Ada',
              lastName: 'Lovelace',
              email: 'ada@example.test',
              role: 'AGENT',
              status: 'ACTIVE',
            },
          }
        : {
            status: 403,
            json: {
              type: 'about:blank',
              title: 'Forbidden',
              status: 403,
              detail: 'A credential transition is pending for this account.',
              code: 'credential-transition-active',
            },
          },
    ),
  );
  await page.route('**/api/v1/me/credential-transition-completions', (route) => {
    completions.push(route.request().headers().authorization);
    if (options.refused) return route.fulfill({ status: 500, json: { detail: 'The request could not be completed.' } });
    settled = true;
    return route.fulfill({ status: 204 });
  });
  await page.addInitScript(() => {
    sessionStorage.setItem(
      'crm.pkce.synthetic-state',
      JSON.stringify({ verifier: 'synthetic-verifier', returnTo: '/app/security', createdAt: Date.now() }),
    );
  });
  await page.goto('/sign-in/callback?code=synthetic-code&state=synthetic-state');
  return { completions };
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('a blocked sign-in offers the transition instead of a pending-account dead end', async ({ page }) => {
  await prepare(page);

  await expect(page).toHaveURL(/\/credential-transition$/);
  await expect(page.getByRole('heading', { name: 'Finish your password change', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Finish credential transition', exact: true })).toBeVisible();
  // The old dead end: treating the refusal as a pending account and refusing activation.
  await expect(page.getByText('Your account cannot be activated. Contact your administrator.')).toHaveCount(0);
});

test('finishing the transition settles the marker and returns to sign-in', async ({ page }) => {
  const { completions } = await prepare(page);

  await page.getByRole('button', { name: 'Finish credential transition', exact: true }).click();

  await expect(page).toHaveURL(/\/sign-in$/);
  await expect(page.getByText('Your session has ended. Sign in again to continue.')).toBeVisible();
  expect(completions).toEqual(['Bearer synthetic-agent-token']);
});

test('a refused completion keeps the page and offers a fresh sign-in', async ({ page }) => {
  const { completions } = await prepare(page, { refused: true });

  await page.getByRole('button', { name: 'Finish credential transition', exact: true }).click();

  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page).toHaveURL(/\/credential-transition$/);
  await expect(page.getByRole('button', { name: 'Sign in again first', exact: true })).toBeEnabled();
  expect(completions).toHaveLength(1);
});
