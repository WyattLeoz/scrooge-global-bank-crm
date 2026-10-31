import { expect, test, type Page } from '@playwright/test';

const ROOT = '11111111-1111-4111-8111-111111111111';
const AGENT = 'da64ccbc-bffa-4fac-9131-c92bbe4b951a';
const TRANSITION = '2f7c9d1e-4b6a-4c3d-8e5f-6a7b8c9d0e1f';

type TransitionStatus = 'PENDING' | 'BLOCKED' | 'READY' | 'TRANSFERRING' | 'COMPLETING' | 'CANCELLING' | 'COMPLETED' | 'CANCELLED';

interface Transition {
  transitionId: string;
  status: TransitionStatus;
  targetUserId: string;
  blockActive: boolean;
  remainingAssignmentCount: number;
}

/** A mutable server-side fixture so reloads and retries observe persisted progress. */
function server(initial: { status: TransitionStatus | null; remaining: number }) {
  let status = initial.status;
  let remaining = initial.remaining;
  let role = 'AGENT';
  let currentReads = 0;
  const transition = (): Transition => ({
    transitionId: TRANSITION,
    status: status ?? 'PENDING',
    targetUserId: AGENT,
    blockActive: status !== null && status !== 'PENDING' && status !== 'CANCELLED',
    remainingAssignmentCount: remaining,
  });
  return {
    transition,
    current: () => (status === null ? { targetRole: role, transition: null } : { targetRole: role, transition: transition() }),
    remember: (next: TransitionStatus, nextRemaining: number) => {
      status = next;
      remaining = nextRemaining;
    },
    promote: () => {
      role = 'ADMIN';
    },
    role: () => role,
    currentReads: () => currentReads,
    counted: () => {
      currentReads += 1;
    },
  };
}

async function prepare(page: Page, initial: { status: TransitionStatus | null; remaining: number }) {
  const state = server(initial);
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
  // A full navigation after sign-in restores the session through the silent provider flow.
  await page.route('https://provider.example.test/oauth2/authorize**', (route) => {
    const url = new URL(route.request().url());
    expect(url.searchParams.get('prompt')).toBe('none');
    const callback = new URL(url.searchParams.get('redirect_uri')!);
    callback.searchParams.set('code', 'synthetic-restored-code');
    callback.searchParams.set('state', url.searchParams.get('state')!);
    return route.fulfill({ status: 302, headers: { location: callback.toString() } });
  });
  await page.route('https://provider.example.test/oauth2/token', (route) =>
    route.fulfill({
      headers: { 'access-control-allow-origin': '*' },
      json: { access_token: 'synthetic-root-token', refresh_token: 'synthetic-refresh-token', expires_in: 3600 },
    }),
  );
  await page.route('**/api/v1/me/mfa-recovery-status', (route) => route.fulfill({ json: { required: false } }));
  await page.route('**/api/v1/me', (route) =>
    route.fulfill({
      json: {
        id: ROOT,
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
        email: 'agent.one@example.test',
        role: state.role(),
        status: 'ACTIVE',
      },
    }),
  );
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/current`, (route) => {
    state.counted();
    return route.fulfill({ json: state.current() });
  });
  return state;
}

async function signIn(page: Page) {
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.promotion-root',
        JSON.stringify({
          verifier: 'synthetic-verifier',
          returnTo: path,
          createdAt: Date.now(),
        }),
      ),
    `/app/team/${AGENT}`,
  );
  await page.goto('/sign-in/callback?code=synthetic-code&state=promotion-root');
  await expect(page).toHaveURL(new RegExp(`/app/team/${AGENT}$`));
}

const READY = 'Every client is handed over · ready to complete';
const PENDING = 'Starting the handover…';
const left = (n: number) => `Handover in progress · ${n} client${n === 1 ? '' : 's'} still to hand over`;

/** The progress line on the Root promotion card. */
function progress(page: Page, text: string) {
  return page.getByRole('status').filter({ hasText: text });
}

function button(page: Page, name: string) {
  return page.getByRole('button', { name, exact: true });
}

/** Opens the card action's confirmation dialog and confirms it. */
async function confirm(page: Page, action: string, title: string, label = 'Confirm') {
  await button(page, action).click();
  const dialog = page.getByRole('dialog', { name: title });
  await dialog.getByRole('button', { name: label, exact: true }).click();
  return dialog;
}

const unavailable = {
  status: 503,
  json: {
    code: 'CLIENT_TRANSITION_UNAVAILABLE',
    title: 'Handover service unavailable',
    detail: 'The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available.',
  },
};

// These drive the Root promotion card (PromotionHandover) that UserDetailPage renders for an active Agent. Each
// command opens a confirmation dialog; its errors appear inside that dialog, and a success re-reads the transition.
test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test('reloading the page restores the saved transition and the progress check', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 2 });
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Role · Root only' })).toBeVisible();
  await expect(progress(page, left(2))).toBeVisible();
  await expect(button(page, 'Check progress')).toBeVisible();
  await expect(button(page, 'Complete promotion')).toBeDisabled();

  const readsBeforeReload = state.currentReads();
  await page.reload();

  await expect(page).toHaveURL(new RegExp(`/app/team/${AGENT}$`));
  await expect(progress(page, left(2))).toBeVisible();
  await expect(button(page, 'Check progress')).toBeVisible();
  expect(state.currentReads()).toBeGreaterThan(readsBeforeReload);
});

test('checking progress moves a blocked transition to ready and completion promotes the account', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 1 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('READY', 0);
    return route.fulfill({ json: state.transition() });
  });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/complete`, (route) => {
    state.remember('COMPLETED', 0);
    state.promote();
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await expect(button(page, 'Complete promotion')).toBeDisabled();

  await confirm(page, 'Check progress', 'Check handover progress');

  await expect(progress(page, READY)).toBeVisible();
  await expect(button(page, 'Complete promotion')).toBeEnabled();

  await confirm(page, 'Complete promotion', 'Complete the promotion?');

  await expect(page.getByRole('definition').filter({ hasText: /^Admin$/ })).toBeVisible();
  await expect(page.getByText('Promote to Admin', { exact: true })).toHaveCount(0);
  await expect(button(page, 'Demote to Agent')).toBeVisible();
});

test('cancelling on a disposable Agent leaves the role Agent and releases the transition', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 2 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}`, (route) => {
    if (route.request().method() !== 'DELETE') return route.fallback();
    state.remember('CANCELLED', 0);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);

  await button(page, 'Cancel handover').click();
  const dialog = page.getByRole('dialog', { name: 'Cancel the handover?' });
  await expect(dialog).toContainText('The user remains an Agent.');
  await dialog.getByRole('button', { name: 'Confirm', exact: true }).click();

  await expect(button(page, 'Start handover')).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Handover' })).toHaveCount(0);
  await expect(page.getByRole('definition').filter({ hasText: /^Agent$/ })).toBeVisible();
  expect(state.role()).toBe('AGENT');
});

test('an unavailable handover service leaves the saved PENDING transition recoverable', async ({ page }) => {
  const state = await prepare(page, { status: null, remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions`, (route) => {
    if (route.request().method() !== 'POST') return route.fallback();
    // The service saves the transition before calling the handover adapter, so a failed attempt
    // still leaves a server-side record that the next read must surface.
    state.remember('PENDING', 0);
    return route.fulfill(unavailable);
  });
  await signIn(page);

  const dialog = await confirm(page, 'Start handover', 'Start the handover?');

  await expect(dialog.getByRole('alert')).toContainText('Dependent service unavailable');
  await expect(dialog.getByRole('button', { name: 'Retry: Confirm', exact: true })).toBeVisible();

  // The card re-reads the transition only after a command succeeds, so the saved record appears on the next load.
  await dialog.getByRole('button', { name: 'Cancel', exact: true }).click();
  await page.reload();

  await expect(progress(page, PENDING)).toBeVisible();
  await expect(button(page, 'Check progress')).toBeVisible();
  await expect(button(page, 'Complete promotion')).toBeDisabled();
});

test('a progress check during an outage keeps the saved transition and reports the dependency', async ({ page }) => {
  await prepare(page, { status: 'PENDING', remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => route.fulfill(unavailable));
  await signIn(page);

  const dialog = await confirm(page, 'Check progress', 'Check handover progress');

  await expect(dialog.getByRole('alert')).toContainText('Dependent service unavailable');
  await dialog.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(progress(page, PENDING)).toBeVisible();
  await expect(button(page, 'Check progress')).toBeEnabled();
});

test('the transfer control is enabled only once the handover is blocked', async ({ page }) => {
  const state = await prepare(page, { status: 'PENDING', remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('BLOCKED', 1);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await expect(button(page, 'Transfer remaining clients')).toBeDisabled();

  await confirm(page, 'Check progress', 'Check handover progress');

  await expect(progress(page, left(1))).toBeVisible();
  await expect(button(page, 'Transfer remaining clients')).toBeEnabled();
});

test('root transfers every remaining client to a chosen active Agent', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 2 });
  const RECEIVER = '4151cdea-7097-4a76-b527-6f67296e0146';
  await page.route(/\/api\/v1\/users\?page=/, (route) =>
    route.fulfill({
      json: {
        items: [
          { id: AGENT, firstName: 'Agent', lastName: 'One', email: 'agent.one@example.test', role: 'AGENT', status: 'ACTIVE' },
          { id: RECEIVER, firstName: 'Grace', lastName: 'Hopper', email: 'grace@example.test', role: 'AGENT', status: 'ACTIVE' },
          { id: 'admin-1', firstName: 'Ada', lastName: 'Admin', email: 'ada@example.test', role: 'ADMIN', status: 'ACTIVE' },
          { id: 'agent-2', firstName: 'Sam', lastName: 'Off', email: 'sam@example.test', role: 'AGENT', status: 'DISABLED' },
        ],
        page: 0,
        size: 100,
        totalItems: 4,
      },
    }),
  );
  const transfers: { body: unknown; authorization: string | undefined }[] = [];
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/client-transfers`, (route) => {
    transfers.push({ body: route.request().postDataJSON(), authorization: route.request().headers().authorization });
    state.remember('READY', 0);
    return route.fulfill({ json: { transition: state.transition(), transferredCount: 2 } });
  });
  await signIn(page);

  await button(page, 'Transfer remaining clients').click();

  const dialog = page.getByRole('dialog', { name: 'Transfer remaining clients' });
  await expect(dialog).toContainText('Transfer all 2 remaining clients of Agent to the selected Agent.');
  const picker = dialog.getByLabel('Receiving Agent');
  // The disabled placeholder plus the one active Agent who is not the account being promoted.
  await expect(picker.getByRole('option')).toHaveCount(2);
  await expect(picker.getByRole('option', { name: /Grace Hopper/ })).toHaveText('Grace Hopper');
  await expect(picker.getByRole('option', { name: /Agent One/ })).toHaveCount(0);
  await expect(picker.getByRole('option', { name: /Ada Admin/ })).toHaveCount(0);
  await expect(picker.getByRole('option', { name: /Sam Off/ })).toHaveCount(0);
  await expect(dialog.getByRole('button', { name: 'Confirm transfer', exact: true })).toBeDisabled();
  await picker.selectOption(RECEIVER);
  await dialog.getByRole('button', { name: 'Confirm transfer', exact: true }).click();

  await expect(dialog).toBeHidden();
  await expect(progress(page, READY)).toBeVisible();
  await expect(button(page, 'Transfer remaining clients')).toBeDisabled();
  await expect(button(page, 'Complete promotion')).toBeEnabled();
  expect(transfers).toEqual([{ body: { targetAgentId: RECEIVER }, authorization: 'Bearer synthetic-root-token' }]);
});

test('an ineligible receiving Agent is reported without closing the transfer dialog', async ({ page }) => {
  await prepare(page, { status: 'BLOCKED', remaining: 1 });
  const RECEIVER = '4151cdea-7097-4a76-b527-6f67296e0146';
  await page.route(/\/api\/v1\/users\?page=/, (route) =>
    route.fulfill({
      json: {
        items: [{ id: RECEIVER, firstName: 'Grace', lastName: 'Hopper', email: 'grace@example.test', role: 'AGENT', status: 'ACTIVE' }],
        page: 0,
        size: 100,
        totalItems: 1,
      },
    }),
  );
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/client-transfers`, (route) =>
    route.fulfill({
      status: 409,
      json: {
        code: 'ineligible-transfer-target',
        title: 'Receiving Agent not eligible',
        detail: 'Choose a different Agent who is active and not the account being promoted.',
      },
    }),
  );
  await signIn(page);

  await button(page, 'Transfer remaining clients').click();
  const dialog = page.getByRole('dialog', { name: 'Transfer remaining clients' });
  await dialog.getByLabel('Receiving Agent').selectOption(RECEIVER);
  await dialog.getByRole('button', { name: 'Confirm transfer', exact: true }).click();

  await expect(dialog.getByRole('alert')).toContainText('That Agent cannot receive clients');
  await expect(dialog.getByLabel('Receiving Agent')).toBeVisible();
  await dialog.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(progress(page, left(1))).toBeVisible();
});

test('receiving Agents on later directory pages remain selectable', async ({ page }) => {
  await prepare(page, { status: 'BLOCKED', remaining: 1 });
  const receiver = '4151cdea-7097-4a76-b527-6f67296e0146';
  await page.route(/\/api\/v1\/users\?page=/, (route) => {
    const pageNumber = Number(new URL(route.request().url()).searchParams.get('page'));
    return route.fulfill({
      json: {
        items:
          pageNumber === 0
            ? Array.from({ length: 100 }, (_, i) => ({
                id: `admin-${i}`,
                firstName: 'Admin',
                lastName: `${i}`,
                email: `admin${i}@example.test`,
                role: 'ADMIN',
                status: 'ACTIVE',
              }))
            : [{ id: receiver, firstName: 'Later', lastName: 'Agent', email: 'later@example.test', role: 'AGENT', status: 'ACTIVE' }],
        page: pageNumber,
        size: 100,
        totalItems: 101,
      },
    });
  });
  await signIn(page);
  await button(page, 'Transfer remaining clients').click();
  const dialog = page.getByRole('dialog', { name: 'Transfer remaining clients' });
  await expect(dialog.getByLabel('Receiving Agent').getByRole('option', { name: /Later Agent/ })).toHaveText('Later Agent');
  await dialog.getByLabel('Receiving Agent').selectOption(receiver);
  await expect(dialog.getByRole('button', { name: 'Confirm transfer', exact: true })).toBeEnabled();
});

test('reload restores an uncertain transfer and a progress check confirms the committed result', async ({ page }) => {
  const state = await prepare(page, { status: 'TRANSFERRING', remaining: 2 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('READY', 0);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await page.reload();
  await expect(progress(page, 'Moving clients…')).toBeVisible();
  await expect(button(page, 'Transfer remaining clients')).toBeDisabled();
  await expect(button(page, 'Cancel handover')).toBeDisabled();
  await expect(button(page, 'Complete promotion')).toBeDisabled();

  await confirm(page, 'Check progress', 'Check handover progress');

  await expect(progress(page, READY)).toBeVisible();
  await expect(button(page, 'Complete promotion')).toBeEnabled();
});

test('checking progress after an uncertain transfer clears its earlier dependency error', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 1 });
  const receiver = '4151cdea-7097-4a76-b527-6f67296e0146';
  await page.route(/\/api\/v1\/users\?page=/, (route) =>
    route.fulfill({
      json: {
        items: [{ id: receiver, firstName: 'Grace', lastName: 'Hopper', email: 'grace@example.test', role: 'AGENT', status: 'ACTIVE' }],
        page: 0,
        size: 100,
        totalItems: 1,
      },
    }),
  );
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/client-transfers`, (route) => {
    state.remember('TRANSFERRING', 1);
    return route.fulfill({ status: 503, json: { code: 'CLIENT_TRANSITION_UNAVAILABLE', title: 'Handover service unavailable' } });
  });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('READY', 0);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await button(page, 'Transfer remaining clients').click();
  const transfer = page.getByRole('dialog', { name: 'Transfer remaining clients' });
  await transfer.getByLabel('Receiving Agent').selectOption(receiver);
  await transfer.getByRole('button', { name: 'Confirm transfer', exact: true }).click();
  await expect(transfer.getByRole('alert')).toContainText('Dependent service unavailable');
  await expect(transfer.getByRole('button', { name: 'Retry: Confirm transfer', exact: true })).toBeVisible();
  await transfer.getByRole('button', { name: 'Cancel', exact: true }).click();

  await confirm(page, 'Check progress', 'Check handover progress');

  await expect(progress(page, READY)).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
});
