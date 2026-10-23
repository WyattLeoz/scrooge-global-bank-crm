import { expect, test, type Page } from '@playwright/test';

const ADMIN = '8f998918-b3a8-4aab-af4f-e66910f5652a';
const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';
const COMMAND = '1f2e3d4c-5b6a-4789-9a0b-1c2d3e4f5061';

const RECORD = {
  id: AGENT,
  firstName: 'Disposable',
  lastName: 'Agent',
  email: 'disposable.agent@example.test',
  role: 'AGENT' as const,
  status: 'ACTIVE' as const,
};

/** A mutable server-side fixture: a deleted account leaves the directory and its detail answers 404. */
function server() {
  let deletions = 0;
  let listed = [RECORD];
  return {
    deletions: () => deletions,
    list: () => ({ items: listed, page: 0, size: 20, totalItems: listed.length }),
    remove: () => {
      deletions += 1;
      listed = [];
      return { commandId: COMMAND, status: 'ACCEPTED' as const };
    },
  };
}

async function prepare(page: Page) {
  const state = server();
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
      json: {
        id: ADMIN,
        firstName: 'Ada',
        lastName: 'Admin',
        email: 'ada@example.test',
        role: 'ADMIN',
        status: 'ACTIVE',
      },
    }),
  );
  await page.route(/\/api\/v1\/users\?page=/, (route) => route.fulfill({ json: state.list() }));
  await page.route(`**/api/v1/users/${AGENT}`, (route) => {
    if (route.request().method() === 'DELETE') return route.fulfill({ status: 202, json: state.remove() });
    // The service no longer serves a deleted account, matching the reported not-found response.
    if (state.deletions() > 0)
      return route.fulfill({
        status: 404,
        json: { code: 'USER_NOT_FOUND', title: 'User not found', detail: 'The user was not found.' },
      });
    return route.fulfill({ json: RECORD });
  });
  return state;
}

async function signIn(page: Page) {
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.team-deletion',
        JSON.stringify({
          verifier: 'synthetic-verifier',
          returnTo: path,
          createdAt: Date.now(),
        }),
      ),
    `/app/team/${AGENT}`,
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=team-deletion');
  await expect(page).toHaveURL(new RegExp(`/app/team/${AGENT}$`));
}

test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

/** Opens the delete confirmation, which only enables once the account email has been typed. */
async function confirmDeletion(page: Page) {
  await page.getByRole('button', { name: 'Delete', exact: true }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('button', { name: 'Delete permanently', exact: true })).toBeDisabled();
  await dialog.getByLabel(`Type ${RECORD.email} to confirm`, { exact: true }).fill(RECORD.email);
  await dialog.getByRole('button', { name: 'Delete permanently', exact: true }).click();
}

test('a deleted account returns to the directory and never shows a not-found error page', async ({ page }) => {
  const state = await prepare(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Disposable Agent', exact: true })).toBeVisible();

  await confirmDeletion(page);

  await expect(page).toHaveURL(/\/app\/team$/);
  await expect(page.getByText('Disposable Agent was deleted.')).toBeVisible();
  await expect(page.getByText('Record unavailable')).toHaveCount(0);
  await expect(page.getByText('The user was not found.')).toHaveCount(0);
  await expect(page.getByText(RECORD.email)).toHaveCount(0);
  expect(state.deletions()).toBe(1);
});

// FIXME (lost feature): the routed UserDetailPage closes the dialog on the 202 and drops the command response,
// so the accepted deletion's command reference is never shown (TeamMemberPage, now unrouted, showed it).
test.fixme('a deleted account shows its command reference', async ({ page }) => {
  await prepare(page);
  await signIn(page);

  await confirmDeletion(page);

  await expect(page.getByText('Accepted', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: `Copy full identifier ${COMMAND}` })).toBeVisible();
});

test('cancelling the confirmation leaves the account untouched', async ({ page }) => {
  const state = await prepare(page);
  await signIn(page);

  await page.getByRole('button', { name: 'Delete', exact: true }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Cancel', exact: true }).click();

  await expect(page).toHaveURL(new RegExp(`/app/team/${AGENT}$`));
  await expect(page.getByRole('heading', { name: 'Disposable Agent', exact: true })).toBeVisible();
  expect(state.deletions()).toBe(0);
});
