import { expect, openClient, signIn, test, users } from './fixtures';

const sgToday = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore' }).format(new Date());

test('an agent sends a drafted email from a reminder, snoozes one and marks one done', async ({ page }) => {
  await signIn(page, users.agent);
  const overdue = page.getByRole('region', { name: 'Overdue' });
  const today = page.getByRole('region', { name: 'Today' });
  const comingUp = page.getByRole('region', { name: 'Coming up' });
  await expect(overdue.getByText('Promised to send the home loan repricing comparison.')).toBeVisible();
  await expect(comingUp.getByRole('link', { name: 'Charlotte Lee' })).toBeVisible();
  await expect(comingUp.getByText(/Turns 55 · CPF Retirement Account is set up/)).toBeVisible();

  const amelia = overdue.getByRole('listitem').filter({ hasText: 'Amelia Tan' });
  await amelia.getByRole('button', { name: 'Draft email' }).click();
  const dialog = page.getByRole('dialog', { name: 'Email Amelia Tan' });
  await expect(dialog.getByText('amelia.tan@example.sg')).toBeVisible();
  await expect(dialog.getByLabel('Subject')).toHaveValue('Following up');
  await expect(dialog.getByRole('complementary', { name: 'Remember about Amelia' })).toContainText('Best reached after 6pm');
  await dialog.getByLabel('Subject').fill('Your home loan repricing comparison');
  await dialog.getByRole('button', { name: 'Send from Gmail' }).click();
  await expect(page.getByText('Sent to amelia.tan@example.sg from your Gmail. Reminder marked done.')).toBeVisible();
  await expect(page.getByText('Promised to send the home loan repricing comparison.')).toHaveCount(0);

  const charlotte = comingUp.getByRole('listitem').filter({ hasText: 'Charlotte Lee' });
  await charlotte.getByRole('button', { name: 'Snooze' }).click();
  await charlotte.getByRole('button', { name: 'Next week' }).click();
  await expect(comingUp.getByRole('link', { name: 'Charlotte Lee' })).toHaveCount(0);

  const marcus = today.getByRole('listitem').filter({ hasText: 'Check the new card terminal' });
  await marcus.getByRole('button', { name: 'Done' }).click();
  await expect(page.getByText('Check the new card terminal is working for his shop.')).toHaveCount(0);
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
  await expect(page.getByRole('region', { name: 'Today' }).getByText('Ask about the Japan trip photos.')).toBeVisible();
  await page.getByRole('navigation').getByRole('link', { name: 'Calendar' }).click();
  await expect(page.getByRole('region', { name: 'Selected day' }).getByText('Ask about the Japan trip photos.')).toBeVisible();
});

test('without Gmail connected the draft cannot be sent and points to Connected apps', async ({ page }) => {
  await signIn(page, users.otherAgent);
  await page.getByRole('region', { name: 'Today' }).getByRole('button', { name: 'Draft email' }).first().click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByText('Gmail is not connected')).toBeVisible();
  await expect(dialog.getByRole('link', { name: 'Open Connected apps' })).toHaveAttribute('href', '/app/profile/connected-apps');
  await expect(dialog.getByRole('button', { name: 'Send from Gmail' })).toBeDisabled();
});
