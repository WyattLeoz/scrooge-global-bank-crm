import { expect, openClient, signIn, test, users } from './fixtures';

test.beforeEach(async ({ page }) => {
  await signIn(page, users.agent);
});

test('registry filters to inactive clients', async ({ page }) => {
  await page.goto('/app/clients?status=inactive');
  await expect(page.getByRole('link', { name: /Rahul Krishnan/ }).first()).toBeVisible();
  await expect(page.getByRole('link', { name: /Amelia Tan/ })).toHaveCount(0);
});

test('an NRIC matching the birth year verifies and activates the client', async ({ page }) => {
  await openClient(page, 'Rahul Krishnan');
  await page.getByRole('button', { name: 'Verify Client' }).click();
  const check = page.getByRole('button', { name: 'Check NRIC' });
  await expect(check).toBeDisabled();
  await page.getByLabel('NRIC').fill('s7412345g');
  await check.click();
  await expect(page.getByText('Identity Verified')).toBeVisible();
  await page.getByRole('tab', { name: /Profile/ }).click();
  await expect(page.getByText('S****345G')).toBeVisible();
});

test('an NRIC for another birth year rejects the client, who can be verified again', async ({ page }) => {
  await openClient(page, 'Rahul Krishnan');
  await page.getByRole('button', { name: 'Verify Client' }).click();
  await page.getByLabel('NRIC').fill('S9012345I');
  await page.getByRole('button', { name: 'Check NRIC' }).click();
  await expect(page.getByText('Verification rejected', { exact: true })).toBeVisible();
  await expect(page.getByText(/does not match the date of birth on file/).first()).toBeVisible();

  await page.getByRole('button', { name: 'Verify Client' }).click();
  await page.getByLabel('NRIC').fill('S7412345G');
  await page.getByRole('button', { name: 'Check NRIC' }).click();
  await expect(page.getByText('Identity Verified')).toBeVisible();
});

test('a malformed NRIC cannot be submitted', async ({ page }) => {
  await openClient(page, 'Rahul Krishnan');
  await page.getByRole('button', { name: 'Verify Client' }).click();
  await page.getByLabel('NRIC').fill('F1234567N');
  await page.getByLabel('NRIC').blur();
  await expect(page.getByText(/starting with S or T/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Check NRIC' })).toBeDisabled();
});

test('creating a client runs local validation before submitting', async ({ page }) => {
  await page.goto('/app/clients/new');
  await page.getByRole('button', { name: 'Create client' }).click();
  await expect(page.getByText('First name must be 2–50 characters.')).toBeVisible();
  await expect(page.getByText('Singapore postal codes are six digits.')).toBeVisible();
  await expect(page.getByLabel('First name')).toBeFocused();
});

test('creating a client succeeds and starts inactive', async ({ page }) => {
  await page.goto('/app/clients/new');
  await fillNewClient(page, 'nora.test@example.sg', '+6590000001');
  await page.getByRole('button', { name: 'Create client' }).click();
  await expect(page.getByText('Nora Tester created.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Verify Client' })).toBeVisible();
});

test('creating a client with a duplicate email shows the server conflict', async ({ page }) => {
  await page.goto('/app/clients/new');
  await fillNewClient(page, 'amelia.tan@example.sg', '+6590000002');
  await page.getByRole('button', { name: 'Create client' }).click();
  await expect(page.getByText('Conflicting record')).toBeVisible();
});

test('editing a client saves the new address', async ({ page }) => {
  await openClient(page, 'Charlotte Lee');
  await page.getByRole('link', { name: 'Edit Details' }).click();
  await page.getByLabel('Address').fill('2 Raffles Place, #10-01');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Client profile saved.')).toBeVisible();
  await page.getByRole('tab', { name: /Profile/ }).click();
  await expect(page.getByText('2 Raffles Place, #10-01')).toBeVisible();
});

test('a client with no accounts can be deleted', async ({ page }) => {
  await openClient(page, 'Grace Lim');
  await page.getByRole('button', { name: 'Delete Client Record' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete client' }).click();
  await expect(page.getByText('Grace Lim was deleted.')).toBeVisible();
  await expect(page).toHaveURL(/\/app\/clients$/);
  await expect(page.getByRole('link', { name: /Grace Lim/ })).toHaveCount(0);
});

test('a client with accounts cannot be deleted', async ({ page }) => {
  await openClient(page, 'Charlotte Lee');
  await page.getByRole('button', { name: 'Delete Client Record' }).click();
  await expect(page.getByText(/still has 2 account records/)).toBeVisible();
  await expect(page.getByRole('dialog').getByRole('button', { name: 'Delete client' })).toBeDisabled();
});

test("an agent cannot open another agent's client", async ({ page }) => {
  await page.goto('/app/clients');
  await expect(page.getByRole('link', { name: /Benjamin Chua/ })).toHaveCount(0);
});

async function fillNewClient(page: import('@playwright/test').Page, email: string, phone: string) {
  await page.getByLabel('First name').fill('Nora');
  await page.getByLabel('Last name').fill('Tester');
  await page.getByLabel('Date of birth').fill('1990-05-05');
  await page.getByLabel('Gender').selectOption('Female');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Phone number').fill(phone);
  await page.getByLabel('Address').fill('1 Test Street');
  await page.getByLabel('Postal code').fill('123456');
}
