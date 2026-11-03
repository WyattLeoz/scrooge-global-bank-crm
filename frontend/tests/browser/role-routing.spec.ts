import { expect, test, type Page } from '@playwright/test';

const roleLabel = { ROOT_ADMIN: 'Root Admin', ADMIN: 'Admin', AGENT: 'Agent' } as const;

async function signedIn(page: Page, role: 'ROOT_ADMIN' | 'ADMIN' | 'AGENT', returnTo = '/app') {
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
  // The Agent's reminders sit under /clients too; added later, so this route wins over the client list above.
  await page.route('**/api/v1/clients/reminders**', (route) => route.fulfill({ json: { notes: [], states: [] } }));
  await page.goto('/sign-in');
  await page.evaluate(
    (path) =>
      sessionStorage.setItem(
        'crm.pkce.role-routing',
        JSON.stringify({
          verifier: 'synthetic-verifier',
          returnTo: path,
          createdAt: Date.now(),
        }),
      ),
    returnTo,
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

test('an Admin whose saved return path is Agent-only Follow-ups lands on their overview', async ({ page }) => {
  // The helper's checks prove the landing: the overview URL and the Admin workspace line.
  await signedIn(page, 'ADMIN', '/app/follow-ups');
  await expect(page.getByRole('heading', { name: 'This area is not available to your role', exact: true })).toHaveCount(0);
});

test('signing out leaves no return path for the next person to sign in', async ({ page }) => {
  await signedIn(page, 'AGENT');
  await page.goto('/app/follow-ups');
  await expect(page).toHaveURL(/\/app\/follow-ups$/);
  await page.route('https://provider.example.test/logout**', (route) =>
    route.fulfill({ status: 302, headers: { location: new URL('/signed-out', page.url()).toString() } }),
  );
  await page.getByRole('button', { name: 'Log out' }).click();
  await expect(page).toHaveURL(/\/signed-out$/);
  // Back from the signed-out page reopens sign-in, which must not hold the Agent's page.
  await page.goBack();
  await expect(page).toHaveURL(/\/sign-in$/);
  expect(await page.evaluate(() => history.state?.usr?.returnTo ?? null)).toBeNull();
});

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

const RULES = [
  { name: 'Card lost or stolen', when: { categories: ['TRANSACTION_DISPUTE'], words: ['stolen', 'lost card'] } },
  { name: 'Client waiting over a day', when: { clientWaitingHours: 24 } },
];

function summary(caseNumber: string, priority: unknown, extra: Record<string, unknown> = {}) {
  return {
    caseNumber,
    category: 'TRANSACTION_DISPUTE',
    clientName: 'Lim Mei Ling',
    clientRef: 'client-1',
    details: 'My card was stolen',
    status: 'NEW',
    flaggedByMe: false,
    assignedUserId: 'test-user',
    nextStatuses: ['IN_REVIEW'],
    version: 0,
    createdAt: '2026-10-20T02:00:00Z',
    updatedAt: '2026-10-20T02:00:00Z',
    source: 'MANUAL',
    clientEmail: null,
    subject: null,
    receivedAt: null,
    classifiedBy: null,
    classificationConfidence: null,
    classificationReason: null,
    categoryNeedsReview: false,
    requirementsOutstanding: true,
    replyByEmail: false,
    priority,
    ...extra,
  };
}

async function inboxStubs(page: Page) {
  const listed: URL[] = [];
  await page.route('**/api/v1/mailbox', (route) =>
    route.fulfill({ json: { state: 'NOT_CONFIGURED', emailAddress: null, connectedAt: null, lastFetchedAt: null } }),
  );
  await page.route('**/api/v1/mailbox/meeting-sources', (route) =>
    route.fulfill({
      json: {
        calendar: { state: 'NOT_CONFIGURED', accountEmail: null, connectedAt: null, lastUsedAt: null, viaGmail: false },
        builtIn: false,
      },
    }),
  );
  await page.route('**/api/v1/cases?**', (route) => {
    listed.push(new URL(route.request().url()));
    return route.fulfill({
      json: {
        items: [
          summary('CASE-2026-1001', {
            rank: 1,
            rule: 'Card lost or stolen',
            because: ['category is Transaction dispute', 'the email mentions "stolen"'],
          }),
          summary('CASE-2026-1002', null, { category: 'GENERAL_ENQUIRY', details: 'Opening hours' }),
        ],
        page: { number: 0, size: 20, totalElements: 2, totalPages: 1 },
      },
    });
  });
  await page.route('**/api/v1/cases/priority-rules', (route) =>
    route.fulfill({ json: { rules: route.request().method() === 'PUT' ? route.request().postDataJSON().rules : RULES, custom: true } }),
  );
  return listed;
}

test('Admin inbox names the assigned agent from the staff directory, not by an id', async ({ page }) => {
  await signedIn(page, 'ADMIN');
  await page.route('**/api/v1/users**', (route) =>
    route.fulfill({
      json: {
        items: [{ id: 'agent-1', firstName: 'Mei', lastName: 'Tan', email: 'mei@example.test', role: 'AGENT', status: 'ACTIVE' }],
        page: 0,
        size: 100,
        totalItems: 1,
      },
    }),
  );
  await page.route('**/api/v1/cases?**', (route) =>
    route.fulfill({
      json: {
        items: [
          summary('CASE-2026-1001', null, { assignedUserId: 'agent-1' }),
          summary('CASE-2026-1002', null, { assignedUserId: 'deleted-agent' }),
        ],
        page: { number: 0, size: 20, totalElements: 2, totalPages: 1 },
      },
    }),
  );
  await page.goto('/app/cases/inbox');
  await expect(page.getByRole('row').filter({ hasText: 'CASE-2026-1001' })).toContainText('Mei Tan');
  await expect(page.getByRole('row').filter({ hasText: 'CASE-2026-1002' })).toContainText('Former agent');
});

test('Agent inbox lists cases most urgent first, shows which rule each matched and why, and filters by priority', async ({ page }) => {
  await signedIn(page, 'AGENT');
  const listed = await inboxStubs(page);
  await page.goto('/app/cases/inbox');
  const first = page.getByRole('row').filter({ hasText: 'CASE-2026-1001' });
  await expect(first).toContainText('Card lost or stolen');
  await expect(first).toContainText('the email mentions "stolen"');
  await expect(page.getByRole('row').filter({ hasText: 'CASE-2026-1002' })).toContainText('No rule');
  // The table's own request, not the one-row requests behind the headline counts.
  const table = () => listed.filter((url) => url.searchParams.get('size') === '20').at(-1);
  expect(table()?.searchParams.get('sort')).toBe('priority');

  await page.getByLabel('Priority').selectOption({ label: 'P1 · Card lost or stolen' });
  await expect.poll(() => table()?.searchParams.get('priority')).toBe('1');
  await page.getByLabel('Priority').selectOption({ label: 'No rule matched' });
  await expect.poll(() => table()?.searchParams.get('priority')).toBe('0');
});

test('Agent inbox tabs and filters work above the cases, and a click anywhere on a row opens its case', async ({ page }) => {
  await signedIn(page, 'AGENT');
  const listed = await inboxStubs(page);
  await page.goto('/app/cases/inbox');
  const row = page.getByRole('row').filter({ hasText: 'CASE-2026-1001' });
  await expect(row).toBeVisible();
  // No link may stretch an overlay over its row: older Safari lets it escape the row and cover the tabs above.
  const overlays = await page
    .locator('tbody a')
    .evaluateAll((links) => links.filter((link) => getComputedStyle(link, '::after').position === 'absolute').length);
  expect(overlays).toBe(0);

  await page.getByRole('tab', { name: /Flagged by me/ }).click();
  await expect(page.getByRole('tab', { name: /Flagged by me/ })).toHaveAttribute('aria-selected', 'true');
  await page.getByLabel('Priority').selectOption({ label: 'P1 · Card lost or stolen' });
  await expect.poll(() => listed.at(-1)?.searchParams.get('priority')).toBe('1');
  await expect(page).toHaveURL(/\/app\/cases\/inbox/);

  await row.getByText('Outstanding').click();
  await expect(page).toHaveURL(/\/app\/cases\/CASE-2026-1001$/);
});

test('Agent sees client birthdays and callbacks on the calendar, and opens the client from a day', async ({ page }) => {
  await signedIn(page, 'AGENT');
  const now = new Date();
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore', year: 'numeric', month: '2-digit', day: '2-digit' }).format(
    now,
  );
  const client = (clientId: string, firstName: string, dateOfBirth: string, lastName = 'Tan') => ({
    clientId,
    firstName,
    lastName,
    dateOfBirth,
    createdAt: '2025-01-15T02:00:00Z',
    lifecycle: 'ACTIVE',
  });
  await page.route('**/api/v1/clients?**', (route) =>
    route.fulfill({
      json: {
        items: [
          client('c-birthday', 'Mei Ling', `1986${today.slice(4)}`),
          client('c-other', 'Wei Ming', '1970-01-20'),
          client('c-callback', 'Arjun', '1979-07-03', 'Pillai'),
        ],
        page: { page: 0, size: 100, totalElements: 3, totalPages: 1, hasNext: false, hasPrevious: false },
      },
    }),
  );
  await page.route('**/api/v1/outreach/queue**', (route) =>
    route.fulfill({
      json: {
        items: [
          {
            itemId: 'cb-1',
            kind: 'CALLBACK',
            client: { clientId: 'c-callback' },
            whyInQueue: 'Callback due',
            dueAt: now.toISOString(),
            overdue: false,
          },
          // Not one of this Agent's clients, so the calendar leaves it out.
          {
            itemId: 'cb-2',
            kind: 'CALLBACK',
            client: { clientId: 'c-elsewhere' },
            whyInQueue: 'Callback due',
            dueAt: now.toISOString(),
            overdue: false,
          },
        ],
      },
    }),
  );

  await page.goto('/app');
  await page.getByRole('navigation').getByRole('link', { name: 'Calendar' }).click();
  await expect(page.getByRole('heading', { name: 'Calendar', level: 1 })).toBeVisible();
  const turns = `Turns ${Number(today.slice(0, 4)) - 1986}`;
  const day = page.getByRole('region', { name: 'Selected day' });
  await expect(day.getByRole('link', { name: 'Mei Ling Tan' })).toBeVisible();
  await expect(day).toContainText(turns);
  await expect(day.getByRole('link', { name: 'Arjun Pillai' })).toBeVisible();
  // One callback: its tag and its title. The other client's callback is not drawn.
  await expect(day.getByText('Callback', { exact: true })).toHaveCount(2);

  await page.getByRole('radio', { name: 'List' }).click();
  await expect(page.getByText(turns)).toBeVisible();
  await page.getByRole('link', { name: 'Mei Ling Tan' }).click();
  await expect(page).toHaveURL(/\/app\/clients\/c-birthday$/);
});

test('Agent manages connected apps in settings, and a return from Google lands there', async ({ page }) => {
  await signedIn(page, 'AGENT');
  await inboxStubs(page);
  await page.goto('/app/cases/inbox');
  await page.getByRole('link', { name: 'Connected apps · 0 connected' }).click();
  await expect(page).toHaveURL(/\/app\/profile\/connected-apps$/);
  await expect(page.getByRole('heading', { name: 'Connected apps', level: 1 })).toBeVisible();
  for (const name of ['Gmail', 'Google Calendar']) await expect(page.getByRole('heading', { name, level: 3 })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Fireflies' })).toHaveCount(0);
  await expect(page.getByRole('navigation').getByRole('link', { name: 'Connected apps' })).toBeVisible();

  // Google's consent screen sends the agent back to the inbox, which passes them on.
  await page.goto('/app/cases/inbox?calendar=connected');
  await expect(page).toHaveURL(/\/app\/profile\/connected-apps\?calendar=connected$/);
  await expect(page.getByText('Google Calendar connected.')).toBeVisible();
});

test('Agent asks AI for rules, sees them as an unsaved draft in plain words, and only saving applies them', async ({ page }) => {
  await signedIn(page, 'AGENT');
  await inboxStubs(page);
  let asked: { instruction: string } | undefined;
  let saved: { rules: { name: string }[] } | undefined;
  await page.route('**/api/v1/cases/priority-rules/draft', (route) => {
    asked = route.request().postDataJSON();
    return route.fulfill({
      json: {
        rules: [
          { name: 'Fraud and scams', when: { words: ['fraud', 'scam'] } },
          { name: 'Disputes over $500', when: { categories: ['TRANSACTION_DISPUTE'], amountAtLeast: 500 } },
        ],
        notes: '',
      },
    });
  });
  await page.goto('/app/cases/priority-rules');
  const rule = (n: number) => page.getByRole('listitem').filter({ has: page.getByRole('button', { name: `Delete rule ${n}` }) });
  await expect(rule(1)).toContainText('Card lost or stolen');
  await expect(rule(1)).toContainText('Matches when Transaction dispute, and the email mentions "stolen" or "lost card"');

  await page.getByLabel('Or describe it, and AI writes the rules').fill('Fraud first, then disputes over $500');
  await page.getByRole('button', { name: 'Draft rules' }).click();
  await expect(page.getByText('AI draft, not saved.')).toBeVisible();
  expect(asked?.instruction).toBe('Fraud first, then disputes over $500');
  await expect(rule(1)).toContainText('Matches when the email mentions "fraud" or "scam"');
  await expect(rule(2)).toContainText('Matches when Transaction dispute, and the email mentions S$500.00 or more');

  // Editing a condition changes the plain-words summary at once.
  await rule(2).getByRole('button', { name: 'Edit' }).click();
  await rule(2).getByLabel('Amount in the email at least (S$)').fill('800');
  await rule(2).getByLabel('Rule name').fill('Disputes over $800');
  await expect(rule(2)).toContainText('Matches when Transaction dispute, and the email mentions S$800.00 or more');
  await expect(rule(2).getByLabel('Rule name')).toBeVisible();

  await page.getByRole('button', { name: 'Move rule 2 up' }).click();
  page.on('request', (request) => {
    if (request.method() === 'PUT' && request.url().endsWith('/priority-rules')) saved = request.postDataJSON();
  });
  await page.getByRole('button', { name: 'Save rules' }).click();
  await expect.poll(() => saved?.rules.map((r) => r.name)).toEqual(['Disputes over $800', 'Fraud and scams']);
  await expect(page.getByText('AI draft, not saved.')).toHaveCount(0);
});

test('Agent sees each document checked against its checklist item, with evidence, and can use it for the item', async ({ page }) => {
  await signedIn(page, 'AGENT');
  const bill = 'aaaaaaaa-0000-4000-8000-000000000001';
  const requirement = (code: string, label: string) => ({
    code,
    label,
    guidance: '',
    status: 'PENDING',
    attachmentId: null,
    note: null,
    updatedBy: null,
    updatedAt: null,
  });
  await page.route('**/api/v1/mailbox', (route) =>
    route.fulfill({ json: { state: 'NOT_CONFIGURED', emailAddress: null, connectedAt: null, lastFetchedAt: null } }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1001', (route) =>
    route.fulfill({
      json: {
        requestCase: summary('CASE-2026-1001', null, {
          category: 'PERSONAL_DETAILS_CHANGE',
          source: 'GMAIL',
          subject: 'Change of address',
        }),
        timeline: [],
        requirements: [
          requirement('NEW_DETAILS_STATED', 'New details stated'),
          requirement('PROOF_OF_NEW_DETAILS', 'Proof of the new details'),
        ],
        messages: [],
        attachments: [
          {
            id: bill,
            filename: 'bill.pdf',
            mimeType: 'application/pdf',
            sizeBytes: 90000,
            receivedAt: '2026-10-20T02:00:00Z',
            reading: {
              status: 'READ',
              kind: 'UTILITY_BILL',
              documentType: 'ADDRESS_PROOF',
              suggestedRequirement: 'PROOF_OF_NEW_DETAILS',
              suggestedLabel: 'Proof of the new details',
              detail: null,
              readAt: '2026-10-20T02:01:00Z',
              warnings: [
                {
                  code: 'INSTRUCTIONS',
                  label: 'Text on this document is addressed to whoever checks it, for example telling them to accept it.',
                },
              ],
            },
          },
        ],
      },
    }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1001/client-context', (route) =>
    route.fulfill({
      json: {
        status: 'UNAVAILABLE',
        message: 'down',
        profile: null,
        accounts: [],
        transactions: [],
        observations: [],
        relevantTransactions: [],
        pastCases: [],
      },
    }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1001/document-checks', (route) =>
    route.fulfill({
      json: {
        documents: [
          {
            attachmentId: bill,
            filename: 'bill.pdf',
            status: 'READ',
            detail: null,
            kind: 'UTILITY_BILL',
            kindLabel: 'a utility bill',
            requirement: 'PROOF_OF_NEW_DETAILS',
            requirementLabel: 'Proof of the new details',
            read: null,
            model: 'nova-pro',
            readAt: '2026-10-20T02:01:00Z',
            warnings: [
              {
                code: 'INSTRUCTIONS',
                label: 'Text on this document is addressed to whoever checks it, for example telling them to accept it.',
              },
            ],
            checks: [
              {
                rule: 'kind',
                label: 'Is a bill, statement or tenancy agreement',
                outcome: 'PASS',
                evidence: 'It is a utility bill from Lion City Utilities',
              },
              { rule: 'name', label: "In the client's name", outcome: 'PASS', evidence: '"MR TAN WEI MING"; the client is Tan Wei Ming' },
              {
                rule: 'recent',
                label: 'Dated within the last 3 months',
                outcome: 'FAIL',
                evidence: 'Dated 15 May 2026, more than 3 months ago',
              },
              {
                rule: 'address',
                label: 'Shows the new address the client asked for',
                outcome: 'UNKNOWN',
                evidence: 'A postal code or unit number is missing',
              },
            ],
          },
        ],
      },
    }),
  );
  let saved: unknown;
  await page.route('**/api/v1/cases/CASE-2026-1001/requirements/PROOF_OF_NEW_DETAILS', (route) => {
    saved = route.request().postDataJSON();
    return route.fulfill({ status: 500, json: {} });
  });

  await page.goto('/app/cases/CASE-2026-1001');
  const item = page.getByRole('listitem').filter({ hasText: 'Proof of the new details' }).filter({ hasText: 'checks passed' });
  await expect(item).toContainText("2 of 4 checks passed, 1 failed, 1 can't tell");
  await expect(item).toContainText('Dated 15 May 2026, more than 3 months ago');
  await expect(item.getByLabel('Failed')).toHaveCount(1);
  await expect(item).toContainText('not that it is genuine');
  // The reader's warning shows with the checks and on the attachment, and changes no check.
  await expect(item.getByRole('list', { name: 'Reader warnings' })).toContainText('addressed to whoever checks it');
  await expect(page.getByRole('list', { name: 'Reader warnings' })).toHaveCount(2);
  await item.getByRole('button', { name: 'Use bill.pdf for this item' }).click();
  await expect.poll(() => saved).toEqual({ status: 'RECEIVED', attachmentId: bill });
  // A file read and checked needs no "Read again".
  await expect(page.getByRole('button', { name: 'Read bill.pdf again' })).toHaveCount(0);
});

test('Agent can read again a file read before documents were checked', async ({ page }) => {
  await signedIn(page, 'AGENT');
  await page.route('**/api/v1/mailbox', (route) =>
    route.fulfill({ json: { state: 'NOT_CONFIGURED', emailAddress: null, connectedAt: null, lastFetchedAt: null } }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1002', (route) =>
    route.fulfill({
      json: {
        requestCase: summary('CASE-2026-1002', null, { category: 'PERSONAL_DETAILS_CHANGE', source: 'GMAIL' }),
        timeline: [],
        requirements: [],
        messages: [],
        attachments: [
          {
            id: 'aaaaaaaa-0000-4000-8000-000000000002',
            filename: 'old-scan.pdf',
            mimeType: 'application/pdf',
            sizeBytes: 9000,
            receivedAt: '2026-10-01T02:00:00Z',
            reading: {
              status: 'READ',
              kind: null,
              documentType: 'OTHER',
              suggestedRequirement: null,
              suggestedLabel: null,
              detail: null,
              readAt: '2026-10-01T02:01:00Z',
            },
          },
        ],
      },
    }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1002/client-context', (route) =>
    route.fulfill({
      json: {
        status: 'UNAVAILABLE',
        message: 'down',
        profile: null,
        accounts: [],
        transactions: [],
        observations: [],
        relevantTransactions: [],
        pastCases: [],
      },
    }),
  );
  let readAgain = false;
  await page.route('**/api/v1/cases/CASE-2026-1002/attachments/*/reading', (route) => {
    readAgain = true;
    return route.fulfill({ status: 500, json: {} });
  });
  await page.goto('/app/cases/CASE-2026-1002');
  await expect(page.getByText('Read before documents were checked')).toBeVisible();
  await page.getByRole('button', { name: 'Read old-scan.pdf again' }).click();
  await expect.poll(() => readAgain).toBe(true);
});

test('Agent sees a document being read, and the case refreshes when its reading comes back', async ({ page }) => {
  await signedIn(page, 'AGENT');
  await page.route('**/api/v1/mailbox', (route) =>
    route.fulfill({ json: { state: 'NOT_CONFIGURED', emailAddress: null, connectedAt: null, lastFetchedAt: null } }),
  );
  // Still being read for the first few seconds (React loads the page twice in development), then read.
  let firstLoad = 0;
  const reading = (status: 'READING' | 'READ') => ({
    status,
    kind: status === 'READ' ? 'UTILITY_BILL' : null,
    documentType: status === 'READ' ? 'ADDRESS_PROOF' : null,
    suggestedRequirement: null,
    suggestedLabel: null,
    detail: null,
    readAt: '2026-10-24T02:01:00Z',
  });
  await page.route('**/api/v1/cases/CASE-2026-1003', (route) => {
    firstLoad ||= Date.now();
    return route.fulfill({
      json: {
        requestCase: summary('CASE-2026-1003', null, { category: 'PERSONAL_DETAILS_CHANGE', source: 'GMAIL' }),
        timeline: [],
        requirements: [],
        messages: [],
        attachments: [
          {
            id: 'aaaaaaaa-0000-4000-8000-000000000003',
            filename: 'bill.pdf',
            mimeType: 'application/pdf',
            sizeBytes: 9000,
            receivedAt: '2026-10-24T02:00:00Z',
            reading: reading(Date.now() - firstLoad < 3000 ? 'READING' : 'READ'),
          },
        ],
      },
    });
  });
  await page.route('**/api/v1/cases/CASE-2026-1003/client-context', (route) =>
    route.fulfill({
      json: {
        status: 'UNAVAILABLE',
        message: 'down',
        profile: null,
        accounts: [],
        transactions: [],
        observations: [],
        relevantTransactions: [],
        pastCases: [],
      },
    }),
  );
  await page.route('**/api/v1/cases/CASE-2026-1003/document-checks', (route) => route.fulfill({ json: { documents: [] } }));

  await page.goto('/app/cases/CASE-2026-1003');
  await expect(page.getByRole('status').filter({ hasText: 'Reading the document' })).toBeVisible();
  // Nothing to read again while it is being read.
  await expect(page.getByRole('button', { name: 'Read bill.pdf again' })).toHaveCount(0);
  await expect(page.getByText('Utility bill')).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText('Reading the document')).toHaveCount(0);
});
