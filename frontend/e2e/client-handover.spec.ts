import { expect, signIn, test, users } from './fixtures';

test('Admin manually reassigns a selected client', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/clients');
  await page.getByLabel('Filter by owning Agent').selectOption({ label: 'Maya Lim (ACTIVE)' });
  await page.getByRole('checkbox', { name: 'Amelia Tan' }).check();
  await page.getByRole('button', { name: 'Reassign selected (1)' }).click();
  await page.getByLabel('Receiving Agent').selectOption({ label: 'Wei Jie Koh' });
  await page.getByRole('button', { name: 'Confirm reassignment' }).click();
  await expect(page.getByText('1 clients reassigned.')).toBeVisible();
  await expect(page.getByRole('checkbox', { name: 'Amelia Tan' })).toHaveCount(0);
});

test('Root completes a saved promotion handover and demotes the Admin', async ({ page }) => {
  await signIn(page, users.root);
  await page.goto('/app/team/8f12a7d3-5c4b-4a2e-9f10-6d7e8a9b049e');
  await page.getByRole('button', { name: 'Start handover' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'BLOCKED' })).toBeVisible();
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
