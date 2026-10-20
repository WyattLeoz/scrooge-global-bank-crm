import { expect, openClient, signIn, test, users } from './fixtures';

test('an Agent can filter seeded client transactions and open a transaction', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await page.getByRole('tab', { name: 'Transactions', exact: true }).click();
  const rows = page.getByRole('table', { name: 'Transactions', exact: true }).locator('tbody tr');
  await expect(rows).toHaveCount(36);
  await page.getByLabel('Type', { exact: true }).selectOption('DEPOSIT');
  await expect(rows).toHaveCount(18);
  await page.getByLabel('Status', { exact: true }).selectOption('COMPLETED');
  await expect(rows).toHaveCount(6);
  await rows.first().getByRole('link', { name: 'View', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/transactions\/[0-9a-f-]+$/);
  await expect(page.getByRole('heading', { name: 'DEPOSIT', exact: true })).toBeVisible();
  await expect(page.getByText('DEMO_CORE_BANKING').first()).toBeVisible();
});
