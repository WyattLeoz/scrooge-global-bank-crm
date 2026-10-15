import { expect, openClient, signIn, test, users } from './fixtures';

test('a profile edit appears in client activity with before and after values', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Charlotte Lee');
  await page.getByRole('link', { name: 'Edit Details' }).click();
  await page.getByLabel('Address').fill('2 Raffles Place, #10-01');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Client profile saved.')).toBeVisible();

  await page.getByRole('tab', { name: /Activity/ }).click();
  const update = page.getByRole('row').filter({ hasText: 'Updated client profile' }).first();
  await expect(update.getByText('Address', { exact: true })).toBeVisible();
  await expect(update.getByText('1 Raffles Place, #44-01')).toBeVisible();
  await expect(update.getByText('2 Raffles Place, #10-01')).toBeVisible();
});

test('an administrator sees the decrypted entry for a client audit event', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/audit');
  await page.getByRole('row').filter({ hasText: 'CLIENT_VERIFIED' }).first().getByRole('link').first().click();

  await expect(page.getByRole('heading', { name: 'Client audit log entry' })).toBeVisible();
  await expect(page.getByText('Verification Status|Lifecycle|NRIC')).toBeVisible();
  await expect(page.getByText('UNVERIFIED|INACTIVE|', { exact: true })).toBeVisible();
  await expect(page.getByRole('rowheader', { name: 'Verification Status' })).toBeVisible();
});
