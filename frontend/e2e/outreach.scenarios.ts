import { test, expect, signIn, users } from './fixtures';
const amelia = '6be302d5-0a47-4b51-afa9-2a2f20c92d7c';
const siti = 'c83884a9-e5eb-4b7c-a61d-7116c34992b4';
const fd = 'ca000000-0000-4000-8000-000000000001';
export function outreachScenarios() {
  test('Follow-ups shows callbacks from Outreach, and a follow-up links to the client’s contact history', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Siti Aminah/ })).toBeVisible();
    await expect(board.getByRole('region', { name: 'Today' }).getByRole('button', { name: /Grace Lim/ })).toBeVisible();
    // Maya booked a callback with Benjamin Chua before he moved to another Agent; he is not her client, so it stays off.
    await expect(board.getByRole('button', { name: /Benjamin Chua/ })).toHaveCount(0);
    await board.getByRole('button', { name: /Siti Aminah/ }).click();
    const history = page
      .getByRole('dialog', { name: 'Follow up with Siti Aminah' })
      .getByRole('link', { name: 'Contact history', exact: true });
    await expect(history).toHaveAttribute('href', `/app/clients/${siti}?tab=contacts`);
    await history.click();
    await expect(page.getByRole('tab', { name: 'Contact history' })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByText('Asked to call back after her shift ends.').filter({ visible: true })).toBeVisible();
  });
  test('a client page shows contact history in its own tab, and the old outreach page is gone', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto(`/app/clients/${amelia}?tab=contacts`);
    await expect(page.getByRole('tab', { name: 'Contact history' })).toHaveAttribute('aria-selected', 'true');
    await expect(page.getByText('Talked through the home loan repricing. Will send a comparison.').filter({ visible: true })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Outreach history' })).toHaveCount(0);
    await page.goto(`/app/outreach/clients/${amelia}`);
    await expect(page).toHaveURL(/\/app$/);
  });
  test('a contact is recorded from the client’s contact history under the same rules, and refused once they said no', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto(`/app/clients/${amelia}?tab=contacts`);
    const record = page.getByRole('button', { name: 'Record a contact' });
    const panel = page.getByRole('dialog', { name: /with Amelia Tan$/ });

    await record.click();
    await panel.getByRole('radio', { name: 'No answer' }).check();
    await panel.getByLabel('Note (optional)').fill('E2E: tried from her page');
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel).not.toBeVisible();
    await expect(page.getByText('E2E: tried from her page').filter({ visible: true })).toBeVisible();

    // A second outbound contact today needs the daily limit acknowledged, as on Follow-ups.
    await record.click();
    await panel.getByRole('radio', { name: "Don't contact again" }).check();
    await expect(panel.getByText('Outreach closes contact with this client.')).toBeVisible();
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel.getByText(/Already contacted today/)).toBeVisible();
    await panel.getByRole('button', { name: 'Save anyway' }).click();
    await expect(panel).not.toBeVisible();

    await record.click();
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel.getByText('This contact cannot be recorded')).toBeVisible();
    await expect(panel.getByText(/Client was closed to outreach on/)).toBeVisible();
    await expect(panel.getByRole('button', { name: 'Save anyway' })).toHaveCount(0);
  });
  test('soft rules require acknowledgment, and the contact completes the callback', async ({ page }) => {
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await board.getByRole('button', { name: /Siti Aminah/ }).click();
    const panel = page.getByRole('dialog', { name: 'Follow up with Siti Aminah' });
    await panel.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(panel.getByText('Contact rules')).toBeVisible();
    await expect(panel.getByText(/Contacted 4 times in the last 30 days/)).toBeVisible();
    await panel.getByRole('button', { name: 'Save anyway' }).click();
    await expect(panel).not.toBeVisible();
    await expect(board.getByRole('button', { name: /Siti Aminah/ })).toHaveCount(0);
  });
  test('when Outreach cannot be reached, follow-ups still show without callbacks', async ({ page }) => {
    // Serve the outreach client with a merged board and a queue that always fail, as if the service were down. The app
    // then reads each source itself, as it did before the merged board.
    await page.route('**/src/api/outreach.ts*', async (route) => {
      const response = await route.fetch();
      const down = "() => Promise.reject(new Error('Engagement & Outreach is unavailable'))";
      const body = `${await response.text()}\noutreach.queue = ${down};\noutreach.followUps = ${down};\n`;
      await route.fulfill({ response, body });
    });
    await signIn(page, users.agent);
    const overdue = page.getByRole('list', { name: 'Overdue follow-ups' });
    await expect(page.getByText("Callbacks can't be loaded right now.")).toBeVisible();
    await expect(overdue.getByRole('button', { name: /Amelia Tan/ })).toBeVisible();
    await expect(overdue.getByRole('button', { name: /Siti Aminah/ })).toHaveCount(0);

    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(page.getByText("Callbacks can't be loaded right now.")).toBeVisible();
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Amelia Tan/ })).toBeVisible();
    await expect(board.getByRole('region', { name: 'Today' }).getByRole('button', { name: /Marcus Tan/ })).toBeVisible();
    // A callback client can still appear for another reason, such as a birthday.
    // Losing Outreach removes callback reasons, not those clients' other reminders.
    await expect(board.getByText('Callback', { exact: true })).toHaveCount(0);
  });
  test('Follow-ups come from the merged board, so a queue that fails no longer hides callbacks', async ({ page }) => {
    await page.route('**/src/api/outreach.ts*', async (route) => {
      const response = await route.fetch();
      const body = `${await response.text()}
const merged = outreach.followUps;
outreach.followUps = () => { window.__boardReads = (window.__boardReads ?? 0) + 1; return merged(); };
outreach.queue = () => Promise.reject(new Error('the board must not read the queue itself'));
`;
      await route.fulfill({ response, body });
    });
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Siti Aminah/ })).toBeVisible();
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Amelia Tan/ })).toBeVisible();
    await expect(page.getByText("Callbacks can't be loaded right now.")).toHaveCount(0);
    expect(await page.evaluate(() => (window as unknown as { __boardReads?: number }).__boardReads ?? 0)).toBeGreaterThan(0);
  });
  test('a source the merged board could not read is named, and the rest still show', async ({ page }) => {
    // As the service answers when Client Management's reminders are down: no client memory reasons, callbacks kept.
    await page.route('**/src/api/outreach.ts*', async (route) => {
      const response = await route.fetch();
      const body = `${await response.text()}
const merged = outreach.followUps;
outreach.followUps = () => merged().then((board) => ({
  ...board,
  unavailable: [...board.unavailable, 'REMINDERS'],
  items: board.items
    .map((item) => ({ ...item, reasons: item.reasons.filter((r) => r.kind === 'CALLBACK') }))
    .filter((item) => item.reasons.length > 0),
}));
`;
      await route.fulfill({ response, body });
    });
    await signIn(page, users.agent);
    await page.goto('/app/follow-ups');
    const board = page.locator('[data-follow-up-board]');
    await expect(page.getByText(/Some follow-ups can't be loaded right now \(birthdays, notes, promises/)).toBeVisible();
    await expect(board.getByRole('region', { name: 'Overdue' }).getByRole('button', { name: /Siti Aminah/ })).toBeVisible();
    await expect(board.getByRole('button', { name: /Amelia Tan/ })).toHaveCount(0);
  });
  test('campaigns, check-in workflows and Outreach admin tools are not in the app', async ({ page }) => {
    await signIn(page, users.admin);
    await expect(page.getByRole('link', { name: 'Team', exact: true })).toBeVisible();
    await expect(page.getByRole('link', { name: /Campaign Admin|Check-in workflows|Campaigns|Outreach Closures/ })).toHaveCount(0);
    for (const gone of [
      '/app/outreach/admin/campaigns',
      '/app/outreach/admin/workflows',
      '/app/outreach/admin/closures',
      '/app/outreach/admin/demo',
      `/app/outreach/campaigns/${fd}`,
    ]) {
      await page.goto(gone);
      await expect(page).toHaveURL(/\/app$/);
    }
  });
}
