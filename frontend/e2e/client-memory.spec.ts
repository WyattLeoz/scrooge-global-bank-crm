import { expect, openClient, signIn, test, users } from './fixtures';

const TRANSCRIPT = `WEBVTT

00:00:03.000 --> 00:00:06.000
<v Maya Lim>Good to see you, Amelia. How was Japan?</v>

00:01:10.000 --> 00:01:15.000
<v Amelia Tan>Lovely. And my daughter Rachel is getting married in March!</v>

00:04:45.000 --> 00:04:50.000
<v Maya Lim>Congratulations! I will send you the new FD rates by Friday.</v>
`;

test('an agent keeps what matters from typed notes as dated client notes', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await page.getByRole('button', { name: 'Add to memory' }).click();
  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await dialog
    .getByLabel('What did you talk about?')
    .fill('Coffee at Tiong Bahru. Her fixed deposit matures on 12 December. She prefers WhatsApp to calls.');
  await dialog.getByRole('button', { name: 'Find what to remember' }).click();

  const moments = dialog.getByRole('region', { name: "Moments in Amelia's life" });
  await expect(moments.getByRole('listitem')).toHaveCount(2);
  await expect(moments.getByText('“Her fixed deposit matures on 12 December.”')).toBeVisible();
  await moments.getByRole('listitem').filter({ hasText: 'WhatsApp' }).getByRole('checkbox').uncheck();
  await dialog.getByRole('button', { name: 'Save 1 to memory' }).click();

  await expect(page.getByText("Saved 1 to Amelia's memory.")).toBeVisible();
  await expect(dialog).toBeHidden();
  await page.getByRole('tab', { name: /Notes/ }).click();
  const notes = page.getByRole('list', { name: 'Notes' });
  await expect(notes.getByText(/^Her fixed deposit matures on 12 December \(12 Dec \d{4}\)\./)).toBeVisible();
  await expect(notes.getByText(/WhatsApp/)).toHaveCount(0);
});

test('a meeting transcript is read with the agent choosing their own speaker', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await page.getByRole('button', { name: 'Add to memory' }).click();
  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await dialog.getByRole('radio', { name: 'Meeting transcript' }).click();
  await dialog.locator('input[type=file]').setInputFiles({
    name: 'amelia-catch-up.vtt',
    mimeType: 'text/vtt',
    buffer: Buffer.from(TRANSCRIPT),
  });
  await expect(dialog.getByText('Loaded amelia-catch-up.vtt.')).toBeVisible();
  // Maya Lim is signed in, so she is picked as the speaker who is the agent.
  await expect(dialog.getByLabel('Which speaker are you?')).toHaveValue('Maya Lim');
  await dialog.getByRole('button', { name: 'Find what to remember' }).click();

  await expect(dialog.getByRole('region', { name: "Moments in Amelia's life" })).toContainText('[01:10]');
  const promises = dialog.getByRole('region', { name: 'What you promised' });
  await expect(promises.getByText('[04:45]')).toBeVisible();
  await expect(promises.getByText(/due \d{1,2} \w{3} \d{4}/)).toBeVisible();
  await dialog.getByRole('button', { name: 'Save 2 to memory' }).click();
  await expect(page.getByText("Saved 2 to Amelia's memory.")).toBeVisible();
});

test('nothing is read until there is enough to read, and a transcript needs the agent to pick themselves', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await page.getByRole('button', { name: 'Add to memory' }).click();
  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  const read = dialog.getByRole('button', { name: 'Find what to remember' });
  await expect(read).toBeDisabled();
  await dialog.getByRole('radio', { name: 'Meeting transcript' }).click();
  await dialog.getByLabel('Transcript').fill('Ben Ong: Hello there.\nAmelia Tan: Hi Ben, nice to meet you.');
  await expect(dialog.getByLabel('Which speaker are you?')).toHaveValue('');
  await expect(read).toBeDisabled();
  await dialog.getByLabel('Which speaker are you?').selectOption('Ben Ong');
  await expect(read).toBeEnabled();
});
