import { expect, signIn, test, users } from './fixtures';

test('the sidebar collapses to icons, stays collapsed, and keeps every link reachable by name', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 800 });
  await signIn(page, users.agent);
  const sidebar = page.getByRole('complementary', { name: 'Primary' });
  await page.getByRole('button', { name: 'Collapse sidebar' }).click();
  await expect.poll(async () => (await sidebar.boundingBox())?.width).toBe(64);
  await expect(sidebar.getByText('Client Memory', { exact: true })).toBeHidden();
  await sidebar.getByRole('link', { name: 'Client Memory' }).click();
  await expect(page).toHaveURL(/\/app\/follow-ups$/);

  await page.reload();
  await expect(page.getByRole('button', { name: 'Expand sidebar' })).toBeVisible();
  await page.getByRole('button', { name: 'Expand sidebar' }).click();
  await expect.poll(async () => (await sidebar.boundingBox())?.width).toBe(256);
  await expect(sidebar.getByText('Client Memory', { exact: true })).toBeVisible();
});

test('on a phone the menu is a full drawer whatever the wide-screen setting, and there is no specialist view', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 800 });
  await signIn(page, users.agent);
  await page.getByRole('button', { name: 'Collapse sidebar' }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole('button', { name: 'Open navigation' }).click();
  const sidebar = page.getByRole('complementary', { name: 'Primary' });
  await expect(sidebar.getByText('Smart Case Desk', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: /Collapse sidebar|Expand sidebar/ })).toBeHidden();

  await page.goto('/app/specialist');
  await expect(page).toHaveURL(/\/app$/);
  await page.goto('/app/cases/inbox');
  await expect(page.getByRole('link', { name: 'Specialist' })).toHaveCount(0);
});
