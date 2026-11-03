import { expect, signIn, test, users } from './fixtures';

test.setTimeout(60_000);

test('an Admin asks the lake, sees how the answer was found, and follows up', async ({ page }) => {
  await signIn(page, users.admin);
  await page.getByRole('link', { name: 'Ask the Lake' }).click();
  await expect(page.getByRole('heading', { name: 'Ask the Lake' })).toBeAttached();

  const box = page.getByRole('combobox', { name: 'Question for the lake' });
  await box.fill('which cli');
  const suggestion = page.getByRole('option', { name: /charged the same amount twice/ });
  await expect(suggestion).toBeVisible();
  await box.press('ArrowDown');
  await box.press('Enter');

  const log = page.getByRole('log', { name: 'Conversation' });
  await expect(log).toContainText('4 clients');
  await expect(log.getByRole('cell', { name: 'client_ee35e2ee58c07c4e' }).first()).toBeVisible();
  await log.getByText(/How it got this: 1 query/).click();
  await expect(log.locator('pre').first()).toContainText('FROM transactions');

  await log.getByRole('button', { name: 'How much money do those duplicate charges add up to?' }).click();
  await expect(log.getByText('Lake agent')).toHaveCount(2);

  await page.getByRole('button', { name: 'New conversation' }).click();
  await page.getByRole('button', { name: 'Which clients were charged the same amount twice within 10 minutes?' }).first().click();
  await expect(log.getByText('From cache')).toBeVisible();
  await log.getByRole('button', { name: 'Not helpful' }).click();
  await expect(page.getByText(/will not be reused/)).toBeVisible();
});

test('case numbers in an answer link to their cases', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/lake');
  const box = page.getByRole('combobox', { name: 'Question for the lake' });
  await box.fill('Which disputes have been open longest?');
  await box.press('Enter');

  const log = page.getByRole('log', { name: 'Conversation' });
  await expect(log.getByRole('link', { name: 'CASE-2026-1001' }).first()).toHaveAttribute('href', '/app/cases/CASE-2026-1001');
  await log.getByText(/How it got this: 1 query/).click();
  await expect(log.getByRole('cell', { name: 'CASE-2026-1004' }).getByRole('link')).toHaveAttribute('href', '/app/cases/CASE-2026-1004');
});

test('an Agent cannot open the lake', async ({ page }) => {
  await signIn(page, users.agent);
  await expect(page.getByRole('link', { name: 'Ask the Lake' })).toHaveCount(0);
  await page.goto('/app/lake');
  await expect(page.getByText(/Access restricted/i)).toBeVisible();
});
