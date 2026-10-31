import { expect, signIn, test, users } from './fixtures';

test.describe('as an agent', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, users.agent);
  });

  for (const path of ['/app/team', '/app/audit']) {
    test(`${path} explains the role restriction`, async ({ page }) => {
      await page.goto(path);
      await expect(page.getByText('This area is not available to your role')).toBeVisible();
    });
  }
});

test.describe('as an admin', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, users.admin);
  });

  test('invites an agent but cannot invite an admin', async ({ page }) => {
    await page.goto('/app/team/invite');
    await expect(page.getByText('Only the root administrator can invite administrators.')).toBeVisible();
    await page.getByLabel('First name').fill('Lucas');
    await page.getByLabel('Last name').fill('Tay');
    await page.getByLabel('Work email').fill('lucas.tay@precisionledger.sg');
    await page.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.getByText('Invitation accepted for processing')).toBeVisible();
  });

  test('disables and re-enables an agent', async ({ page }) => {
    await page.goto('/app/team');
    await page
      .getByRole('link', { name: /Wei Jie Koh/ })
      .first()
      .click();
    await page.getByRole('button', { name: 'Disable', exact: true }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Disable user' }).click();
    await expect(page.getByText('Re-enable user')).toBeVisible();

    await page.getByRole('button', { name: 'Enable', exact: true }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Enable user' }).click();
    await expect(page.getByText('Disable user').first()).toBeVisible();
  });

  test('cannot manage another admin', async ({ page }) => {
    await page.goto('/app/team');
    await page
      .getByRole('link', { name: /Farid Ismail/ })
      .first()
      .click();
    await expect(page.getByText('Only the root administrator can manage other administrators.')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Disable', exact: true })).toHaveCount(0);
  });

  test('an email change is confirmed by the target user, not the admin', async ({ page }) => {
    await page.goto('/app/team');
    await page
      .getByRole('link', { name: /Wei Jie Koh/ })
      .first()
      .click();
    await page.getByRole('button', { name: 'Start' }).first().click();
    await page.getByRole('dialog').getByLabel('New email').fill('weijie.koh+new@precisionledger.sg');
    await page.getByRole('dialog').getByRole('button', { name: 'Send verification code' }).click();
    await expect(page.getByText(/confirms it from their Profile/)).toBeVisible();
    await expect(page.getByRole('button', { name: 'Enter code' })).toHaveCount(0);

    await page.evaluate(() => sessionStorage.clear());
    await signIn(page, users.otherAgent);

    // Profile links to the confirmation page, which already knows the request: no IDs to copy.
    await page.goto('/app/profile');
    await expect(page.getByText('Your email is changing to weijie.koh+new@precisionledger.sg')).toBeVisible();
    await page.getByRole('link', { name: 'Confirm new email', exact: true }).click();
    await page.getByLabel('Verification code', { exact: true }).fill('24681357');
    await page.getByRole('button', { name: 'Verify new email', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Email change submitted', exact: true })).toBeVisible();
  });

  test('the audit log records the disable and opens an event', async ({ page }) => {
    await page.goto('/app/team');
    await page
      .getByRole('link', { name: /Wei Jie Koh/ })
      .first()
      .click();
    await page.getByRole('button', { name: 'Disable', exact: true }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Disable user' }).click();
    await expect(page.getByText('Re-enable user')).toBeVisible();

    await page.goto('/app/audit');
    await expect(page.getByText('USER_DISABLED').first()).toBeVisible();
    await page
      .getByRole('link', { name: /\d{4}-\d{2}-\d{2}/ })
      .first()
      .click();
    await expect(page.getByText(/This event is read-only/)).toBeVisible();
  });
});

test.describe('as the root admin', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, users.root);
  });

  test('promotion is blocked while the agent still owns clients', async ({ page }) => {
    await page.goto('/app/team');
    await page
      .getByRole('link', { name: /Maya Lim/ })
      .first()
      .click();
    await page.getByRole('button', { name: 'Start handover', exact: true }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Confirm', exact: true }).click();
    await expect(page.getByRole('status').filter({ hasText: /Handover in progress · \d+ clients? still to hand over/ })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Complete promotion', exact: true })).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Transfer remaining clients', exact: true })).toBeEnabled();
  });
});
