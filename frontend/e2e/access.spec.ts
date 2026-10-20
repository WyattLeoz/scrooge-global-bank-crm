import { expect, expectNoIdentitySelector, expectRedirectedToSignIn, test } from './fixtures';

// Anonymous access-control coverage. These run against the static-host harness with the shipped
// runtime configuration, so they assert the guard behaviour every protected route shares.
//
// Authenticated staff journeys (create client, invite a colleague, approve verification) run in the
// seeded environment through real provider sign-in and are tracked separately — do not replace them
// with mocked/dropdown assertions (see services/client-management/docs/TEST-SCENARIOS.md, Task 7).

test.describe('anonymous access control', () => {
  for (const path of ['/app', '/app/clients', '/app/team', '/app/audit', '/app/profile', '/app/security']) {
    test(`${path} sends an anonymous visitor to sign-in`, async ({ page }) => {
      await page.goto(path);
      await expectRedirectedToSignIn(page);
      await expectNoIdentitySelector(page);
    });
  }

  test('the root path lands on the protected application and then sign-in', async ({ page }) => {
    await page.goto('/');
    await expectRedirectedToSignIn(page);
  });

  test('the sign-in screen offers no role selector, user picker or preset identity control', async ({ page }) => {
    await page.goto('/sign-in');
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await expect(page.getByRole('combobox')).toHaveCount(0);
    await expectNoIdentitySelector(page);
  });
});
