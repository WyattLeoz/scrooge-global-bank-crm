import { expect, signIn, test, users } from './fixtures';

test('the registry switches to record cards and the page does not scroll sideways', async ({ page }) => {
  await signIn(page, users.agent);
  await page.goto('/app/clients');
  await expect(page.getByRole('table')).toBeHidden();
  await expect(page.getByRole('link', { name: /Amelia Tan/ }).first()).toBeVisible();

  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  expect(overflow).toBeLessThanOrEqual(0);
});
