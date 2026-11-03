import { expect, openClient, signIn, test, users } from './fixtures';

test('a profile edit appears in client activity with before and after values', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Charlotte Lee');
  await page.getByRole('link', { name: 'Edit client', exact: true }).click();
  await page.getByLabel('Address').fill('2 Raffles Place, #10-01');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Client profile saved.')).toBeVisible();

  await page.getByRole('tab', { name: /Activity/ }).click();
  const update = page.getByRole('row').filter({ hasText: 'Updated client profile' }).first();
  await expect(update.getByText('Address', { exact: true })).toBeVisible();
  await expect(update.getByText('1 Raffles Place, #44-01')).toBeVisible();
  await expect(update.getByText('2 Raffles Place, #10-01')).toBeVisible();
});

test('an administrator sees the decrypted entry for a client audit event', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/audit');
  await page.getByRole('row').filter({ hasText: 'CLIENT_VERIFIED' }).first().getByRole('link').first().click();

  await expect(page.getByRole('heading', { name: 'Client audit log entry' })).toBeVisible();
  await expect(page.getByText('Verification Status|Lifecycle', { exact: true })).toBeVisible();
  await expect(page.getByText('UNVERIFIED|INACTIVE', { exact: true })).toBeVisible();
  await expect(page.getByRole('rowheader', { name: 'Verification Status' })).toBeVisible();
});

for (const action of ['CLIENT_CREATED', 'CLIENT_READ']) {
  test(`a ${action} entry names the Client ID, as in Appendix 2`, async ({ page }) => {
    await signIn(page, users.admin);
    await page.goto('/app/audit');
    // Denied events carry no before-and-after record, so open a successful one.
    await page.getByRole('row').filter({ hasText: action }).filter({ hasText: 'Success' }).first().getByRole('link').first().click();

    await expect(page.getByRole('heading', { name: 'Client audit log entry' })).toBeVisible();
    await expect(page.getByRole('rowheader', { name: 'Client ID' })).toBeVisible();
    await expect(page.getByRole('rowheader', { name: 'First Name' })).toHaveCount(0);
  });
}

test('outreach audit events show their service boundary in the overview, audit list and detail', async ({ page }) => {
  await signIn(page, users.admin);
  const eventId = 'e0600000-0000-4000-8000-000000000001';
  await page.evaluate((id) => {
    const key = 'precision-ledger-mock-db-v2';
    const db = JSON.parse(localStorage.getItem(key) ?? '{}');
    db.audit.unshift({
      eventId: id,
      sourceService: 'ENGAGEMENT_OUTREACH',
      legalEntityId: 'sg',
      actorId: db.users.find((user: { role: string }) => user.role === 'ADMIN').id,
      userId: null,
      clientId: db.clients[0].clientId,
      accountId: null,
      action: 'OUTREACH_ATTEMPT_LOGGED',
      outcome: 'SUCCEEDED',
      reasonCode: null,
      occurredAt: new Date().toISOString(),
      correlationId: 'outreach-audit-source-regression',
    });
    localStorage.setItem(key, JSON.stringify(db));
  }, eventId);
  await page.reload();
  await expect(page.getByRole('link').filter({ hasText: 'OUTREACH_ATTEMPT_LOGGED' }).getByText('engagement-outreach')).toBeVisible();
  await page.goto('/app/audit');
  const row = page.getByRole('row').filter({ hasText: 'OUTREACH_ATTEMPT_LOGGED' });
  await expect(row.getByText('engagement-outreach')).toBeVisible();
  await row.getByRole('link').first().click();
  await expect(page.getByRole('heading', { name: 'Outreach attempt logged', exact: true })).toBeVisible();
  await expect(page.getByText('engagement-outreach', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Client audit log entry' })).toHaveCount(0);
});

test('a transcript the CRM deleted on its own shows System as the actor', async ({ page }) => {
  await signIn(page, users.admin);
  await page.evaluate(() => {
    const key = 'precision-ledger-mock-db-v2';
    const db = JSON.parse(localStorage.getItem(key) ?? '{}');
    db.audit.unshift({
      eventId: 'e0600000-0000-4000-8000-000000000002',
      sourceService: 'CLIENT_REQUEST_CASE_MANAGEMENT',
      legalEntityId: 'sg',
      actorId: 'system',
      userId: null,
      clientId: db.clients[0].clientId,
      accountId: null,
      action: 'CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED',
      outcome: 'SUCCEEDED',
      reasonCode: 'DEBRIEF_ANSWERED',
      occurredAt: new Date().toISOString(),
      correlationId: 'client-memory-purge-actor',
    });
    localStorage.setItem(key, JSON.stringify(db));
  });
  await page.goto('/app/audit');
  const row = page.getByRole('row').filter({ hasText: 'CASE_CLIENT_MEMORY_NOTETAKER_TRANSCRIPT_PURGED' });
  await expect(row.getByText('System', { exact: true })).toBeVisible();
});

test('snoozing a follow-up reason shows on the client activity', async ({ page }) => {
  await signIn(page, users.agent);
  await page.goto('/app/follow-ups');
  const week = page.locator('[data-follow-up-board]').getByRole('region', { name: 'This week' });
  await week.getByRole('button', { name: /Charlotte Lee/ }).click();
  const charlotte = page.getByRole('dialog', { name: 'Follow up with Charlotte Lee' });
  await charlotte.getByRole('button', { name: 'Snooze' }).click();
  await charlotte.getByRole('button', { name: 'Next week' }).click();
  await expect(page.getByText('Snoozed until next week.')).toBeVisible();

  await openClient(page, 'Charlotte Lee');
  await page.getByRole('tab', { name: /Activity/ }).click();
  await expect(page.getByRole('row').filter({ hasText: 'Snoozed a reminder' }).first()).toBeVisible();
});
