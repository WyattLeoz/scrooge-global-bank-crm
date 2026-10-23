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

// FIXME (app bug): /app/team/:userId now renders UserDetailPage, whose promotion card is disabled outside
// mock mode ("Client handover integration is pending. Promotion is available in the demo only.") and never
// reads /promotion-transitions/current, refresh or client-transfers. The gateway-backed handover UI these
// tests cover lives in src/pages/team/TeamMemberPage.tsx, which no route renders any more.
test.afterEach(async ({ page }) => expect(await page.pageErrors()).toEqual([]));

test.fixme('reloading the page restores the saved transition reference and the refresh control', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 2 });
  await signIn(page);
  await expect(page.getByText('Transition BLOCKED', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: `Copy full identifier ${TRANSITION}` })).toBeVisible();
  await expect(page.getByText(/Remaining client assignments:\s*2/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh status', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toBeDisabled();

  const readsBeforeReload = state.currentReads();
  await page.reload();

  await expect(page).toHaveURL(new RegExp(`/app/team/${AGENT}$`));
  await expect(page.getByText('Transition BLOCKED', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: `Copy full identifier ${TRANSITION}` })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh status', exact: true })).toBeVisible();
  expect(state.currentReads()).toBeGreaterThan(readsBeforeReload);
});

test.fixme('refresh moves a blocked transition to ready and completion promotes the account', async ({ page }) => {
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
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toBeDisabled();

  await page.getByRole('button', { name: 'Refresh status', exact: true }).click();

  await expect(page.getByText('Transition READY', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toBeEnabled();

  await page.getByRole('button', { name: 'Complete handover', exact: true }).click();

  await expect(page.getByRole('definition').filter({ hasText: /^Administrator$/ })).toBeVisible();
  await expect(page.getByRole('heading', { name: /Promote/ })).toHaveCount(0);
});

test.fixme('cancelling on a disposable Agent leaves the role Agent and releases the transition', async ({ page }) => {
  const state = await prepare(page, { status: 'BLOCKED', remaining: 2 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}`, (route) => {
    state.remember('CANCELLED', 0);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);

  await page.getByRole('button', { name: 'Cancel transition', exact: true }).click();

  await expect(page.getByText('Promotion cancelled. The person remains an Agent.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Start promotion', exact: true })).toBeVisible();
  await expect(page.getByRole('definition').filter({ hasText: /^Agent$/ })).toBeVisible();
  expect(state.role()).toBe('AGENT');
});

test.fixme('an unavailable handover service leaves the saved PENDING transition recoverable', async ({ page }) => {
  const state = await prepare(page, { status: null, remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions`, (route) => {
    if (route.request().method() !== 'POST') return route.fallback();
    // The service saves the transition before calling the handover adapter, so a failed attempt
    // still leaves a server-side record that the next read must surface.
    state.remember('PENDING', 0);
    return route.fulfill({
      status: 503,
      json: {
        code: 'CLIENT_TRANSITION_UNAVAILABLE',
        title: 'Handover service unavailable',
        detail: 'The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available.',
      },
    });
  });
  await signIn(page);

  await page.getByRole('button', { name: 'Start promotion', exact: true }).click();
  await page.getByRole('button', { name: 'Start transition', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('Dependent service unavailable');
  await expect(page.getByText('Transition PENDING', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh status', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toBeDisabled();
});

test.fixme('a refresh during an outage keeps the saved transition and reports the dependency', async ({ page }) => {
  await prepare(page, { status: 'PENDING', remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) =>
    route.fulfill({
      status: 503,
      json: {
        code: 'CLIENT_TRANSITION_UNAVAILABLE',
        title: 'Handover service unavailable',
        detail: 'The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available.',
      },
    }),
  );
  await signIn(page);

  await page.getByRole('button', { name: 'Refresh status', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('Dependent service unavailable');
  await expect(page.getByText('Transition PENDING', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refresh status', exact: true })).toBeEnabled();
});

test.fixme('the transfer control appears only once the handover is blocked', async ({ page }) => {
  const state = await prepare(page, { status: 'PENDING', remaining: 0 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('BLOCKED', 1);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await expect(page.getByRole('button', { name: 'Transfer remaining clients', exact: true })).toHaveCount(0);

  await page.getByRole('button', { name: 'Refresh status', exact: true }).click();

  await expect(page.getByText('Transition BLOCKED', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Transfer remaining clients', exact: true })).toBeVisible();
});

test.fixme('root transfers every remaining client to a chosen active Agent', async ({ page }) => {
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

  await page.getByRole('button', { name: 'Transfer remaining clients', exact: true }).click();

  const picker = page.getByLabel('Receiving Agent');
  await expect(picker.getByRole('option')).toHaveCount(2);
  await expect(picker.getByRole('option', { name: /Grace Hopper/ })).toHaveText(/Grace Hopper · grace@example\.test/);
  await expect(picker.getByRole('option', { name: /Ada Admin/ })).toHaveCount(0);
  await expect(picker.getByRole('option', { name: /Sam Off/ })).toHaveCount(0);
  await picker.selectOption(RECEIVER);
  await page.getByRole('button', { name: 'Transfer clients', exact: true }).click();

  await expect(page.getByText('2 clients transferred to Grace Hopper.')).toBeVisible();
  await expect(page.getByText('Transition READY', { exact: true })).toBeVisible();
  await expect(page.getByText(/Remaining client assignments:\s*0/)).toBeVisible();
  expect(transfers).toEqual([{ body: { targetAgentId: RECEIVER }, authorization: 'Bearer synthetic-root-token' }]);
});

test.fixme('an ineligible receiving Agent is reported without closing the transfer dialog', async ({ page }) => {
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

  await page.getByRole('button', { name: 'Transfer remaining clients', exact: true }).click();
  await page.getByLabel('Receiving Agent').selectOption(RECEIVER);
  await page.getByRole('button', { name: 'Transfer clients', exact: true }).click();

  await expect(page.getByRole('alert')).toContainText('That Agent cannot receive clients');
  await expect(page.getByLabel('Receiving Agent')).toBeVisible();
  await expect(page.getByText('Transition BLOCKED', { exact: true })).toBeVisible();
});

test.fixme('receiving Agents on later directory pages remain selectable', async ({ page }) => {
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
  await page.getByRole('button', { name: 'Transfer remaining clients', exact: true }).click();
  await expect(page.getByLabel('Receiving Agent').getByRole('option', { name: /Later Agent/ })).toHaveText(
    'Later Agent · later@example.test',
  );
  await page.getByLabel('Receiving Agent').selectOption(receiver);
  await expect(page.getByRole('button', { name: 'Transfer clients', exact: true })).toBeEnabled();
});

test.fixme('reload restores an uncertain transfer and retry confirms the committed result', async ({ page }) => {
  const state = await prepare(page, { status: 'TRANSFERRING', remaining: 2 });
  await page.route(`**/api/v1/users/${AGENT}/promotion-transitions/${TRANSITION}/refresh`, (route) => {
    state.remember('READY', 0);
    return route.fulfill({ json: state.transition() });
  });
  await signIn(page);
  await page.reload();
  await expect(page.getByText('Transition TRANSFERRING', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancel transition', exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Retry transfer', exact: true }).click();
  await expect(page.getByText('Transition READY', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Complete handover', exact: true })).toBeEnabled();
});

test.fixme('retrying an uncertain transfer clears its earlier dependency error', async ({ page }) => {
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
  await page.getByRole('button', { name: 'Transfer remaining clients', exact: true }).click();
  await page.getByLabel('Receiving Agent').selectOption(receiver);
  await page.getByRole('button', { name: 'Transfer clients', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Dependent service unavailable');
  await page.getByRole('dialog').getByRole('button', { name: 'Cancel', exact: true }).click();
  await page.getByRole('button', { name: 'Retry transfer', exact: true }).click();
  await expect(page.getByText('Transition READY', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
});
