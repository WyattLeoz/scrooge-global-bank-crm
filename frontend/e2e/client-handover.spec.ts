import { expect, signIn, test, users } from './fixtures';

test('Admin manually reassigns a selected client', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/clients');
  await page.getByRole('link', { name: 'Transfer clients' }).click();
  await page.getByLabel('Current agent').selectOption({ label: 'Maya Lim' });
  await page.getByRole('checkbox', { name: 'Amelia Tan' }).check();
  await page.getByLabel('Receiving agent').selectOption({ label: 'Wei Jie Koh' });
  await page.getByRole('button', { name: 'Review transfer' }).click();
  await page.getByRole('button', { name: 'Confirm transfer' }).click();
  await expect(page.getByText('1 clients reassigned.')).toBeVisible();
  await expect(page.getByRole('checkbox', { name: 'Amelia Tan' })).toHaveCount(0);
});

test("Admin hands over an agent's clients from the agent's page", async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/team/8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e');
  await page.getByRole('link', { name: 'Hand over' }).click();
  await expect(page.getByLabel('Current agent')).toHaveValue('8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e');
  await page.getByRole('checkbox', { name: 'Amelia Tan', exact: true }).check();
  await page.getByLabel('Receiving agent').selectOption({ label: 'Wei Jie Koh' });
  await page.getByRole('button', { name: 'Review transfer' }).click();
  await page.getByRole('button', { name: 'Confirm transfer' }).click();
  await expect(page.getByText('1 clients reassigned.')).toBeVisible();
  await expect(page.getByText(/their open cases are still with/)).toHaveCount(0);
});

test('Root completes a saved promotion handover and demotes the Admin', async ({ page }) => {
  await signIn(page, users.root);
  await page.goto('/app/team/8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e');
  await page.getByRole('button', { name: 'Start handover' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Handover in progress' })).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: 'Transfer remaining clients' }).click();
  await page.getByLabel('Receiving Agent').selectOption({ label: 'Wei Jie Koh' });
  await page.getByRole('button', { name: 'Confirm transfer' }).click();
  await page.getByRole('button', { name: 'Complete promotion' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await page.getByRole('button', { name: 'Demote to Agent' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Demote to Agent' }).click();
  await expect(page.getByRole('button', { name: 'Start handover' })).toBeVisible();
});

test('Admin sorts and filters clients without losing a selection', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/clients/transfers');
  await page.getByLabel('Current agent').selectOption({ label: 'Maya Lim' });
  await page.getByRole('checkbox', { name: 'Amelia Tan', exact: true }).check();
  const names = () => page.getByRole('table').locator('tbody tr td:nth-child(2) p:first-child').allTextContents();
  const ascending = await names();
  expect(ascending).toEqual([...ascending].sort((a, b) => a.localeCompare(b)));
  await page.getByLabel('Sort this page').selectOption('name-desc');
  expect(await names()).toEqual([...ascending].reverse());
  await page.getByLabel('Sort this page').selectOption('id-desc');
  const ids = await page
    .getByRole('table')
    .locator('tbody tr td:nth-child(3) span')
    .evaluateAll((nodes) => nodes.map((node) => node.getAttribute('title')!));
  expect(ids).toEqual([...ids].sort().reverse());
  await page.getByLabel('Client status').selectOption('ACTIVE');
  await expect(page.getByRole('table').locator('tbody tr').first()).toBeVisible();
  await expect.poll(async () => page.getByRole('table').locator('tbody tr td:last-child').allTextContents()).not.toContain('Inactive');
  await page.getByLabel('Client status').selectOption('all');
  await expect(page.getByRole('checkbox', { name: 'Amelia Tan', exact: true })).toBeChecked();
});

test('Select all transfers the entire list even when search hides clients', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/clients/transfers');
  await page.getByLabel('Current agent').selectOption({ label: 'Maya Lim' });
  await page.getByLabel('Receiving agent').selectOption({ label: 'Wei Jie Koh' });
  await page.getByRole('checkbox', { name: /Select all clients/ }).check();
  await page.getByRole('searchbox', { name: 'Search clients to transfer' }).fill('Amelia');
  await page.getByRole('button', { name: 'Review transfer' }).click();
  await expect(page.getByRole('dialog')).toContainText('regardless of search or status filters');
  const description = await page.getByRole('dialog').textContent();
  const transferredCount = Number(description?.match(/all (\d+) clients/)?.[1]);
  expect(transferredCount).toBeGreaterThan(1);
  await page.getByRole('button', { name: 'Confirm transfer' }).click();
  await expect(page.getByText(`${transferredCount} clients reassigned.`)).toBeVisible();
  await page.getByRole('searchbox', { name: 'Search clients to transfer' }).fill('');
  await expect(page.getByText('No clients found', { exact: true })).toBeVisible();
  await expect(page.getByLabel('Current agent')).toHaveValue('8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e');
});

test('clearing all-client selection disables transfer review', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/clients/transfers');
  await page.getByLabel('Current agent').selectOption({ label: 'Maya Lim' });
  await page.getByRole('checkbox', { name: /Select all clients/ }).check();
  await page.getByRole('button', { name: 'Clear selection' }).click();
  await expect(page.getByRole('checkbox', { name: /Select all clients/ })).not.toBeChecked();
  await expect(page.getByRole('button', { name: 'Review transfer' })).toBeDisabled();
});
