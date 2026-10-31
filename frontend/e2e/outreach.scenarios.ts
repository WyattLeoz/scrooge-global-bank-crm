import type { Page } from '@playwright/test';
import { test, expect, signIn, users } from './fixtures';
const amelia = '6be302d5-0a47-4b51-afa9-2a2f20c92d7c';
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
  test('Follow-ups shows callbacks from Outreach, and a follow-up links to the client’s contact history', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Siti Aminah/ })).toBeVisible();
    await expect(board.getByRole('region', { name: 'Today' }).getByRole('button', { name: /Marcus Lim/ })).toBeVisible();
    await board.getByRole('button', { name: /Siti Aminah/ }).click();
    await expect(
      page.getByRole('dialog', { name: 'Follow up with Siti Aminah' }).getByRole('link', { name: 'Contact history', exact: true }),
    ).toHaveAttribute('href', `/app/clients/${siti}?tab=contacts`);
  });
  test('a client page shows contact history in its own tab, and the old outreach page is gone', async ({ page }) => {
    await signIn(page, users.agent);
    await page.evaluate(async () => {
      const apiPath = '/src/api/outreach.ts';
      const { outreach } = await import(apiPath);
      outreach.attempts = async () => ({
        items: [
          {
            attemptId: 'attempt-1',
            occurredAt: '2026-10-20T02:00:00Z',
            recordedAt: '2026-10-20T02:00:00Z',
            agentId: 'agent',
            direction: 'OUTBOUND',
            channel: 'PHONE',
            purpose: 'RELATIONSHIP',
            outcome: 'CONNECTED',
            notes: 'Talked through the home loan repricing',
            ruleOverrides: [],
            backdated: false,
          },
        ],
        page: { page: 0, size: 10, totalElements: 1, totalPages: 1, hasNext: false, hasPrevious: false },
      });
    });
    await go(page, `/app/clients/${amelia}?tab=contacts`);
    await expect(page.getByRole('tab', { name: 'Contact history' })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByText('Talked through the home loan repricing').filter({ visible: true })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Outreach history' })).toHaveCount(0);
    await page.goto(`/app/outreach/clients/${amelia}`);
    await expect(page).toHaveURL(/\/app$/);
  });
  test('soft rules require acknowledgment', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    await page
      .locator('[data-follow-up-board]')
      .getByRole('button', { name: /Siti Aminah/ })
      .click();
    const panel = page.getByRole('dialog', { name: 'Follow up with Siti Aminah' });
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel.getByText('Contact rules')).toBeVisible();
    await panel.getByRole('button', { name: 'Save anyway' }).click();
    await expect(panel).not.toBeVisible();
  });
  test('campaigns, check-in workflows and Outreach admin tools are not in the app', async ({ page }) => {
    await signIn(page, users.admin);
    await expect(page.getByRole('link', { name: 'Team', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Campaign Admin|Check-in workflows|Campaigns|Outreach Closures/ })).toHaveCount(0);
    for (const gone of [
      '/app/outreach/admin/campaigns',
      '/app/outreach/admin/workflows',
      '/app/outreach/admin/closures',
      '/app/outreach/admin/demo',
      `/app/outreach/campaigns/${fd}`,
    ]) {
      await page.goto(gone);
      await expect(page).toHaveURL(/\/app$/);
    }
  });
}
