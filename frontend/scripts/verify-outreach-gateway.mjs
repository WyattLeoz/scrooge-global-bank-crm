/** Verifies the local demo via the real UI. Resets synthetic data before and after. */
import { chromium, expect } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
// Use dedicated local ports when a developer already has the demo running.
function localOrigin(value) {
  const url = new URL(value);
  if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname) || url.username || url.password) {
    throw new Error('Gateway verification resets synthetic data and accepts only local HTTP origins');
  }
  return url.origin;
}
const frontend = localOrigin(process.env.OUTREACH_TEST_FRONTEND_URL ?? 'http://127.0.0.1:4318'),
  base = `${localOrigin(process.env.OUTREACH_TEST_API_URL ?? 'http://127.0.0.1:8086')}/api/v1/outreach`,
  clientsOrigin = localOrigin(process.env.CLIENT_MANAGEMENT_URL ?? 'http://127.0.0.1:8082');
async function token(persona) {
  const r = await fetch('http://127.0.0.1:9099/dev/tokens', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      persona,
      scopes: [
        'aws.cognito.signin.user.admin',
        'client-management/clients.read',
        'client-management/clients.write',
        'accounts.read',
        'accounts.write',
        'engagement-outreach/outreach.read',
        'engagement-outreach/outreach.write',
      ],
    }),
  });
  if (!r.ok) throw new Error(`Token ${r.status}`);
  return (await r.json()).accessToken;
}
const maya = await token('maya'),
  nadia = await token('nadia');
async function reset() {
  const r = await fetch(`${base}/admin/demo/reset`, { method: 'POST', headers: { Authorization: `Bearer ${nadia}` } });
  if (!r.ok) throw new Error(`Reset ${r.status}`);
}
const browser = await chromium.launch(),
  errors = [];
async function session(accessToken) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  // This local test uses stand-in tokens, never the deployed Cognito session.
  await context.route('**/runtime-config.json', (route) =>
    route.fulfill({ json: { environment: 'local', apiBaseUrl: '/api', cognitoDomain: '' } }),
  );
  await context.addInitScript(
    (t) => sessionStorage.setItem('precision-ledger-tokens', JSON.stringify({ accessToken: t, expiresAt: Date.now() + 3600000 })),
    accessToken,
  );
  const page = await context.newPage();
  page.on('pageerror', (e) => errors.push(e.message));
  return page;
}
const tan = '5e1e0000-0000-4000-8000-000000000001',
  rajesh = '5e1e0000-0000-4000-8000-000000000002',
  ahmad = '5e1e0000-0000-4000-8000-000000000003',
  fd = 'ca000000-0000-4000-8000-000000000001',
  reactivation = 'ca000000-0000-4000-8000-000000000003';
try {
  await reset();
  // The shared CRM sidebar/Overview also require Client Management read access.
  const clients = await fetch(`${clientsOrigin}/api/v1/clients?page=0&size=1`, { headers: { Authorization: `Bearer ${maya}` } });
  expect(clients.status).toBe(200);
  const page = await session(maya);
  await page.goto(`${frontend}/app/outreach`);
  await expect(page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible();
  const rows = page.locator('.outreach-table tbody tr');
  await expect(rows.first()).toContainText('Siti Aminah');
  await expect(rows.nth(1)).toContainText('Marcus Lim');
  await expect(rows.filter({ hasText: 'Tan Wei Ling' })).toContainText('85');
  await mkdir(new URL('../test-results/outreach-visual/', import.meta.url), { recursive: true });
  await page.screenshot({ path: new URL('../test-results/outreach-visual/today-desktop.png', import.meta.url).pathname, fullPage: true });
  async function log(id, purpose, campaign, outcome) {
    await page.goto(`${frontend}/app/outreach/clients/${id}`);
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByLabel('Purpose', { exact: true }).selectOption(purpose);
    if (campaign) await page.getByLabel('Campaign', { exact: true }).selectOption(campaign);
    await page.getByLabel('Outcome', { exact: true }).selectOption(outcome);
    await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByRole('dialog')).not.toBeVisible();
  }
  await log(tan, 'CAMPAIGN', fd, 'INTERESTED');
  await log(tan, 'CAMPAIGN', fd, 'CONVERTED');
  await expect(page.getByText('Tan Wei Ling converted in 12-month Fixed Deposit Promo', { exact: true })).toBeVisible();
  await log(rajesh, 'RELATIONSHIP', reactivation, 'NO_ANSWER');
  await expect(page.getByText('Rajesh Kumar moved Dormant → Unreachable and was removed from all queues', { exact: true })).toBeVisible();
  await log(ahmad, 'RELATIONSHIP', null, 'DO_NOT_CONTACT');
  await expect(page.getByRole('button', { name: 'Log attempt', exact: true })).toBeDisabled();
  await page.goto(`${frontend}/app/outreach`);
  await expect(page.locator('.outreach-table')).not.toContainText('Rajesh Kumar');
  await expect(page.locator('.outreach-table')).not.toContainText('Ahmad bin Hassan');
  const admin = await session(nadia);
  await admin.goto(`${frontend}/app/outreach/admin/campaigns/${fd}/stats`);
  await expect(admin.getByText(/0 — compliant/)).toBeVisible();
  await admin.goto(`${frontend}/app/outreach/admin/campaigns/new`);
  await expect(admin.getByText(/of \d+ clients match/)).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`${frontend}/app/outreach`);
  await expect(page.locator('.outreach-table tbody tr').first()).toContainText('Siti Aminah');
  await page.screenshot({ path: new URL('../test-results/outreach-visual/today-mobile.png', import.meta.url).pathname, fullPage: true });
  await page.locator('.outreach-table tbody tr').first().getByRole('button', { name: 'Log attempt' }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  await expect(page.getByLabel('Outcome', { exact: true })).toBeVisible();
  await page.screenshot({ path: new URL('../test-results/outreach-visual/log-mobile.png', import.meta.url).pathname });
  await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  await page.setViewportSize({ width: 1440, height: 900 });
  // Simulate a response lost after the real backend committed the write.
  await page.goto(`${frontend}/app/outreach/clients/${tan}`);
  await expect(page.getByText('Contact details unavailable', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
  await page.getByLabel('Direction', { exact: true }).selectOption('INBOUND');
  await page.getByLabel('Purpose', { exact: true }).selectOption('SERVICE');
  await page.getByLabel('Notes', { exact: true }).fill('Gateway lost-response acceptance');
  const calls = [];
  await page.route('**/api/v1/outreach/clients/*/attempts', async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    calls.push({ key: route.request().headers()['idempotency-key'], body: route.request().postData() });
    if (calls.length === 1) {
      const response = await route.fetch();
      expect(response.status()).toBe(201);
      await response.dispose();
      await route.abort('failed');
    } else await route.continue();
  });
  await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Retry same request' })).toBeVisible();
  await page.getByRole('button', { name: 'Retry same request' }).click();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  expect(calls).toHaveLength(2);
  expect(calls[0]).toEqual(calls[1]);
  await expect(page.getByText('Notes: Gateway lost-response acceptance', { exact: true })).toHaveCount(1);
  await page.unroute('**/api/v1/outreach/clients/*/attempts');
  // Validate that problem+json fields and Retry-After survive the actual HTTP transport.
  for (const failure of [
    { status: 422, code: 'validation-failed', fields: [{ field: 'notes', message: 'Gateway field validation' }] },
    { status: 422, code: 'contact-hard-block', violations: [{ code: 'CLOSED', message: 'Gateway hard block' }] },
    { status: 429, code: 'rate-limited' },
    { status: 503, code: 'dependency-unavailable' },
  ]) {
    await page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    await page.getByLabel('Direction', { exact: true }).selectOption('INBOUND');
    await page.getByLabel('Purpose', { exact: true }).selectOption('SERVICE');
    await page.route('**/api/v1/outreach/clients/*/attempts', async (route) => {
      if (route.request().method() !== 'POST') return route.continue();
      await route.fulfill({
        status: failure.status,
        headers: { 'content-type': 'application/problem+json', 'retry-after': '5' },
        body: JSON.stringify({
          ...failure,
          title: 'Gateway test failure',
          detail: 'Gateway test failure',
          correlationId: 'gateway-error-check',
        }),
      });
    });
    await page.getByRole('button', { name: 'Record attempt', exact: true }).click();
    await expect(page.getByRole('alert')).toContainText('gateway-error-check');
    if (failure.code === 'validation-failed')
      await expect(page.getByLabel('Notes', { exact: true })).toHaveAttribute('aria-invalid', 'true');
    if (failure.code === 'contact-hard-block') await expect(page.getByRole('button', { name: 'Log anyway' })).toHaveCount(0);
    if (failure.code === 'rate-limited') await expect(page.getByRole('alert')).toContainText('in 5s');
    await page.unroute('**/api/v1/outreach/clients/*/attempts');
    if (failure.status === 503) {
      await page.getByRole('button', { name: 'Retry same request' }).click();
      await expect(page.getByRole('dialog')).not.toBeVisible();
    } else await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  }
  // Read-only agent pages and all administrative workflows use the real endpoints.
  await page.goto(`${frontend}/app/outreach/campaigns`);
  await expect(page.getByRole('heading', { name: 'Campaigns', exact: true })).toBeVisible();
  await page.getByRole('link', { name: '12-month Fixed Deposit Promo', exact: true }).click();
  await page.getByRole('tab', { name: 'My results', exact: true }).click();
  await expect(page.getByText(/0 — compliant/)).toBeVisible();
  await admin.goto(`${frontend}/app/outreach/admin/campaigns`);
  await admin.getByRole('link', { name: 'New campaign', exact: true }).click();
  await admin.getByLabel('Name', { exact: true }).fill('Gateway acceptance campaign');
  await admin.getByLabel('End date', { exact: true }).fill('2099-12-31');
  await admin.getByRole('button', { name: 'Create draft', exact: true }).click();
  await expect(admin.getByRole('heading', { name: 'Edit campaign', exact: true })).toBeVisible();
  await admin.getByLabel('Description', { exact: true }).fill('Updated through the real frontend');
  await admin.getByRole('button', { name: 'Save campaign', exact: true }).click();
  await admin.getByRole('button', { name: 'Activate', exact: true }).click();
  await admin.getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(admin.getByRole('button', { name: 'Pause', exact: true })).toBeVisible();
  await admin.getByRole('button', { name: 'Pause', exact: true }).click();
  await expect(admin.getByRole('button', { name: 'Activate', exact: true })).toBeVisible();
  await admin.getByRole('button', { name: 'End', exact: true }).click();
  await admin.getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(admin.getByRole('button', { name: 'Activate', exact: true })).toHaveCount(0);
  await admin.goto(`${frontend}/app/outreach/admin/closures`);
  await admin.getByLabel('Client ID to close').fill(tan);
  await admin.getByRole('button', { name: 'Close outreach', exact: true }).click();
  const closureResult = admin.locator('section').filter({ has: admin.getByRole('heading', { name: 'Closure result', exact: true }) });
  await expect(closureResult).toBeVisible();
  const closure = await closureResult.getByRole('button').nth(1).getAttribute('title');
  await admin.getByLabel('Client ID to reopen').fill(tan);
  await admin.getByLabel('Closure ID', { exact: true }).fill(closure);
  await admin.getByLabel('Reason for reopening').fill('Acceptance test correction');
  await admin.getByRole('button', { name: 'Reopen closure', exact: true }).click();
  await expect(admin.getByText(/Reopened /)).toBeVisible();
  await admin.goto(`${frontend}/app/outreach/admin/demo`);
  await admin.getByRole('button', { name: 'Run nightly evaluation now' }).click();
  await expect(admin.getByText(/Processed/)).toBeVisible();
  await admin.getByRole('button', { name: 'Reset demo data', exact: true }).click();
  await admin.getByRole('button', { name: 'Confirm reset', exact: true }).click();
  await expect(admin.getByRole('dialog')).not.toBeVisible();
  expect(errors).toEqual([]);
  console.log(
    'PASS: all live routes, four demo stories, admin campaign lifecycle/closures/demo, real idempotent replay, problem parsing, desktop/mobile UI',
  );
} finally {
  await reset();
  await browser.close();
}
