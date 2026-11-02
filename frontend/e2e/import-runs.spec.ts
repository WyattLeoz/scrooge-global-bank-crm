import { expect, signIn, test, users } from './fixtures';

const FILE_NAME = /^transactions_\d{4}-\d{2}-\d{2}T\d{4}\.csv$/;

test('an Admin opens import runs, sees each file and outcome, and reads a file’s rejected lines', async ({ page }) => {
  await signIn(page, users.admin);
  await page.getByRole('link', { name: 'Import runs' }).click();
  await expect(page.getByRole('heading', { name: 'Import runs' })).toBeVisible();
  const runs = page.getByRole('table', { name: 'Transaction import runs' });
  await expect(runs.getByRole('columnheader')).toHaveText([
    'File',
    'Status',
    'Received (SGT) / Duration',
    'Read · Accepted · Rejected',
    'Size',
  ]);
  await expect(runs.getByText('Skipped')).toBeVisible();
  await expect(runs.getByText('DUPLICATE_FILE')).toBeVisible();
  await expect(runs.getByRole('link', { name: "Couldn't reach the file server" })).toBeVisible();

  const partial = runs.getByRole('row').filter({ hasText: 'Partially successful' }).filter({ hasNotText: 'INTERNAL_FAILURE' });
  const name = (await partial.getByRole('link').textContent()) ?? '';
  expect(name).toMatch(FILE_NAME);
  await partial.getByRole('link').click();
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible();
  await expect(page.getByText('CSV v1')).toBeVisible();
  const rejected = page.getByRole('table', { name: 'Rejected lines' });
  await expect(rejected.getByRole('columnheader')).toHaveText(['Line', 'Transaction ID', 'Field', 'Reason']);
  await expect(rejected.getByRole('row').filter({ hasText: 'MALFORMED_LINE' })).toContainText('15');
  await expect(rejected.getByRole('row').filter({ hasText: 'INVALID_FIELD_FORMAT' })).toContainText('occurred_at');
});

test('an Admin reads why a corrupted file failed, at which line, and how many records its trailer promised', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/import-runs');
  const runs = page.getByRole('table', { name: 'Transaction import runs' });
  await runs.getByRole('row').filter({ hasText: 'RECORD_COUNT_MISMATCH' }).getByRole('link').click();

  const card = (title: string) =>
    page
      .locator('section')
      .filter({ has: page.getByRole('heading', { name: title, exact: true }) })
      .last();
  const failure = card('Failure');
  await expect(failure.getByText('Checking the file')).toBeVisible();
  await expect(failure.getByText('The trailer says 12 records, but the file has 7')).toBeVisible();
  await expect(failure.getByRole('definition').filter({ hasText: /^9$/ })).toBeVisible();
  await expect(card('Records').getByRole('definition').first()).toHaveText('12');
  await expect(page.getByText('No rejected lines')).toBeVisible();

  // The hash is shortened, and its button copies the full value.
  const hash = page.getByRole('button', { name: /^Copy full identifier [0-9a-f]{64}$/ });
  await expect(hash).toBeVisible();
  await expect(hash).toHaveAttribute('title', /^[0-9a-f]{64}$/);
});

test('an Admin sees a connection failure with no file, and a file sent again that was skipped', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/import-runs');
  const runs = page.getByRole('table', { name: 'Transaction import runs' });
  await runs.getByRole('link', { name: "Couldn't reach the file server" }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Import run' })).toBeVisible();
  await expect(page.getByText('Reaching the file server')).toBeVisible();
  await expect(page.getByText('SOURCE_UNAVAILABLE')).toBeVisible();

  await page.goBack();
  await runs.getByRole('row').filter({ hasText: 'Skipped' }).getByRole('link').click();
  await expect(page.getByRole('heading', { name: 'Why it was skipped' })).toBeVisible();
  await expect(page.getByText('Identical to a file already imported')).toBeVisible();
  await expect(page.getByText('The file was skipped, so no lines were read.')).toBeVisible();
});

test('an Agent cannot open import runs', async ({ page }) => {
  await signIn(page, users.agent);
  await expect(page.getByRole('link', { name: 'Import runs' })).toHaveCount(0);
  await page.goto('/app/import-runs');
  await expect(page.getByText('This area is not available to your role')).toBeVisible();
});
