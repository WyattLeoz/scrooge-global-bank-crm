/** Opt-in Stage D acceptance. Launched by StageDGatewayIT with two fresh PostgreSQL databases.
 * Identity/session decisions and reassignment are explicit test fixtures; all frontend business
 * requests traverse Vite's existing gateway to the real Client Management/Outreach applications.
 * Never accepts arbitrary user service URLs, resets demo databases or writes token artifacts.
 */
import { chromium, expect as baseExpect } from '@playwright/test';
import { spawn } from 'node:child_process';
import { mkdir, writeFile, open } from 'node:fs/promises';
import { createServer } from 'node:net';
const expect = baseExpect.configure({ timeout: 10000 });
const required = (name) => {
  const value = process.env[name];
  if (!value) throw new Error(`Missing fixture setting ${name}; run StageDGatewayIT`);
  return value;
};
const local = (name) => {
  const value = required(name);
  const u = new URL(value);
  if (u.hostname !== '127.0.0.1' || u.protocol !== 'http:') throw new Error('Fixture must use loopback HTTP');
  return value;
};
const identity = local('STAGE_D_IDENTITY'), source = local('STAGE_D_SOURCE'), outreach = local('STAGE_D_OUTREACH');
const key = required('STAGE_D_KEY');
const [client, deleted] = required('STAGE_D_CLIENTS').split(',');
const [maya, ben, nadia] = required('STAGE_D_AGENTS').split(',');
const directory = '../services/engagement-outreach/target/stage-d-browser';
await mkdir(directory, { recursive: true });
const evidence = [], errors = [];
const control = async (action, body = {}) => {
  const response = await fetch(`${identity}/fixture/${action}`, { method: 'POST', headers: { 'X-Fixture-Key': key }, body: JSON.stringify(body) });
  expect(response.status).toBe(200);
  return response.json();
};
const port = await new Promise((resolve) => {
  const server = createServer();
  server.listen(0, '127.0.0.1', () => { const p = server.address().port; server.close(() => resolve(p)); });
});
const origin = `http://127.0.0.1:${port}`;
const log = await open(`${directory}/gateway.log`, 'w');
const vite = spawn('node', ['node_modules/vite/bin/vite.js', '--host', '127.0.0.1', '--port', String(port), '--strictPort'], {
  env: { ...process.env, VITE_API_MODE: 'gateway', USER_MANAGEMENT_URL: identity, CLIENT_MANAGEMENT_URL: source, OUTREACH_MANAGEMENT_URL: outreach },
  stdio: ['ignore', log.fd, log.fd],
});
let browser;
const record = (name) => { evidence.push(name); console.log(`STAGE D PASS: ${name}`); };
try {
  await expect.poll(async () => { try { return (await fetch(origin)).status; } catch { return 0; } }, { timeout: 30000 }).toBe(200);
  browser = await chromium.launch();
  async function session(subject) {
    const { accessToken } = await control('token', { subject });
    const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
    await context.route('**/runtime-config.json', (route) => route.fulfill({ json: { environment: 'stage-d-isolated-identity-stand-in', apiBaseUrl: '/api', cognitoDomain: '' } }));
    await context.addInitScript(({ accessToken }) => sessionStorage.setItem('precision-ledger-tokens', JSON.stringify({ accessToken, expiresAt: Date.now() + 3600000 })), { accessToken });
    const page = await context.newPage();
    page.setDefaultTimeout(10000);
    page.on('pageerror', (error) => errors.push(error.message));
    const api = async (path, status = 200, options = {}) => {
      const response = await context.request.fetch(`${origin}/api/v1/${path}`, { ...options, headers: { Authorization: `Bearer ${accessToken}`, 'X-CRM-User-Initiated': 'true', ...options.headers } });
      expect(response.status(), `${options.method ?? 'GET'} ${path}: ${await response.text()}`).toBe(status);
      return response;
    };
    return { context, page, api };
  }
  const agent = await session(maya), admin = await session(nadia), other = await session(ben);
  const shot = async (page, name) => page.screenshot({ path: `${directory}/${name}.png`, fullPage: true });
  const anonymous = await browser.newContext();
  for (const path of [`clients/${client}`, 'outreach/me']) {
    expect((await anonymous.request.get(`${origin}/api/v1/${path}`)).status()).toBe(401);
  }
  await anonymous.close();
  // Shared-service profile and client APIs use the same signed human bearer as outreach.
  await agent.api('me'); await agent.api(`clients/${client}`); await agent.api('outreach/me');
  await agent.page.goto(`${origin}/app/clients/${client}`);
  await expect(agent.page.getByRole('heading', { name: 'StageD Reassigned', exact: true })).toBeVisible();
  await expect(agent.page.getByRole('tab', { name: 'Accounts 0', exact: true })).toBeVisible();
  await shot(agent.page, '00-client-management-profile');
  await agent.page.getByRole('link', { name: 'Outreach history', exact: true }).click();
  await expect(agent.page).toHaveURL(new RegExp(`/outreach/clients/${client}$`));
  record('same human session opens real Client Management profile/accounts and follows Outreach history through gateway');
  await admin.page.goto(`${origin}/app/outreach/admin/campaigns/new`);
  await admin.page.getByLabel('Name', { exact: true }).fill('Stage D synthetic lifecycle');
  await admin.page.getByLabel('Kind', { exact: true }).selectOption('LIFECYCLE');
  await admin.page.getByRole('button', { name: 'Create draft', exact: true }).click();
  await expect(admin.page).toHaveURL(/\/admin\/campaigns\/[a-f0-9-]+$/);
  const campaign = admin.page.url().split('/').at(-1);
  await admin.page.getByRole('button', { name: 'Activate', exact: true }).click();
  await admin.page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(admin.page.getByRole('button', { name: 'Pause', exact: true })).toBeVisible();
  await expect(admin.page.getByText('Read-only administrator access. Actions are restricted to Agents.')).toHaveCount(0);
  await expect(admin.page.getByText(/Demo clock:/)).toHaveCount(0);
  await shot(admin.page, '01-campaign-active');
  record('admin creates/activates an entity-scoped campaign with real preview and counts');
  await agent.page.goto(`${origin}/app/outreach`);
  await expect(agent.page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible();
  await expect(agent.page.locator('.outreach-table')).toContainText('StageD');
  await shot(agent.page, '02-agent-queue');
  record('agent queue populated from real Client Management HTTP snapshot');
  async function contact(id, note, lostResponse = false) {
    const deliveries = [];
    if (lostResponse) await agent.page.route(`**/outreach/clients/${id}/attempts`, async (route) => {
      if (route.request().method() !== 'POST') return route.continue();
      deliveries.push({ key: route.request().headers()['idempotency-key'], body: route.request().postData() });
      if (deliveries.length === 1) { expect((await route.fetch()).status()).toBe(201); await route.abort('failed'); }
      else await route.continue();
    });
    await agent.page.goto(`${origin}/app/outreach/clients/${id}`);
    await expect(agent.page.getByRole('heading', { name: /StageD/ })).toBeVisible();
    await agent.page.getByRole('button', { name: 'Log attempt', exact: true }).first().click();
    const dialog = agent.page.getByRole('dialog');
    await dialog.getByLabel('Direction', { exact: true }).selectOption('OUTBOUND');
    await dialog.getByLabel('Channel', { exact: true }).selectOption('BRANCH');
    await dialog.getByLabel('Purpose', { exact: true }).selectOption('RELATIONSHIP');
    await dialog.getByLabel('Campaign', { exact: true }).selectOption(campaign);
    await dialog.getByLabel('Notes', { exact: true }).fill(note);
    if (lostResponse) {
      await dialog.getByRole('button', { name: 'Record attempt', exact: true }).click();
      await expect(dialog.getByRole('button', { name: 'Retry same request', exact: true })).toBeVisible();
    }
    const response = agent.page.waitForResponse((r) => r.url().endsWith(`/clients/${id}/attempts`) && r.request().method() === 'POST');
    await dialog.getByRole('button', { name: lostResponse ? 'Retry same request' : 'Record attempt', exact: true }).click();
    expect((await response).status()).toBe(lostResponse ? 200 : 201);
    if (lostResponse) { expect(deliveries).toHaveLength(2); expect(deliveries[0]).toEqual(deliveries[1]); }
    await expect(dialog).toHaveCount(0);
    await expect(agent.page.getByText(`Notes: ${note}`, { exact: true })).toBeVisible();
    await expect(agent.page.getByRole('heading', { name: 'Timeline', exact: true })).toBeVisible();
    expect((await (await agent.api(`outreach/clients/${id}/attempts`)).json()).items).toHaveLength(1);
  }
  await contact(client, 'Stage D retained reassignment history', true);
  await shot(agent.page, '03-contact-history');
  await contact(deleted, 'Stage D retained deletion history');
  await agent.page.goto(`${origin}/app/outreach`);
  await expect(agent.page.getByText('Contacted this week', { exact: true })).toBeVisible();
  expect((await (await agent.api('outreach/me/summary')).json()).totals.contactedThisWeek).toBe(2);
  record('UI contact logging and lost-response same-key replay commit once and update history, timeline and queue summary');
  await admin.page.goto(`${origin}/app/outreach/admin/campaigns/${campaign}/stats`);
  await expect(admin.page.getByRole('heading', { name: /statistics/i })).toBeVisible();
  expect((await (await admin.api(`outreach/campaigns/${campaign}/stats`)).json()).contacted).toBe(2);
  const updatedQueue = (await (await agent.api('outreach/queue')).json()).items;
  expect(updatedQueue).toHaveLength(2); // Existing rule allows follow-ups within the same campaign.
  for (const item of updatedQueue) {
    expect(item.attemptsUsed).toBe(1);
    expect(item.lastAttemptAt).toBeTruthy();
    expect(item.priority.reasons.some((reason) => reason.code === 'RECENT_CONTACT')).toBe(true);
  }
  await shot(admin.page, '04-campaign-statistics');
  await agent.api('outreach/admin/campaigns', 403);
  record('admin statistics render; agent campaign-administration API remains forbidden');
  // Move ownership through a source-owned fixture invoking Client.transferOwnership under a row lock.
  // This exercises facts propagation, not the separate User Management promotion workflow.
  await control('reassign', { clientId: client, owner: ben });
  await agent.api(`clients/${client}`, 404);
  await agent.api(`outreach/clients/${client}`, 200); // Explicit documented publication delay.
  await other.api(`outreach/clients/${client}`, 404);
  await agent.api(`outreach/clients/${client}/attempts`, 404, { method: 'POST',
    headers: { 'Idempotency-Key': 'stage-d-live-owner-denied' },
    data: { direction: 'INBOUND', channel: 'BRANCH', purpose: 'SERVICE', outcome: 'CONNECTED' } });
  record('reassignment: live source denies old owner immediately; published outreach reads retain prior owner until refresh');
  await agent.page.goto(`${origin}/app/outreach/clients/${client}`);
  await expect(agent.page.getByRole('heading', { name: 'StageD Reassigned', exact: true })).toBeVisible();
  expect((await control('sync')).result).toBe('PUBLISHED');
  await agent.page.getByRole('button', { name: 'Refresh data', exact: true }).click();
  for (const suffix of ['', '/attempts', '/timeline']) {
    await agent.api(`outreach/clients/${client}${suffix}`, 404);
    await other.api(`outreach/clients/${client}${suffix}`, 200);
  }
  await expect(agent.page.getByRole('alert')).toContainText('Client not found');
  await expect(agent.page.getByRole('heading', { name: 'StageD Reassigned', exact: true })).toHaveCount(0);
  await expect(agent.page.getByRole('button', { name: 'Log attempt', exact: true })).toBeDisabled();
  await shot(agent.page, '05-reassignment-revoked');
  await other.page.goto(`${origin}/app/outreach/clients/${client}`);
  await expect(other.page.getByText('Notes: Stage D retained reassignment history', { exact: true })).toBeVisible();
  record('reassignment publication revokes all old-owner reads and transfers access with retained history');
  await agent.api(`clients/${deleted}`, 204, { method: 'DELETE' });
  await agent.api(`outreach/clients/${deleted}`, 200);
  expect((await control('sync')).result).toBe('PUBLISHED');
  for (const suffix of ['', '/attempts', '/timeline']) await agent.api(`outreach/clients/${deleted}${suffix}`, 404);
  await agent.page.goto(`${origin}/app/outreach/clients/${deleted}`);
  await expect(agent.page.getByRole('alert')).toContainText('Client not found');
  await shot(agent.page, '06-deletion-revoked');
  expect((await control('sync')).result).toBe('PUBLISHED');
  await agent.api(`outreach/clients/${deleted}/attempts`, 404);
  record('soft deletion revokes profile/history/timeline after publication and remains denied after a fresh publication');
  // Load a fresh campaign editor before aging the publication so pause/end can be clicked.
  await admin.page.goto(`${origin}/app/outreach/admin/campaigns/${campaign}`);
  await expect(admin.page.getByRole('button', { name: 'Pause', exact: true })).toBeVisible();
  await control('stale');
  await admin.page.getByRole('button', { name: 'Pause', exact: true }).click();
  await expect(admin.page.getByRole('alert').first()).toBeVisible();
  const stale = await other.api('outreach/queue', 503);
  expect(stale.headers()['content-type']).toContain('application/problem+json');
  expect(stale.headers()['retry-after']).toBe('5');
  expect((await stale.json()).code).toBe('client-facts-unavailable');
  await admin.page.getByRole('button', { name: 'End', exact: true }).click();
  const rejectedEnd = admin.page.waitForResponse((r) => r.url().endsWith(`/campaigns/${campaign}/end`));
  await admin.page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  expect((await rejectedEnd).status()).toBe(503);
  await expect(admin.page.getByRole('alert').first()).toContainText('Client data is unavailable or out of date');
  await other.page.goto(`${origin}/app/outreach`);
  await expect(other.page.getByRole('alert').first()).toContainText('Client data is unavailable or out of date');
  await shot(other.page, '07-stale-data');
  await agent.api(`outreach/clients/${deleted}`, 404); // Denial still precedes freshness.
  record('real stale publication rejects queues and pause/end with sanitized 503 and Retry-After; deletion denial remains first');
  expect((await control('sync')).result).toBe('PUBLISHED');
  // Summary and queue each have their own retry control. Recover both real queries.
  const retries = other.page.getByRole('button', { name: 'Retry', exact: true });
  await expect(retries).toHaveCount(2);
  await retries.first().click();
  await expect(retries).toHaveCount(1);
  await retries.first().click();
  await expect(other.page.getByRole('alert')).toHaveCount(0);
  await admin.page.reload();
  await admin.page.getByRole('button', { name: 'Pause', exact: true }).click();
  await expect(admin.page.getByRole('button', { name: 'Activate', exact: true })).toBeVisible();
  await admin.page.getByRole('button', { name: 'End', exact: true }).click();
  await admin.page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(admin.page.getByRole('button', { name: 'End', exact: true })).toHaveCount(0);
  await shot(admin.page, '08-recovered-campaign-ended');
  record('fresh publication recovers UI retry and permits pause/end without recreating clients or history');
  await agent.page.setViewportSize({ width: 390, height: 844 });
  await agent.page.goto(`${origin}/app/outreach`);
  await expect(agent.page.getByRole('heading', { name: 'Today', exact: true })).toBeVisible();
  expect(await agent.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await shot(agent.page, '09-mobile-queue');
  expect(errors).toEqual([]);
  record('mobile gateway queue renders and all browser sessions have no uncaught page errors');
} catch (error) {
  for (const context of browser?.contexts() ?? []) for (const [index, page] of context.pages().entries()) {
    await page.screenshot({ path: `${directory}/failure-${browser.contexts().indexOf(context)}-${index}.png`, fullPage: true }).catch(() => {});
  }
  throw error;
} finally {
  await writeFile(`${directory}/evidence.json`, JSON.stringify({ identity: 'local signed-token/session/authorization stand-ins; not live Cognito', businessServices: 'real Client Management and Outreach via existing Vite gateway', passed: evidence, pageErrors: errors }, null, 2));
  await browser?.close();
  vite.kill('SIGTERM');
  await new Promise((resolve) => { if (vite.exitCode !== null) resolve(); else vite.once('exit', resolve); });
  await log.close();
}
