import { expect, openClient, signIn, test, users } from './fixtures';

test.beforeEach(async ({ page }) => {
  await signIn(page, users.agent);
});

test('opening an account on a verified client', async ({ page }) => {
  await openClient(page, 'Charlotte Lee');
  await page.getByRole('link', { name: 'Open account' }).first().click();
  await page.getByLabel('Account type').selectOption('Savings');
  await page.getByLabel('Branch ID').fill('SG-TAM-02');
  await page.getByLabel('Initial deposit (SGD)').fill('1500.25');
  await page.getByRole('button', { name: 'Open account' }).click();
  await expect(page.getByRole('heading', { name: 'Savings' })).toBeVisible();
  await expect(page.getByText('S$1,500.25')).toBeVisible();
});

test('an unverified client cannot have accounts opened', async ({ page }) => {
  await openClient(page, 'Rahul Krishnan');
  await expect(page.getByRole('link', { name: 'Open account' })).toHaveCount(0);
});

test('an account without transactions can be deleted', async ({ page }) => {
  await openClient(page, 'Charlotte Lee');
  // Existing demo accounts now all have imported history. A newly opened account has none.
  await page.getByRole('link', { name: 'Open account', exact: true }).first().click();
  await page.getByLabel('Account type').selectOption('Checking');
  await page.getByLabel('Branch ID').fill('SG-TAM-02');
  await page.getByLabel('Initial deposit (SGD)').fill('100');
  await page.getByRole('button', { name: 'Open account', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Checking', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Delete account' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete account' }).click();
  await expect(page.getByText('Account record deleted.')).toBeVisible();
});

test('an account with transaction references cannot be deleted', async ({ page }) => {
  await openClient(page, 'Amelia Tan');
  await page
    .getByRole('row', { name: /Business/ })
    .getByRole('link', { name: 'Manage' })
    .click();
  await page.getByRole('button', { name: 'Delete account' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete account' }).click();
  await expect(page.getByText('Account has transaction references').first()).toBeVisible();
});
