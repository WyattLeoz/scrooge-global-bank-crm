import { expect, test, type Page } from '@playwright/test';

const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';

/** A mutable profile so a saved name is visible to the reload the page performs. */
function server(mode: 'ok' | 'rejected') {
  const profile = {
    id: AGENT,
    firstName: 'Ada',
    lastName: 'Lovelace',
    email: 'ada@example.test',
    role: 'AGENT',
    status: 'ACTIVE',
  };
  const patches: Array<Record<string, unknown>> = [];
  return {
    profile,
    patches,
    patch(body: Record<string, unknown>) {
      patches.push(body);
      if (mode === 'rejected') {
        return {
          status: 400,
          json: {
            type: 'urn:crm:problem:validation-failed',
            title: 'Validation failed',
            status: 400,
            code: 'validation-error',
            detail: 'firstName: must not be blank',
          },
        };
      }
      profile.firstName = String(body.firstName);
      profile.lastName = String(body.lastName);
      return { status: 200, json: profile };
    },
  };
}

async function prepare(page: Page, mode: 'ok' | 'rejected' = 'ok') {
  const state = server(mode);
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
  await page.route('**/api/v1/me', (route) => {
    if (route.request().method() === 'PATCH') {
      const answer = state.patch(route.request().postDataJSON() as Record<string, unknown>);
      return route.fulfill({ status: answer.status, json: answer.json });
    }
    return route.fulfill({ json: state.profile });
  });
  return state;
}

async function signIn(page: Page) {
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.profile-agent',
        JSON.stringify({ verifier: 'synthetic-verifier', returnTo: path, createdAt: Date.now() }),
      ),
    '/app/profile',
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=profile-agent');
  await expect(page).toHaveURL(/\/app\/profile$/);
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('a blank name is refused in the form, naming the field, without a request', async ({ page }) => {
  const state = await prepare(page);
  await signIn(page);

  await page.getByLabel('First name', { exact: true }).fill('   ');
  await page.getByLabel('Last name', { exact: true }).fill('');
  await page.getByRole('button', { name: 'Save name', exact: true }).click();

  await expect(page.getByText('First name is required.', { exact: true })).toBeVisible();
  await expect(page.getByText('Last name is required.', { exact: true })).toBeVisible();
  await expect(page.getByLabel('First name', { exact: true })).toBeFocused();
  expect(state.patches).toHaveLength(0);
});

test('correcting the name clears the message and saves once', async ({ page }) => {
  const state = await prepare(page);
  await signIn(page);

  await page.getByLabel('First name', { exact: true }).fill('');
  await page.getByRole('button', { name: 'Save name', exact: true }).click();
  await expect(page.getByText('First name is required.', { exact: true })).toBeVisible();

  await page.getByLabel('First name', { exact: true }).fill('Grace');
  await expect(page.getByText('First name is required.', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Save name', exact: true }).click();

  await expect(page.getByText('Your name was updated.')).toBeVisible();
  expect(state.patches).toEqual([{ firstName: 'Grace', lastName: 'Lovelace' }]);
});

test('a service rejection reports the field it named, not the transport wording', async ({ page }) => {
  await prepare(page, 'rejected');
  await signIn(page);

  await page.getByLabel('First name', { exact: true }).fill('Grace');
  await page.getByRole('button', { name: 'Save name', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('firstName: must not be blank');
  await expect(page.getByText('invalid: request')).toHaveCount(0);
  await expect(page.getByText('Request not accepted', { exact: true })).toBeVisible();
});
