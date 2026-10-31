import type { Page } from '@playwright/test';
import { test, expect, signIn, users } from './fixtures';
const tan = '5e1e0000-0000-4000-8000-000000000001';
const rajesh = '5e1e0000-0000-4000-8000-000000000002';
const siti = '5e1e0000-0000-4000-8000-000000000004';
const fd = 'ca000000-0000-4000-8000-000000000001';
/** Moves within the app without loading the page again, so modules a test has patched stay patched. */
async function go(page: Page, path: string) {
  await page.evaluate((to) => {
    history.pushState({}, '', to);
    dispatchEvent(new PopStateEvent('popstate'));
  }, path);
}
export function outreachScenarios() {
  test('transaction context is scoped, filterable and independent of outreach logging', async ({ page }) => {
    await signIn(page, users.agent);
    await page.evaluate(async () => {
      const apiPath = '/src/api/transaction-management.ts';
      const { transactionManagement } = await import(apiPath);
      transactionManagement.listForClient = async (clientId: string, query: { status?: string; type?: string }) => {
        if (!['5e1e0000-0000-4000-8000-000000000001', '5e1e0000-0000-4000-8000-000000000004'].includes(clientId))
          throw new Error('Wrong client');
        const items = [
          { transactionId: '11111111-1111-4111-8111-111111111111', type: 'DEPOSIT', status: 'COMPLETED' },
          { transactionId: '22222222-2222-4222-8222-222222222222', type: 'WITHDRAWAL', status: 'PENDING' },
        ]
          .filter((row) => (!query.status || row.status === query.status) && (!query.type || row.type === query.type))
          .map((row) => ({
            ...row,
            clientId,
            accountId: '33333333-3333-4333-8333-333333333333',
            amount: clientId.endsWith('000001') ? '89.90' : '42.10',
            currency: 'SGD',
            occurredAt: '2026-10-20T01:00:00Z',
            importedAt: '2026-10-20T01:01:00Z',
            sourceSystem: 'DEMO',
          }));
        return { items, page: { page: 0, size: 50, totalElements: items.length, totalPages: 1 } };
      };
    });
    await go(page, `/app/outreach/clients/${tan}`);
    const context = page.locator('section').filter({ has: page.getByRole('heading', { name: 'Transactions', exact: true }) });
    await expect(context.getByText('89.90', { exact: false }).filter({ visible: true }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('transaction-context.png'), fullPage: true });
    await context.getByLabel('Type', { exact: true }).selectOption('DEPOSIT');
    await expect(context.getByRole('link', { name: 'View', exact: true }).filter({ visible: true })).toHaveCount(1);
    await expect(context.getByRole('link', { name: 'View', exact: true }).first()).toHaveAttribute(
      'href',
      '/app/transactions/11111111-1111-4111-8111-111111111111',
    );
    await context.getByLabel('Status', { exact: true }).selectOption('FAILED');
    await expect(context.getByText('No transactions', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await page.keyboard.press('Escape');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await go(page, `/app/outreach/clients/${siti}`);
    await expect(context.getByLabel('Type', { exact: true })).toHaveValue('');
    await expect(context.getByLabel('Status', { exact: true })).toHaveValue('');
    await expect(context.getByText('42.10', { exact: false }).filter({ visible: true }).first()).toBeVisible();
    await expect(context.getByText('89.90', { exact: false })).toHaveCount(0);
  });
  test('transaction failure does not block contact logging and denied profiles do not fetch transactions', async ({ page }) => {
    await signIn(page, users.agent);
    await page.evaluate(async () => {
      const apiPath = '/src/api/transaction-management.ts',
        httpPath = '/src/api/http.ts';
      const { transactionManagement } = await import(apiPath),
        { ApiError } = await import(httpPath);
      (window as unknown as { transactionCalls: number }).transactionCalls = 0;
      transactionManagement.listForClient = async () => {
        (window as unknown as { transactionCalls: number }).transactionCalls++;
        throw new ApiError({ status: 503, code: 'dependency-unavailable', correlationId: 'transaction-test' });
      };
    });
    await go(page, `/app/outreach/clients/${tan}`);
    await expect(page.getByRole('heading', { name: 'Transactions', exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await page.keyboard.press('Escape');
    await page
      .getByRole('navigation', { name: 'Breadcrumb' })
      .getByRole('link', { name: 'Client Memory', exact: true, includeHidden: true })
      .evaluate((link: HTMLAnchorElement) => link.click());
    await page.evaluate(async () => {
      const apiPath = '/src/api/outreach.ts',
        httpPath = '/src/api/http.ts';
      const { outreach } = await import(apiPath),
        { ApiError } = await import(httpPath);
      outreach.profile = async () => {
        throw new ApiError({ status: 404, code: 'client-not-found', correlationId: 'denied-test' });
      };
      (window as unknown as { transactionCalls: number }).transactionCalls = 0;
    });
    // An uncached client: no previous successful profile can make the transaction panel mount.
    await go(page, `/app/outreach/clients/${rajesh}`);
    await expect(page.getByRole('heading', { name: 'Transactions', exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Log attempt', exact: true }).first()).toBeDisabled();
    expect(await page.evaluate(() => (window as unknown as { transactionCalls: number }).transactionCalls)).toBe(0);
  });
  test('outreach navigation, statuses and dialog remain usable at this viewport', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto(`/app/outreach/clients/${tan}`);
    await expect(page.getByText('Client lifecycle', { exact: false })).toBeVisible();
    await expect(page.getByText(/^Verification\s+Approved$/)).toBeVisible();
    const trigger = page.getByRole('button', { name: 'Log attempt', exact: true }).first();
    await trigger.click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toBeVisible();
    await page.getByLabel('Notes', { exact: true }).fill('Keyboard and layout check');
    const submit = dialog.getByRole('button', { name: 'Record attempt', exact: true });
    await expect(submit).toBeInViewport();
    await page.keyboard.press('Tab');
    await expect(dialog.getByRole('button', { name: 'Cancel', exact: true })).toBeFocused();
    await page.keyboard.press('Tab');
    await expect(submit).toBeFocused();
    // The native modal makes the underlying page inert, including programmatic focus.
    await trigger.evaluate((el: HTMLElement) => el.focus());
    await expect(submit).toBeFocused();
    await page.keyboard.press('Escape');
    await expect(dialog).not.toBeVisible();
    await expect(trigger).toBeFocused();
    const outreachCrumb = page
      .getByRole('navigation', { name: 'Breadcrumb' })
      .getByRole('link', { name: 'Client Memory', exact: true, includeHidden: true });
    await expect(outreachCrumb).toHaveAttribute('href', '/app/follow-ups');
    await page.goto('/app/outreach');
    await expect(page.getByRole('heading', { name: 'Client Memory', exact: true })).toBeVisible();
    await expect(page.locator('[data-follow-up-board]')).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  });
  test('Follow-ups shows callbacks from Outreach, and a conversion is logged from the client page', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Siti Aminah/ })).toBeVisible();
    await expect(board.getByRole('region', { name: 'Today' }).getByRole('button', { name: /Marcus Lim/ })).toBeVisible();
    await page.goto(`/app/outreach/clients/${tan}`);
    // Wait for the client page: the outgoing queue also has a Log attempt button.
    await expect(page.getByRole('heading', { name: 'Tan Wei Ling', exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    const conversion = page.getByRole('dialog');
    await expect(conversion).toBeVisible();
    await conversion.getByLabel('Purpose', { exact: true }).selectOption('CAMPAIGN');
    await conversion.getByLabel('Campaign', { exact: true }).selectOption(fd);
    await conversion.getByLabel('Outcome', { exact: true }).selectOption('CONVERTED');
    await conversion.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByText('Tan Wei Ling converted in 12-month Fixed Deposit Promo', { exact: true })).toBeVisible();
    await expect(page.getByRole('dialog')).not.toBeVisible();
    await expect(page.locator('main')).toContainText('Converted');
  });
  test('soft rules require acknowledgment and role routes are guarded', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/outreach');
    await page
      .locator('[data-follow-up-board]')
      .getByRole('button', { name: /Siti Aminah/ })
      .click();
    const panel = page.getByRole('dialog', { name: 'Follow up with Siti Aminah' });
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel.getByText('Contact rules')).toBeVisible();
    await panel.getByRole('button', { name: 'Save anyway' }).click();
    await expect(panel).not.toBeVisible();
    await page.goto('/app/outreach/admin/closures');
    await expect(page.getByRole('heading', { name: 'This area is not available to your role' })).toBeVisible();
  });
  test('campaigns and check-in workflows are not in the app, and agent outreach pages stay guarded', async ({ page }) => {
    await signIn(page, users.admin);
    await expect(page.getByRole('link', { name: 'Outreach Closures' })).toBeVisible();
    await expect(page.getByRole('link', { name: /Campaign Admin|Check-in workflows|Campaigns/ })).toHaveCount(0);
    for (const gone of ['/app/outreach/admin/campaigns', '/app/outreach/admin/workflows', `/app/outreach/campaigns/${fd}`]) {
      await page.goto(gone);
      await expect(page).toHaveURL(/\/app$/);
    }
    await page.goto(`/app/outreach/clients/${tan}`);
    await expect(page.getByRole('heading', { name: 'This area is not available to your role' })).toBeVisible();
  });
  test('Rajesh becomes unreachable and Ahmad becomes closed', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto(`/app/outreach/clients/${rajesh}`);
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByLabel('Purpose', { exact: true }).selectOption('RELATIONSHIP');
    await page.getByLabel('Campaign', { exact: true }).selectOption('ca000000-0000-4000-8000-000000000003');
    await page.getByLabel('Outcome', { exact: true }).selectOption('NO_ANSWER');
    await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByText('Rajesh Kumar moved Dormant → Unreachable and was removed from all queues', { exact: true })).toBeVisible();
    await page.goto('/app/outreach/clients/5e1e0000-0000-4000-8000-000000000003');
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByLabel('Purpose', { exact: true }).selectOption('RELATIONSHIP');
    await page.getByLabel('Campaign', { exact: true }).selectOption('');
    await page.getByLabel('Outcome', { exact: true }).selectOption('DO_NOT_CONTACT');
    await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByRole('dialog')).not.toBeVisible();
    await expect(page.getByRole('button', { name: 'Log attempt', exact: true })).toBeDisabled();
    await expect(page.getByText(/Closed: Do not contact/)).toBeVisible();
  });
  test('a lost success response retries the same payload and key without double logging', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto(`/app/outreach/clients/${tan}`);
    await page.evaluate(async () => {
      const apiPath = '/src/api/outreach.ts',
        httpPath = '/src/api/http.ts';
      const { outreach } = await import(apiPath),
        { ApiError } = await import(httpPath);
      const original = outreach.logAttempt;
      const calls: { key: string; body: string }[] = [];
      (window as unknown as { outreachRequests: typeof calls }).outreachRequests = calls;
      outreach.logAttempt = async (id: string, body: unknown, key: string) => {
        calls.push({ key, body: JSON.stringify(body) });
        const result = await original(id, body, key);
        if (calls.length === 1) throw new ApiError({ status: 0, code: 'network-error', correlationId: 'lost-response' });
        return result;
      };
    });
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByLabel('Notes', { exact: true }).fill('Retry acceptance test');
    await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByText('Not confirmed: retry with the same request.')).toBeVisible();
    await expect(page.getByLabel('Notes', { exact: true })).toBeDisabled();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('dialog')).not.toBeVisible();
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByRole('button', { name: 'Retry same request', exact: true }).click();
    await expect(page.getByRole('dialog')).not.toBeVisible();
    const calls = await page.evaluate(() => (window as unknown as { outreachRequests: { key: string; body: string }[] }).outreachRequests);
    expect(calls).toHaveLength(2);
    expect(calls[0]).toEqual(calls[1]);
    await expect(page.getByText('Notes: Retry acceptance test', { exact: true })).toHaveCount(1);
  });
  for (const failure of ['hard-block', 'validation', 'rate-limit', 'dependency'] as const) {
    test(`logging handles ${failure} with the proper recovery`, async ({ page }) => {
      await signIn(page, users.agent);
      await page.goto(`/app/outreach/clients/${tan}`);
      await page.evaluate(async (kind) => {
        const apiPath = '/src/api/outreach.ts',
          httpPath = '/src/api/http.ts';
        const { outreach } = await import(apiPath),
          { ApiError } = await import(httpPath);
        const original = outreach.logAttempt;
        outreach.logAttempt = async () => {
          outreach.logAttempt = original;
          throw new ApiError(
            kind === 'hard-block'
              ? {
                  status: 422,
                  code: 'contact-hard-block',
                  violations: [{ code: 'CLOSED', message: 'Client is closed to outreach' }],
                  correlationId: 'blocked-ref',
                }
              : kind === 'validation'
                ? {
                    status: 422,
                    code: 'validation-failed',
                    fieldErrors: [{ field: 'notes', message: 'Explain the contact' }],
                    correlationId: 'validation-ref',
                  }
                : kind === 'rate-limit'
                  ? { status: 429, code: 'rate-limited', retryAfterSeconds: 7, correlationId: 'rate-ref' }
                  : { status: 503, code: 'dependency-unavailable', retryAfterSeconds: 5, correlationId: 'dependency-ref' },
          );
        };
      }, failure);
      await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
      await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
      await expect(page.getByRole('dialog').getByRole('alert')).toBeVisible();
      if (failure === 'hard-block') {
        await expect(page.getByText('Client is closed to outreach', { exact: true })).toBeVisible();
        await expect(page.getByRole('button', { name: 'Log anyway' })).toHaveCount(0);
      } else if (failure === 'validation') {
        await expect(page.getByText('Explain the contact', { exact: true })).toBeVisible();
        await expect(page.getByLabel('Notes', { exact: true })).toHaveAttribute('aria-invalid', 'true');
      } else if (failure === 'rate-limit') {
        await expect(page.getByText(/Try again in 7s/)).toBeVisible();
      } else {
        await expect(page.getByText(/Nothing was saved. Retry in 5s/)).toBeVisible();
        await expect(page.getByRole('button', { name: 'Retry same request' })).toBeEnabled();
      }
    });
  }
  test('callback cancellation refreshes profile and queue', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/outreach/clients/5e1e0000-0000-4000-8000-000000000004');
    await page.getByRole('button', { name: 'Cancel callback', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Cancel callback', exact: true })).toHaveCount(0);
    await page.goto('/app/outreach');
    await expect(page.locator('[data-follow-up-board]')).not.toContainText('Siti Aminah');
  });
  test('admin closure tools work and demo controls are unavailable', async ({ page }) => {
    await signIn(page, users.admin);
    await page.goto('/app/outreach/admin/closures');
    await page.getByLabel('Client ID to close').fill(tan);
    await page.getByRole('button', { name: 'Close outreach', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Closure result', exact: true })).toBeVisible();
    const result = page.locator('section').filter({ has: page.getByRole('heading', { name: 'Closure result', exact: true }) });
    const id = await result.getByRole('button').nth(1).getAttribute('title');
    await page.getByLabel('Client ID to reopen').fill(tan);
    await page.getByLabel('Closure ID', { exact: true }).fill(id!);
    await page.getByLabel('Reason for reopening').fill('Verified corrected account status');
    await page.getByRole('button', { name: 'Reopen closure', exact: true }).click();
    await expect(page.getByText(/Reopened /)).toBeVisible();
    await page.goto('/app/outreach/admin/demo');
    await expect(page).toHaveURL(/\/app$/);
    await expect(page.getByRole('button', { name: 'Reset demo data', exact: true })).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Demo Controls', exact: true })).toHaveCount(0);
  });
}
