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
    await expect(page.getByText('must confirm the code from My Profile')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Enter code' })).toHaveCount(0);

    const requestId = await page.evaluate(() => {
      const key = Object.keys(localStorage).find((k) => k.startsWith('precision-ledger-email-change:'))!;
      return (JSON.parse(localStorage.getItem(key)!) as { requestId: string }).requestId;
    });
    await page.evaluate(() => sessionStorage.clear());
    await signIn(page, users.otherAgent);

    await page.goto('/app/profile');
    await page.getByLabel('Request ID').fill(requestId);
    await page.getByLabel('Verification code').fill('24681357');
    await page.getByRole('button', { name: 'Confirm', exact: true }).click();
    await expect(page.getByText('Email change accepted')).toBeVisible();
    await expect(page.getByText('weijie.koh+new@precisionledger.sg')).toBeVisible();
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
    await page.getByRole('button', { name: 'Start' }).nth(1).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Start handover' }).click();
    await expect(page.getByText('Promotion handover in progress')).toBeVisible();

    await page.getByRole('button', { name: 'Complete', exact: true }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Complete promotion' }).click();
    await expect(page.getByRole('dialog').getByText(/still owns \d+ client record/)).toBeVisible();
  });
});
