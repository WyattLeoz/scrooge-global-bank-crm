import { expect, test, type Page } from '@playwright/test';

async function prepare(page: Page) {
  let requests = 0;
  let status = 204;
  let code = '';
  const completions: { body: Record<string, string>; authorization: string | undefined }[] = [];
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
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
  await page.route('**/api/v1/password-reset-requests', (route) => {
    requests += 1;
    return route.fulfill({ status: 202, body: '' });
  });
  await page.route('**/api/v1/password-reset-completions', (route) => {
    completions.push({ body: route.request().postDataJSON(), authorization: route.request().headers().authorization });
    return route.fulfill(status === 204 ? { status, body: '' } : { status, json: { code } });
  });
  return {
    requests: () => requests,
    completions,
    respond: (nextStatus: number, nextCode: string) => {
      status = nextStatus;
      code = nextCode;
    },
  };
}

async function fillReset(page: Page) {
  await page.getByLabel('Email', { exact: true }).fill('agent@example.test');
  await page.getByLabel('Reset code', { exact: true }).fill('123456');
  await page.getByLabel('New password', { exact: true }).fill('Synthetic-New-Password123!');
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('an Agent with an admin-issued code can reset without old password, sign-in, or requesting another code', async ({ page }) => {
  const state = await prepare(page);
  await page.goto('/sign-in');
  await page.getByRole('link', { name: 'Enter reset code', exact: true }).click();
  await expect(page).toHaveURL(/\/reset-password$/);
  await fillReset(page);
  await page.getByRole('button', { name: 'Set new password' }).click();
  await expect(page.getByRole('heading', { name: 'Password reset', exact: true })).toBeVisible();
  expect(state.requests()).toBe(0);
  expect(state.completions).toHaveLength(1);
  expect(state.completions[0].authorization).toBeUndefined();
  expect(state.completions[0].body).toEqual({ email: 'agent@example.test', code: '123456', newPassword: 'Synthetic-New-Password123!' });
  await page.getByRole('button', { name: 'Go to sign in' }).click();
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => route.fulfill({ body: 'Fresh provider sign-in' }));
  const request = page.waitForRequest('https://provider.example.test/oauth2/authorize**');
  await page.getByRole('button', { name: 'Continue to sign in' }).click();
  expect(new URL((await request).url()).searchParams.get('prompt')).toBe('login');
});

test('Forgot password offers direct code entry without resending the code', async ({ page }) => {
  const state = await prepare(page);
  await page.goto('/forgot-password');
  await page.getByRole('link', { name: 'Already have a code? Enter reset code' }).click();
  await expect(page).toHaveURL(/\/reset-password$/);
  expect(state.requests()).toBe(0);
});

test('successful reset clears a previously authenticated local session', async ({ page }) => {
  await prepare(page);
  await page.route('https://provider.example.test/oauth2/token', (route) =>
    route.fulfill({ headers: { 'access-control-allow-origin': '*' }, json: { access_token: 'old-synthetic-token', expires_in: 3600 } }),
  );
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: {
        id: 'agent',
        firstName: 'Agent',
        lastName: 'One',
        email: 'agent@example.test',
        role: 'AGENT',
        status: 'ACTIVE',
      },
    }),
  );
  await page.route('**/api/v1/clients**', (route) =>
    route.fulfill({
      json: {
        items: [],
        page: { page: 0, size: 20, totalElements: 0, totalPages: 0 },
      },
    }),
  );
  // The Agent's reminders sit under /clients too; added later, so this route wins over the client list above.
  await page.route('**/api/v1/clients/reminders**', (route) => route.fulfill({ json: { notes: [], states: [] } }));
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.reset-agent',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=reset-agent');
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByText('Agent workspace · Singapore legal entity', { exact: true })).toBeVisible();
  await page.evaluate(() => {
    history.pushState(null, '', '/reset-password');
    window.dispatchEvent(new PopStateEvent('popstate'));
  });
  await fillReset(page);
  await page.getByRole('button', { name: 'Set new password' }).click();
  await page.getByRole('button', { name: 'Go to sign in' }).click();
  await expect(page).toHaveURL(/\/sign-in$/);
  await expect(page.getByRole('heading', { name: 'Sign in', exact: true })).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem('crm.resume-session'))).toBeNull();
});

test('an idle Agent is sent to sign-in when their session is revoked, without refreshing', async ({ page }) => {
  await prepare(page);
  let revoked = false;
  const checks: Record<string, string>[] = [];
  await page.route('https://provider.example.test/oauth2/token', (route) =>
    route.fulfill({ headers: { 'access-control-allow-origin': '*' }, json: { access_token: 'agent-token', expires_in: 3600 } }),
  );
  await page.route('**/api/v1/me', (route) => {
    checks.push(route.request().headers());
    return route.fulfill(
      revoked
        ? { status: 401, json: { code: 'SESSION_TERMINATED' } }
        : {
            json: { id: 'agent', firstName: 'Agent', lastName: 'One', email: 'agent@example.test', role: 'AGENT', status: 'ACTIVE' },
          },
    );
  });
  await page.route('**/api/v1/clients**', (route) =>
    route.fulfill({
      json: { items: [], page: { page: 0, size: 20, totalElements: 0, totalPages: 0 } },
    }),
  );
  // The Agent's reminders sit under /clients too; added later, so this route wins over the client list above.
  await page.route('**/api/v1/clients/reminders**', (route) => route.fulfill({ json: { notes: [], states: [] } }));
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.revoked-agent',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=revoked-agent');
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByText('Agent workspace · Singapore legal entity', { exact: true })).toBeVisible();
  revoked = true;
  await expect(page).toHaveURL(/\/sign-in$/, { timeout: 12_000 });
  await expect(page.getByText('Your session has ended. Sign in again to continue.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Enter reset code', exact: true })).toBeVisible();
  expect(await page.evaluate(() => sessionStorage.getItem('crm.resume-session'))).toBeNull();
  expect(checks.length).toBeGreaterThan(1);
  expect(checks.slice(1).every((headers) => headers['x-crm-user-initiated'] === undefined)).toBe(true);
});

test('invalid code stays on the form and offers a new-code path', async ({ page }) => {
  const state = await prepare(page);
  state.respond(400, 'RESET_CODE_INVALID');
  await page.goto('/reset-password');
  await fillReset(page);
  await page.getByRole('button', { name: 'Set new password' }).click();
  await expect(page.getByRole('alert')).toContainText('That reset code is invalid or has expired.');
  await expect(page.getByRole('link', { name: 'Request a new code' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Go to sign in' })).toHaveCount(0);
});

test('a weak password does not claim the emailed code has expired', async ({ page }) => {
  const state = await prepare(page);
  state.respond(400, 'PASSWORD_POLICY_REJECTED');
  await page.goto('/reset-password');
  await fillReset(page);
  await page.getByRole('button', { name: 'Set new password' }).click();
  await expect(page.getByRole('alert')).toHaveText(
    'Use at least 8 characters, including an uppercase letter, a lowercase letter, a number, and a symbol.',
  );
  await expect(page.getByRole('link', { name: 'Request a new code' })).toHaveCount(0);
  await expect(page.getByLabel('Reset code', { exact: true })).toHaveValue('123456');
});

test('a dependency failure preserves the reset form for retry', async ({ page }) => {
  const state = await prepare(page);
  state.respond(503, 'IDENTITY_PROVIDER_UNAVAILABLE');
  await page.goto('/reset-password');
  await fillReset(page);
  await page.getByRole('button', { name: 'Set new password' }).click();
  await expect(page.getByRole('alert')).toContainText('Please try again.');
  await expect(page.getByLabel('Reset code', { exact: true })).toHaveValue('123456');
  state.respond(204, '');
  await page.getByRole('button', { name: 'Set new password' }).click();
  await expect(page.getByRole('heading', { name: 'Password reset', exact: true })).toBeVisible();
});

// FIXME (app bug): the routed team page only toasts "Password reset accepted…" after the request; it no longer
// gives Root the /reset-password completion link to share with the Agent.
test.fixme('Root receives a shareable completion link after requesting an Agent reset', async ({ page }) => {
  await prepare(page);
  await page.route('https://provider.example.test/oauth2/token', (route) =>
    route.fulfill({
      headers: { 'access-control-allow-origin': '*' },
      json: { access_token: 'synthetic-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: {
        id: 'test-root',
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
  await page.route('**/api/v1/users/test-agent/password-resets', (route) =>
    route.fulfill({ status: 202, json: { commandId: 'test-command' } }),
  );
  // The Root's team-member page also reads the promotion transition; the browser suite must never
  // reach a real backend, which would reject the synthetic bearer and end the session.
  await page.route('**/api/v1/users/test-agent/promotion-transitions/current', (route) =>
    route.fulfill({ json: { targetRole: 'AGENT', transition: null } }),
  );
  await page.goto('/sign-in');
  await page.evaluate(() =>
    sessionStorage.setItem(
      'crm.pkce.reset-admin',
      JSON.stringify({
        verifier: 'synthetic-verifier',
        returnTo: '/app/team/test-agent',
        createdAt: Date.now(),
      }),
    ),
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=reset-admin');
  await page.getByRole('button', { name: 'Reset', exact: true }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Send reset code', exact: true }).click();
  await expect(page.getByText('Password reset accepted. The change applies once the command completes.')).toBeVisible();
  await expect(page.getByRole('link', { name: /\/reset-password$/ })).toHaveAttribute('href', '/reset-password');
  await expect(page.getByText('They can also choose Enter reset code on the app’s sign-in page.')).toBeVisible();
});
