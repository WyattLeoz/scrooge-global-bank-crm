import { expect, test, type Page } from '@playwright/test';

const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';

async function prepare(page: Page) {
  const changes: Array<Record<string, unknown>> = [];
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
      json: {
        id: AGENT,
        firstName: 'Ada',
        lastName: 'Lovelace',
        email: 'ada@example.test',
        role: 'AGENT',
        status: 'ACTIVE',
      },
    }),
  );
  await page.route('**/api/v1/me/password-changes', (route) => {
    changes.push(route.request().postDataJSON() as Record<string, unknown>);
    return route.fulfill({ status: 204 });
  });
  return { changes };
}

async function signIn(page: Page) {
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.security-agent',
      JSON.stringify({ verifier: 'synthetic-verifier', returnTo: '/app/security', createdAt: Date.now() }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=security-agent');
  await expect(page).toHaveURL(/\/app\/security$/);
}

async function openDialog(page: Page) {
  await page.getByRole('button', { name: 'Change password', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('a new password must be confirmed before anything is sent', async ({ page }) => {
  const { changes } = await prepare(page);
  await signIn(page);
  await openDialog(page);

  const dialog = page.getByRole('dialog');
  await page.getByLabel('New password', { exact: true }).fill('synthetic-password-1');
  await page.getByLabel('Confirm new password', { exact: true }).fill('synthetic-password-2');

  await expect(page.getByText('The passwords do not match.', { exact: true })).toBeVisible();
  await expect(dialog.getByRole('button', { name: 'Change password', exact: true })).toBeDisabled();

  await page.getByLabel('Confirm new password', { exact: true }).press('Enter');
  await expect(page.getByText('The passwords do not match.', { exact: true })).toBeVisible();
  expect(changes).toHaveLength(0);

  await page.getByLabel('Confirm new password', { exact: true }).fill('synthetic-password-1');
  await expect(page.getByText('The passwords do not match.', { exact: true })).toHaveCount(0);
  // Enter submits through the form, whose submit button lives in the dialog footer.
  await page.getByLabel('Confirm new password', { exact: true }).press('Enter');

  await expect(dialog).not.toBeVisible();
  await expect(page.getByText('Your password was changed', { exact: true })).toBeVisible();
  // The confirmation is a form check only: the service is told the new password, nothing else.
  expect(changes).toEqual([{ newPassword: 'synthetic-password-1' }]);
});

test('both password fields can be revealed and hidden again', async ({ page }) => {
  await prepare(page);
  await signIn(page);
  await openDialog(page);

  const newPassword = page.getByLabel('New password', { exact: true });
  const confirmPassword = page.getByLabel('Confirm new password', { exact: true });
  await expect(newPassword).toHaveAttribute('type', 'password');
  await expect(confirmPassword).toHaveAttribute('type', 'password');

  await page.getByRole('button', { name: 'Show New password', exact: true }).click();
  await expect(newPassword).toHaveAttribute('type', 'text');
  await expect(confirmPassword).toHaveAttribute('type', 'password');

  await page.getByRole('button', { name: 'Show Confirm new password', exact: true }).click();
  await expect(confirmPassword).toHaveAttribute('type', 'text');

  await page.getByRole('button', { name: 'Hide New password', exact: true }).click();
  await expect(newPassword).toHaveAttribute('type', 'password');
  await expect(confirmPassword).toHaveAttribute('type', 'text');
});

test('a provider rejection keeps the confirmation for a retry', async ({ page }) => {
  const { changes } = await prepare(page);
  await page.route('**/api/v1/me/password-changes', (route) => {
    changes.push(route.request().postDataJSON() as Record<string, unknown>);
    return route.fulfill({
      status: 400,
      json: {
        type: 'urn:crm:problem:validation-failed',
        title: 'Validation failed',
        status: 400,
        code: 'validation-error',
        detail: 'newPassword: must satisfy the password policy',
      },
    });
  });
  await signIn(page);
  await openDialog(page);

  await page.getByLabel('New password', { exact: true }).fill('synthetic-password-1');
  await page.getByLabel('Confirm new password', { exact: true }).fill('synthetic-password-1');
  await page.getByRole('dialog').getByRole('button', { name: 'Change password', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('newPassword: must satisfy the password policy');
  await expect(page.getByRole('dialog')).toBeVisible();
  await expect(page.getByLabel('Confirm new password', { exact: true })).toHaveValue('synthetic-password-1');
  expect(changes).toHaveLength(1);
});
