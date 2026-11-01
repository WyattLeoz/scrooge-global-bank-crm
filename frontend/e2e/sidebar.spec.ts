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

test('holding Option shows a number on each tab, and Option+number opens it', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 800 });
  await signIn(page, users.agent);
  const sidebar = page.getByRole('complementary', { name: 'Primary' });
  const caseDesk = sidebar.getByRole('link', { name: 'Smart Case Desk' });
  await expect(caseDesk).toHaveAttribute('aria-keyshortcuts', /^Alt\+3 /);
  await page.keyboard.down('Alt');
  await expect(sidebar.locator('kbd').filter({ hasText: /^3$/ })).toHaveCSS('opacity', '1');
  await page.keyboard.press('Digit3');
  await page.keyboard.up('Alt');
  await expect(page).toHaveURL(/\/app\/cases\/inbox$/);
  await expect(sidebar.locator('kbd').first()).toHaveCSS('opacity', '0');

  // Typing in a field keeps Option+digit for the characters it makes there. The URL changes before the inbox replaces the
  // overview, whose meeting prompts have their own Debrief buttons, so wait for the inbox and take the top bar's by exact name.
  await expect(page.getByRole('heading', { name: 'Request inbox' })).toBeVisible();
  await page.getByRole('button', { name: 'Debrief', exact: true }).click();
  await page.getByRole('dialog').getByRole('radio', { name: 'Type notes' }).click();
  await page.getByRole('dialog').getByLabel('What did you talk about?').focus();
  await page.keyboard.press('Alt+Digit1');
  await expect(page).toHaveURL(/\/app\/cases\/inbox$/);
});

test('dragging a tab reorders it without opening it, the numbers follow, and the order is kept until reset', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 800 });
  await signIn(page, users.agent);
  const sidebar = page.getByRole('complementary', { name: 'Primary' });
  const workspace = sidebar.getByRole('list').first();
  const memory = await sidebar.getByRole('link', { name: 'Client Memory' }).boundingBox();
  const calendar = await sidebar.getByRole('link', { name: 'Calendar' }).boundingBox();
  if (!memory || !calendar) throw new Error('Tabs are not visible');
  await page.mouse.move(memory.x + memory.width / 2, memory.y + memory.height / 2);
  await page.mouse.down();
  await page.mouse.move(memory.x + memory.width / 2, memory.y + memory.height / 2 - 10, { steps: 3 });
  await page.mouse.move(calendar.x + calendar.width / 2, calendar.y + calendar.height / 2 - 4, { steps: 8 });
  await page.mouse.up();

  await expect(page).toHaveURL(/\/app$/);
  await expect(workspace.getByRole('link')).toHaveText(['Overview', 'Client Memory', 'Calendar', 'Smart Case Desk', 'Clients20']);
  await expect(sidebar.getByRole('link', { name: 'Client Memory' })).toHaveAttribute('aria-keyshortcuts', /^Alt\+2 /);

  await page.reload();
  await expect(workspace.getByRole('link').nth(1)).toHaveText('Client Memory');
  await sidebar.getByRole('button', { name: 'Reset tab order' }).click();
  await expect(workspace.getByRole('link').nth(1)).toHaveText('Calendar');
  await expect(sidebar.getByRole('button', { name: 'Reset tab order' })).toHaveCount(0);
});

test('a tab moves with Option+Shift+arrow, and Space on a focused tab no longer picks it up', async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 800 });
  await signIn(page, users.agent);
  const sidebar = page.getByRole('complementary', { name: 'Primary' });
  const workspace = sidebar.getByRole('list').first();
  await sidebar.getByRole('link', { name: 'Clients' }).focus();
  await page.keyboard.press('Alt+Shift+ArrowUp');
  await expect(workspace.getByRole('link').nth(2)).toHaveText(/^Clients/);
  await expect(sidebar.getByText('Clients moved to 3 of 5 in Workspace.')).toBeAttached();
  await expect(sidebar.getByRole('link', { name: 'Clients' })).toBeFocused();
  await expect(page).toHaveURL(/\/app$/);

  // Space is for scrolling: it must not start a hidden move that then swallows every click on the page.
  await sidebar.getByRole('link', { name: 'Smart Case Desk' }).click();
  await expect(page).toHaveURL(/\/app\/cases\/inbox$/);
  await page.keyboard.press('Space');
  await page.getByRole('link', { name: 'Priority rules' }).click();
  await expect(page).toHaveURL(/\/app\/cases\/priority-rules$/);
  await expect(workspace.getByRole('link').nth(2)).toHaveText(/^Clients/);
});
