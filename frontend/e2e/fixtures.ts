import { test as base, expect, type Page } from '@playwright/test';

// Every test gets a fresh browser context, so the mock database in localStorage
// starts from the seed and the session in sessionStorage starts signed out.

export const users = {
  root: 'daniel.ong@precisionledger.sg',
  admin: 'alex.lee@precisionledger.sg',
  agent: 'maya.lim@precisionledger.sg',
  otherAgent: 'weijie.koh@precisionledger.sg',
  pending: 'sofia.rahman@precisionledger.sg',
  disabled: 'hannah.goh@precisionledger.sg',
} as const;

export async function submitCredentials(page: Page, email: string, password = 'demo-password') {
  await page.goto('/login');
  await page.getByLabel('Work email').fill(email);
  await page.getByLabel('Password').fill(password);
  await page.getByRole('button', { name: 'Continue' }).click();
}

export async function signIn(page: Page, email: string) {
  await submitCredentials(page, email);
  await page.getByLabel('Six-digit code').fill('123456');
  await page.getByRole('button', { name: 'Verify' }).click();
  await page.waitForURL('**/app');
}

export async function openClient(page: Page, name: string) {
  await page.goto('/app/clients');
  await page.getByRole('link', { name }).first().click();
  await expect(page.getByRole('heading', { name, exact: true })).toBeVisible();
}

export const test = base.extend<{ pageErrors: string[] }>({
  pageErrors: [
    async ({ page }, use) => {
      const errors: string[] = [];
      page.on('pageerror', (e) => errors.push(e.message));
      await use(errors);
      expect(errors, 'uncaught errors in the page').toEqual([]);
    },
    { auto: true },
  ],
});

export { expect };
