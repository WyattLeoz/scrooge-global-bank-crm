import { expect, signIn, test, users } from './fixtures';

test('an Admin opens import runs, sees each outcome, and reads a run’s rejected records and failure', async ({ page }) => {
  await signIn(page, users.admin);
  await page.getByRole('link', { name: 'Import runs' }).click();
  await expect(page.getByRole('heading', { name: 'Import runs' })).toBeVisible();
  const runs = page.getByRole('table', { name: 'Transaction import runs' });
  await expect(runs.getByText('Partially successful')).toBeVisible();
  await expect(runs.getByText('MALFORMED_ENVELOPE')).toBeVisible();

  await runs.getByRole('row').filter({ hasText: 'Partially successful' }).getByRole('link').click();
  await expect(page.getByRole('heading', { name: 'Import run' })).toBeVisible();
  const rejected = page.getByRole('table', { name: 'Rejected records' });
  await expect(rejected.getByText('INVALID_AMOUNT')).toBeVisible();
  await expect(rejected.getByText('UNKNOWN_ACCOUNT')).toBeVisible();

  await page.goBack();
  await runs.getByRole('row').filter({ hasText: 'INTERNAL_FAILURE' }).getByRole('link').click();
  await expect(page.getByRole('heading', { name: 'Failure' })).toBeVisible();
  await expect(page.getByText('Saving to the CRM')).toBeVisible();
  await expect(page.getByText('DataIntegrityViolationException <- PSQLException at ImportPageProcessor.commitPage')).toBeVisible();
  await expect(page.getByText('No rejected records')).toBeVisible();
});

test('an Agent cannot open import runs', async ({ page }) => {
  await signIn(page, users.agent);
  await expect(page.getByRole('link', { name: 'Import runs' })).toHaveCount(0);
  await page.goto('/app/import-runs');
  await expect(page.getByText('This area is not available to your role')).toBeVisible();
});
