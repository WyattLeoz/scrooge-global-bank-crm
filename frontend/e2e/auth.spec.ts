import type { Page } from '@playwright/test';
import { expect, signIn, submitCredentials, test, users } from './fixtures';

/** Signs in from the sign-in page already open, keeping whatever return path it holds. */
async function completeSignIn(page: Page, email: string) {
  await page.getByLabel('Work email').fill(email);
  await page.getByLabel('Password').fill('demo-password');
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByLabel('Six-digit code').fill('123456');
  await page.getByRole('button', { name: 'Verify' }).click();
}

test.describe('sign-in', () => {
  test('active user signs in with password and TOTP, then signs out', async ({ page }) => {
    await signIn(page, users.agent);
    await expect(page.getByText('Good', { exact: false }).first()).toBeVisible();

    await page.getByRole('button', { name: 'Log out' }).click();
    await expect(page.getByText('You have signed out')).toBeVisible();
    await page.goto('/app/clients');
    await expect(page).toHaveURL(/\/login/);
  });

  test('disabled user is refused', async ({ page }) => {
    await submitCredentials(page, users.disabled);
    await expect(page.getByRole('alert')).toHaveText(/cannot sign in/);
    await expect(page.getByLabel('Six-digit code')).toHaveCount(0);
  });

  test('unknown email is refused with the same generic message', async ({ page }) => {
    await submitCredentials(page, 'nobody@precisionledger.sg');
    await expect(page.getByRole('alert')).toHaveText(/Incorrect email or password/);
  });

  test('protected pages redirect to sign-in and return afterwards', async ({ page }) => {
    await page.goto('/app/clients');
    await expect(page).toHaveURL(/\/login/);
    await page.getByLabel('Work email').fill(users.agent);
    await page.getByLabel('Password').fill('demo-password');
    await page.getByRole('button', { name: 'Continue' }).click();
    await page.getByLabel('Six-digit code').fill('123456');
    await page.getByRole('button', { name: 'Verify' }).click();
    await expect(page).toHaveURL(/\/app\/clients$/);
  });

  test('a saved page the next role cannot open is not where it lands', async ({ page }) => {
    await page.goto('/app/follow-ups');
    await expect(page).toHaveURL(/\/login/);
    await completeSignIn(page, users.admin);
    await expect(page).toHaveURL(/\/app$/);
    await expect(page.getByText('This area is not available to your role')).toHaveCount(0);
  });

  test('after an Agent signs out of Follow-ups, an Admin signing in lands on the overview', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    await page.getByRole('button', { name: 'Log out' }).click();
    await expect(page.getByText('You have signed out')).toBeVisible();

    await completeSignIn(page, users.admin);
    await expect(page).toHaveURL(/\/app$/);
    await expect(page.getByText('This area is not available to your role')).toHaveCount(0);
  });

  test('pending user onboards by setting a password and enrolling TOTP', async ({ page }) => {
    await submitCredentials(page, users.pending);
    await expect(page.getByRole('heading', { name: 'Set your password' })).toBeVisible();

    await page.getByLabel('New password', { exact: true }).fill('short');
    await page.getByLabel('Confirm new password').fill('short');
    await page.getByRole('button', { name: 'Set password' }).click();
    await expect(page.getByRole('alert')).toHaveText(/does not meet every rule/);

    await page.getByLabel('New password', { exact: true }).fill('Demo-Password-123!');
    await page.getByLabel('Confirm new password').fill('Precision-Ledger-2026?');
    await page.getByRole('button', { name: 'Set password' }).click();
    await expect(page.getByRole('alert')).toHaveText(/do not match/);

    await page.getByLabel('New password', { exact: true }).fill('Demo-Password-123!');
    await page.getByLabel('Confirm new password').fill('Demo-Password-123!');
    await page.getByRole('button', { name: 'Set password' }).click();
    await expect(page.getByRole('heading', { name: 'Set up your authenticator' })).toBeVisible();

    await page.getByLabel('Six-digit code').fill('654321');
    await page.getByRole('button', { name: 'Verify' }).click();
    await page.waitForURL('**/app');
  });
});

test.describe('password reset', () => {
  test('rejects a wrong code, then resets with the right one', async ({ page }) => {
    await page.goto('/login');
    await page.getByRole('link', { name: 'Forgot password?' }).click();
    await expect(page.getByRole('heading', { name: 'Reset password' })).toBeVisible();
    await page.getByLabel('Work email').fill(users.agent);
    await page.getByRole('button', { name: 'Send reset code' }).click();
    await expect(page.getByRole('heading', { name: 'Check your email' })).toBeVisible();

    await page.getByRole('link', { name: 'I have a code' }).click();
    await expect(page.getByLabel('Work email')).toHaveValue(users.agent);
    await page.getByLabel('Reset code').fill('000000');
    await page.getByLabel('New password').fill('a-brand-new-password');
    await page.getByRole('button', { name: 'Reset password' }).click();
    await expect(page.getByRole('link', { name: 'Request a new code' })).toBeVisible();

    await page.getByLabel('Reset code').fill('135790');
    await page.getByRole('button', { name: 'Reset password' }).click();
    await expect(page).toHaveURL(/\/login/);
    await expect(page.getByText('Your password was changed')).toBeVisible();
  });
});
