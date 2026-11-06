import { expect, openClient, signIn, test, users } from './fixtures';

const sgToday = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore' }).format(new Date());

test('an agent follows up from Overview: emails one client, records another as reached, then snoozes one on the board', async ({
  page,
}) => {
  await signIn(page, users.agent);
  // Overview's card shows one due column at a time, starting with the most pressing.
  const tabs = page.getByRole('radiogroup', { name: 'Follow-ups by due date' });
  const overdue = page.getByRole('list', { name: 'Overdue follow-ups' });
  const today = page.getByRole('list', { name: 'Today follow-ups' });
  await expect(tabs.getByRole('radio', { name: /^Overdue/ })).toHaveAttribute('aria-checked', 'true');

  await overdue.getByRole('button', { name: /Amelia Tan/ }).click();
  const amelia = page.getByRole('dialog', { name: 'Follow up with Amelia Tan' });
  await expect(amelia.getByText('Promised to send the home loan repricing comparison.')).toBeVisible();
  await expect(amelia.getByRole('region', { name: 'Remember about Amelia' })).toContainText('Best reached after 6pm');
  await amelia.getByRole('radio', { name: 'Email' }).click();
  await expect(amelia.getByText('amelia.tan@example.sg')).toBeVisible();
  await expect(amelia.getByLabel('Subject')).toHaveValue('Following up');
  await amelia.getByLabel('Subject').fill('Your home loan repricing comparison');
  await amelia.getByRole('button', { name: 'Send and save' }).click();
  await expect(page.getByText('Sent to amelia.tan@example.sg from your Gmail. Followed up with Amelia Tan.')).toBeVisible();
  await expect(amelia).toBeHidden();
  await expect(overdue.getByRole('button', { name: /Amelia Tan/ })).toHaveCount(0);

  await tabs.getByRole('radio', { name: /^Today/ }).click();
  await today.getByRole('button', { name: /Marcus Tan/ }).click();
  const marcus = page.getByRole('dialog', { name: 'Follow up with Marcus Tan' });
  await expect(marcus.getByText('Check the new card terminal is working for his shop.')).toBeVisible();
  await expect(marcus.getByRole('radio', { name: 'Reached them' })).toBeChecked();
  await marcus.getByLabel('Note (optional)').fill('Terminal fine now.');
  await marcus.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText('Followed up with Marcus Tan.')).toBeVisible();
  await expect(today.getByRole('button', { name: /Marcus Tan/ })).toHaveCount(0);

  await page.getByRole('complementary', { name: 'Primary' }).getByRole('link', { name: 'Client Memory' }).click();
  await expect(page).toHaveURL(/\/app\/follow-ups$/);
  const week = page.locator('[data-follow-up-board]').getByRole('region', { name: 'This week' });
  await week.getByRole('button', { name: /Charlotte Lee/ }).click();
  const charlotte = page.getByRole('dialog', { name: 'Follow up with Charlotte Lee' });
  await charlotte.getByRole('button', { name: 'Snooze' }).click();
  await charlotte.getByRole('button', { name: 'Next week' }).click();
  await expect(page.getByText('Snoozed until next week.')).toBeVisible();
  await expect(week.getByRole('button', { name: /Charlotte Lee/ })).toHaveCount(0);
});

test('Follow-ups shows each client once with their reasons, and books a callback through Outreach', async ({ page }) => {
  await signIn(page, users.agent);
  await page.goto('/app/follow-ups');
  await expect(page.getByRole('heading', { name: 'Client Memory', exact: true })).toBeVisible();
  const board = page.locator('[data-follow-up-board]');
  for (const column of ['Overdue', 'Today', 'This week']) await expect(board.getByRole('region', { name: column })).toBeVisible();
  await expect(board.getByRole('region', { name: 'Anytime' })).toHaveCount(0);
  // Amelia has an overdue note and more this week, but shows once.
  await expect(board.getByRole('button', { name: /Amelia Tan/ })).toHaveCount(1);

  await board
    .getByRole('region', { name: 'Today' })
    .getByRole('button', { name: /Grace Lim/ })
    .click();
  const panel = page.getByRole('dialog', { name: 'Follow up with Grace Lim' });
  await expect(panel.getByText(/Callback · today/)).toBeVisible();
  await panel.getByRole('radio', { name: 'Call back later' }).click();
  await expect(panel.getByLabel('Call back on')).not.toHaveValue('');
  await panel.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText(/^Callback with Grace Lim booked for /)).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test('a note with a remind-me date for today shows on Overview and the calendar', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await page.getByRole('tab', { name: /Notes/ }).click();
  await page.getByLabel('New note').fill('Ask about the Japan trip photos.');
  await page.getByLabel('Remind me on (optional)').fill(sgToday());
  await page.getByRole('button', { name: 'Save note' }).click();
  await expect(
    page
      .getByRole('list', { name: 'Notes' })
      .getByText(/^Remind me /)
      .first(),
  ).toBeVisible();

  await page.getByRole('navigation').getByRole('link', { name: 'Overview' }).click();
  await page
    .getByRole('list', { name: / follow-ups$/ })
    .getByRole('button', { name: /Amelia Tan/ })
    .first()
    .click();
  await expect(page.getByRole('dialog', { name: 'Follow up with Amelia Tan' }).getByText('Ask about the Japan trip photos.')).toBeVisible();
  await page.keyboard.press('Escape');
  await page.getByRole('navigation').getByRole('link', { name: 'Calendar' }).click();
  await expect(page.getByRole('region', { name: 'Selected day' }).getByText('Ask about the Japan trip photos.')).toBeVisible();
});

test('a note reminder marked reached shows as done on the calendar, and a new remind-me date brings it back', async ({ page }) => {
  await signIn(page, users.agent);
  const tabs = page.getByRole('radiogroup', { name: 'Follow-ups by due date' });
  await tabs.getByRole('radio', { name: /^Today/ }).click();
  await page
    .getByRole('list', { name: 'Today follow-ups' })
    .getByRole('button', { name: /Marcus Tan/ })
    .click();
  const marcus = page.getByRole('dialog', { name: 'Follow up with Marcus Tan' });
  await expect(marcus.getByRole('radio', { name: 'Reached them' })).toBeChecked();
  await marcus.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText('Followed up with Marcus Tan.')).toBeVisible();

  // The calendar keeps the reminder on its day, marked done.
  await page.getByRole('navigation').getByRole('link', { name: 'Calendar' }).click();
  const day = page.getByRole('region', { name: 'Selected day' });
  const reminder = day.getByRole('listitem').filter({ hasText: 'Check the new card terminal' });
  await expect(reminder).toContainText('Note reminder · Done');

  // Giving the note a new remind-me date opens the reminder again.
  const tomorrow = new Date(Date.now() + 86_400_000).toLocaleDateString('en-CA', { timeZone: 'Asia/Singapore' });
  await openClient(page, 'Marcus Tan');
  await page.getByRole('tab', { name: /Notes/ }).click();
  const note = page.getByRole('list', { name: 'Notes' }).getByRole('listitem').filter({ hasText: 'Check the new card terminal' });
  await note.getByRole('button', { name: 'Edit' }).click();
  await note.getByLabel('Remind me on (optional)').fill(tomorrow);
  await note.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(note.getByRole('button', { name: 'Edit' })).toBeVisible();

  await page.goto('/app/follow-ups');
  await expect(
    page
      .locator('[data-follow-up-board]')
      .getByRole('region', { name: 'This week' })
      .getByRole('button', { name: /Marcus Tan/ }),
  ).toBeVisible();
});

test('without Gmail connected an email cannot be sent and points to Connected apps', async ({ page }) => {
  await signIn(page, users.otherAgent);
  await page
    .getByRole('list', { name: /follow-ups$/ })
    .getByRole('button')
    .first()
    .click();
  const panel = page.getByRole('dialog');
  await panel.getByRole('radio', { name: 'Email' }).click();
  await expect(panel.getByText('Gmail is not connected')).toBeVisible();
  await expect(panel.getByRole('link', { name: 'Open Connected apps' })).toHaveAttribute('href', '/app/profile/connected-apps');
  await expect(panel.getByRole('button', { name: 'Send and save' })).toBeDisabled();
});

test('a follow-up panel closes when the dimmed page beside it is clicked, not only its cross', async ({ page }) => {
  await signIn(page, users.agent);
  await page
    .getByRole('list', { name: 'Overdue follow-ups' })
    .getByRole('button', { name: /Amelia Tan/ })
    .click();
  const panel = page.getByRole('dialog', { name: 'Follow up with Amelia Tan' });
  await expect(panel).toBeVisible();

  // Inside the panel does nothing: it is the page outside it that closes it.
  await panel.getByText('Why now').click();
  await expect(panel).toBeVisible();
  await page.mouse.click(8, 300);
  await expect(panel).toBeHidden();
});
