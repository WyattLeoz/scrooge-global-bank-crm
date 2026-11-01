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
  await dialog.getByRole('radio', { name: 'Type notes' }).click();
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

test('from anywhere, Debrief asks for the client, then the agent speaks their notes', async ({ page }) => {
  await signIn(page, users.agent);
  await page.getByRole('button', { name: 'Debrief', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Add to client memory' });
  await expect(dialog.getByRole('radio', { name: 'Speak' })).toHaveAttribute('aria-checked', 'true');
  await expect(dialog.getByRole('button', { name: 'Start speaking' })).toBeDisabled();
  await dialog.getByLabel('Which client?').selectOption({ label: 'Amelia Tan' });
  // Once the client is chosen the dialog is theirs.
  const memory = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await expect(memory).toBeVisible();

  // The mock workspace has no speech service; it plays scripted words instead of using the microphone.
  await memory.getByRole('button', { name: 'Start speaking' }).click();
  await expect(memory.getByText(/Listening · 0:0\d · press to stop/)).toBeVisible();
  await expect(memory.getByText(/by Friday/)).toBeVisible();
  await memory.getByRole('button', { name: 'Stop speaking' }).click();
  const said = memory.getByLabel('What you said (fix any word it misheard)');
  await expect(said).toHaveValue(/Her daughter Rachel is getting married in March\./);
  await said.fill(`${await said.inputValue()} She prefers WhatsApp to calls.`);

  await memory.getByRole('button', { name: 'Find what to remember' }).click();
  await expect(memory.getByRole('region', { name: "Moments in Amelia's life" }).getByRole('listitem')).toHaveCount(3);
  await expect(memory.getByRole('region', { name: 'What you promised' }).getByRole('listitem')).toHaveCount(1);
  await memory.getByRole('button', { name: 'Save 4 to memory' }).click();
  await expect(page.getByText("Saved 4 to Amelia's memory.")).toBeVisible();
});

test("on a client's own page, Add to memory opens on Speak and the top-bar Debrief is not shown", async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await expect(page.getByRole('button', { name: 'Debrief', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Add to memory' }).click();
  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await expect(dialog.getByRole('radio', { name: 'Speak' })).toHaveAttribute('aria-checked', 'true');
  await expect(dialog.getByLabel('Which client?')).toHaveCount(0);
});

test('a meeting with a client that just ended asks for a debrief, and goes once the notes are read', async ({ page }) => {
  await signIn(page, users.agent);
  const prompts = page.getByRole('region', { name: 'Meetings to debrief' });
  // The mock call ended an hour ago, which is yesterday just after midnight in Singapore.
  await expect(prompts).toContainText(/Catch-up call with Amelia Tan ended (1 hour ago|yesterday at \d\d:\d\d)/);
  await prompts.getByRole('button', { name: 'Debrief Catch-up call with Amelia Tan' }).click();
  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await dialog.getByRole('radio', { name: 'Type notes' }).click();
  await dialog.getByLabel('What did you talk about?').fill('Her fixed deposit matures on 12 December.');
  await dialog.getByRole('button', { name: 'Find what to remember' }).click();

  await expect(dialog.getByRole('region', { name: "Moments in Amelia's life" }).getByRole('listitem')).toHaveCount(1);
  // The prompt goes as soon as the notes are read, and the dialog stays with what was found.
  await expect(prompts).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Save 1 to memory' }).click();
  await expect(page.getByText("Saved 1 to Amelia's memory.")).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Coming up with clients' })).toBeVisible();
  await expect(prompts).toHaveCount(0);
});

test('nothing to add puts a debrief prompt away for good', async ({ page }) => {
  await signIn(page, users.agent);
  const prompts = page.getByRole('region', { name: 'Meetings to debrief' });
  await prompts.getByRole('button', { name: 'Nothing to add from Catch-up call with Amelia Tan' }).click();
  await expect(prompts).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Coming up with clients' })).toBeVisible();
  await expect(prompts).toHaveCount(0);
});

test('the agent sends the AI notetaker to a Google Meet call once the client agreed, and can take it out', async ({ page }) => {
  await signIn(page, users.agent);
  // The mock check-in started minutes ago on Google Meet, so it is the first meeting and opens with its brief.
  const meeting = page.getByRole('listitem').filter({ hasText: 'Card limit check-in' });
  const notetaker = meeting.getByRole('region', { name: 'AI notetaker' });
  await expect(notetaker.getByRole('button', { name: 'Send notetaker' })).toBeDisabled();
  await notetaker.getByRole('checkbox', { name: /agreed to the AI notetaker joining this call/ }).check();
  await notetaker.getByRole('button', { name: 'Send notetaker' }).click();

  await expect(notetaker.getByRole('status')).toHaveText('The notetaker is joining the call.');
  await expect(meeting.getByText('Notetaker on')).toBeVisible();
  await notetaker.getByRole('button', { name: 'Take it out' }).click();
  await expect(notetaker).toContainText('You took the notetaker out of the call.');
  await expect(notetaker.getByRole('checkbox', { name: /agreed to the AI notetaker/ })).not.toBeChecked();
  await expect(notetaker.getByRole('button', { name: 'Send it again' })).toBeDisabled();
});

test('the notetaker is offered only for Google Meet calls, from 15 minutes before they start', async ({ page }) => {
  await signIn(page, users.agent);
  await page.getByRole('button', { name: /Portfolio review/ }).click();
  const review = page.getByRole('listitem').filter({ hasText: 'Portfolio review' });
  await expect(review.getByRole('region', { name: 'AI notetaker' })).toContainText(
    'You can send it to this Google Meet call from 15 minutes before it starts (Tomorrow, 09:45).',
  );
  await page.getByRole('button', { name: /Fixed deposit renewal/ }).click();
  const renewal = page.getByRole('listitem').filter({ hasText: 'Fixed deposit renewal' });
  await expect(renewal.getByText('Due by then').or(renewal.getByText('Last contact'))).toBeVisible();
  await expect(renewal.getByRole('region', { name: 'AI notetaker' })).toHaveCount(0);
});

test("the notetaker's transcript of a call that ended opens ready to read, and goes once debriefed", async ({ page }) => {
  await signIn(page, users.agent);
  const prompts = page.getByRole('region', { name: 'Meetings to debrief' });
  await prompts.getByRole('button', { name: "Read the notetaker's transcript of Catch-up call with Amelia Tan" }).click();

  const dialog = page.getByRole('dialog', { name: "Add to Amelia's memory" });
  await expect(dialog.getByRole('radio', { name: 'Meeting transcript' })).toHaveAttribute('aria-checked', 'true');
  await expect(dialog.getByText("The AI notetaker's transcript of this meeting.")).toBeVisible();
  await expect(dialog.getByLabel('Transcript')).toHaveValue(/<v Amelia Tan>Lovely, thank you\. And my son Ethan starts university/);
  await expect(dialog.getByLabel('Which speaker are you?')).toHaveValue('Maya Lim');
  await dialog.getByRole('button', { name: 'Find what to remember' }).click();

  await expect(dialog.getByRole('region', { name: "Moments in Amelia's life" }).getByRole('listitem')).toHaveCount(1);
  await expect(dialog.getByRole('region', { name: 'Problems to open as cases' }).getByRole('listitem')).toHaveCount(1);
  await expect(prompts).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Coming up with clients' })).toBeVisible();
  await expect(prompts).toHaveCount(0);
});
