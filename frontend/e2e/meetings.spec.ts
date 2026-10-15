import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import type { Page } from '@playwright/test';
import { expect, openClient, signIn, test, users } from './fixtures';

test.setTimeout(60_000);

async function capture(page: Page, name: string) {
  if (!process.env.SCREENSHOT_DIR) return;
  await expect(page.locator('main .animate-pulse')).toHaveCount(0);
  await expect(page.locator('main')).not.toContainText('Loading…');
  await expect(page.locator('.fixed[aria-live=polite] > div')).toHaveCount(0);
  mkdirSync(process.env.SCREENSHOT_DIR, { recursive: true });
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  await page.screenshot({
    animations: 'disabled',
    path: join(process.env.SCREENSHOT_DIR, `${name}.png`),
    fullPage: (await page.getByRole('dialog').count()) === 0,
  });
}

async function openMeeting(page: Page) {
  await page.goto('/app/meetings');
  await page.getByRole('link', { name: /Quarterly review/ }).click();
  await expect(page.getByRole('heading', { name: /Quarterly review/ })).toBeVisible();
  // Amelia already has earlier chats; start a fresh one so each test begins from an empty conversation.
  // On a narrow screen the history lives behind the Chats button instead of beside the conversation.
  const chats = page.getByRole('button', { name: 'Chats', exact: true });
  if (await chats.isVisible()) await chats.click();
  await page.getByRole('button', { name: 'New chat', exact: true }).click();
  await expect(page.getByText('Get ready for your client meeting')).toBeVisible();
}

test('mock meeting workflow preserves sources, edits, versions and approval across reloads', async ({ page }) => {
  await signIn(page, users.agent);
  await page.getByRole('link', { name: 'Meeting Prep', exact: true }).click();
  await expect(page.getByRole('link', { name: /Quarterly review/ })).toBeVisible();
  await capture(page, '01-meeting-list');
  await page.getByRole('link', { name: 'Connectors', exact: true }).click();
  await expect(page.getByText('Connected', { exact: true })).toHaveCount(3);
  await expect(page.getByText('Not connected', { exact: true })).toHaveCount(1);
  await capture(page, '06-connectors');
  await openMeeting(page);
  await capture(page, '02-chat-empty');
  await page.getByLabel('Message to copilot').fill('What should I know before this meeting?');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByLabel('Message to copilot')).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Preview source: Client email' })).toBeVisible();
  await capture(page, '03-chat-with-sources');
  await page.getByRole('button', { name: 'Preview source: Calendar event' }).click();
  await expect(page.getByRole('dialog')).toContainText('Amelia Tan and Maya Lim');
  await expect(page.getByRole('dialog').getByRole('link', { name: 'Open in Google Calendar' })).toHaveAttribute(
    'href',
    /calendar\.google\.com/,
  );
  await capture(page, '04-source-preview');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('button', { name: 'Prepare meeting brief', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Meeting Brief', exact: true }).first()).toBeVisible();
  const firstVersion = page.url();
  await expect(page.getByText('Ready for review', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Download PDF' })).toBeEnabled();
  await expect(page.getByRole('button', { name: 'Save to Google Docs' })).toBeEnabled();
  await capture(page, '05-meeting-brief');
  await page.getByRole('button', { name: 'Edit', exact: true }).click();
  await page.getByLabel('Document content').fill('Agent edit: confirm the transfer purpose and request proof of address.');
  await capture(page, '07-document-edit');
  await page.getByRole('button', { name: 'Save edit' }).click();
  await expect(page.getByLabel('Document content')).toHaveCount(0);
  await page.getByRole('button', { name: 'Regenerate' }).click();
  await expect(page).not.toHaveURL(firstVersion);
  await expect(page.getByText('Needs review', { exact: true })).toBeVisible();
  const secondVersion = page.url();
  await page.goto(firstVersion);
  await expect(page.getByText('Agent edit: confirm the transfer purpose and request proof of address.')).toBeVisible();
  await page.goto(secondVersion);
  await page.getByRole('button', { name: 'Approve', exact: true }).click();
  await expect(page.getByText('Ready to share', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Edit', exact: true })).toBeDisabled();
  await capture(page, '08-document-approved');
  await page.getByRole('link', { name: 'Back to chat' }).click();
  await expect(page.getByText('Ready to share', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Draft follow-up email', exact: true }).click();
  await expect(page.getByText(/Add the outcomes and commitments/)).toBeVisible();
  await page.getByLabel('Save reply as').last().selectOption('FOLLOW_UP_EMAIL');
  await page.getByRole('button', { name: 'Save draft' }).last().click();
  await page.getByRole('link', { name: /Follow Up Email/ }).click();
  await capture(page, '09-follow-up-draft');
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Follow Up Email', exact: true }).first()).toBeVisible();
});

test('sources open in the tool they came from and follow the connectors', async ({ page }) => {
  await signIn(page, users.agent);
  await openMeeting(page);
  const meetingUrl = page.url();
  await page.getByLabel('Message to copilot').fill('What should I know before this meeting?');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Preview source: Client email' })).toBeVisible();

  const openPreview = async (source: string) => {
    await page.getByRole('button', { name: `Preview source: ${source}` }).click();
    return page.getByRole('dialog');
  };
  const gmail = await openPreview('Client email');
  await expect(gmail).toContainText('Gmail');
  await expect(gmail).toContainText('Re: Quarterly review - proof of address');
  await expect(gmail.getByRole('link', { name: 'Open in Gmail' })).toHaveAttribute('href', /mail\.google\.com/);
  await expect(gmail.getByRole('button', { name: 'Copy link' })).toBeEnabled();
  await page.keyboard.press('Escape');

  const drive = await openPreview('Drive document');
  await expect(drive.getByRole('link', { name: 'Open in Google Drive' })).toHaveAttribute('href', /drive\.google\.com/);
  await page.keyboard.press('Escape');

  // A CRM record has no page of its own, so it opens the client's page in this app.
  const crm = await openPreview('CRM note');
  await expect(crm.getByRole('link', { name: 'Open in Client Management' })).toHaveAttribute('href', /\/app\/clients\//);
  await page.keyboard.press('Escape');

  // Zoom starts unconnected, so its notes are not cited until it is connected.
  await expect(page.getByRole('button', { name: 'Preview source: Zoom meeting notes' })).toHaveCount(0);
  await page.goto('/app/meetings/connectors');
  await page.getByRole('button', { name: 'Connect Zoom', exact: true }).click();
  await page.getByRole('button', { name: 'Allow access' }).click();
  await expect(page.getByRole('button', { name: 'Disconnect Zoom', exact: true })).toBeVisible();
  await page.goto(meetingUrl);
  await page.getByLabel('Message to copilot').fill('Anything from our last call?');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  const zoom = await openPreview('Zoom meeting notes');
  await expect(zoom.getByRole('link', { name: 'Open in Zoom' })).toHaveAttribute('href', /zoom\.us/);
});

test('chat history keeps every conversation and supports new, rename and archive', async ({ page }) => {
  await signIn(page, users.agent);
  await page.goto('/app/meetings');
  await page.getByRole('link', { name: /Portfolio rebalancing - Charlotte Lee/ }).click();
  const rail = page.getByRole('navigation', { name: 'Chat history' });

  // Earlier chats are listed newest first, grouped by day.
  // Anchored: the rename and archive buttons on each row also carry the chat's title in their label.
  await expect(rail.getByRole('button', { name: /^Fixed deposit options/ })).toBeVisible();
  await expect(rail.getByRole('region', { name: 'Today' })).toBeVisible();
  await expect(rail.getByRole('region', { name: 'Previous 7 days' })).toBeVisible();

  // A long chat only draws its latest messages; earlier ones load on request.
  await rail.getByRole('button', { name: /^Savings review/ }).click();
  await expect(page.getByText('Earlier in this chat')).toBeVisible();
  const bubbles = page.getByRole('log').locator('[data-message]');
  const before = await bubbles.count();
  await page.getByRole('button', { name: 'Show earlier messages' }).click();
  expect(await bubbles.count()).toBeGreaterThan(before);
  await expect(page.getByRole('progressbar', { name: 'Chat memory used' })).toBeVisible();

  // A new chat is named after its first question and appears in the history.
  await rail.getByRole('button', { name: 'New chat', exact: true }).click();
  await expect(page.getByText('Get ready for your client meeting')).toBeVisible();
  await page.getByLabel('Message to copilot').fill('Anything new on her deposits?');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(rail.getByRole('button', { name: /^Anything new on her deposits/ })).toBeVisible();

  // Rename, then archive: the chat leaves the history.
  await rail.getByRole('button', { name: /Rename chat Anything new/ }).click();
  await page.getByLabel('Chat title').fill('Deposit check');
  await page.keyboard.press('Enter');
  await expect(rail.getByRole('button', { name: /^Deposit check/ })).toBeVisible();
  await rail.getByRole('button', { name: 'Archive chat Deposit check' }).click();
  await expect(rail.getByRole('button', { name: /Deposit check/ })).toHaveCount(0);
});

test('each client has their own prep and any client can be prepped on demand', async ({ page }) => {
  await signIn(page, users.agent);
  await page.getByRole('link', { name: 'Meeting Prep', exact: true }).click();
  for (const name of ['Amelia Tan', 'Charlotte Lee', 'Nadia Salleh', 'Marcus Tan', 'Aisha Binte Omar', 'Kenji Watanabe']) {
    await expect(page.getByRole('link', { name: new RegExp(`- ${name}`) })).toBeVisible();
  }
  await expect(page.locator('main').getByText(/\b(demo|simulated|unavailable|mock)\b/i)).toHaveCount(0);
  // Charlotte's prep uses Charlotte's context, not Amelia's.
  await page.getByRole('link', { name: /Portfolio rebalancing - Charlotte Lee/ }).click();
  await page.getByRole('button', { name: 'New chat', exact: true }).click();
  await page.getByRole('button', { name: 'Summarise recent activity', exact: true }).click();
  await expect(page.getByText(/short-term fixed deposit/)).toBeVisible();
  await expect(page.getByText(/proof of address/)).toHaveCount(0);

  // A client with no scheduled meeting can still be prepped.
  await page.goto('/app/meetings');
  await page.getByRole('button', { name: 'Start prep for Ethan Wong' }).click();
  await expect(page.getByRole('heading', { name: 'Client prep - Ethan Wong' })).toBeVisible();
  await page.getByRole('button', { name: 'Prepare meeting brief', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Meeting Brief', exact: true }).first()).toBeVisible();
  await expect(page.getByText(/no meeting scheduled yet/)).toBeVisible();
  await page.goto('/app/meetings');
  await expect(page.getByText('Prep in progress')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Open prep for Ethan Wong' })).toBeVisible();
});

test('connectors show brand icons and can be connected and disconnected', async ({ page }) => {
  await signIn(page, users.agent);
  await page.getByRole('link', { name: 'Meeting Prep', exact: true }).click();
  await page.getByRole('link', { name: 'Connectors', exact: true }).click();
  await expect(page.getByText('Connected', { exact: true })).toHaveCount(3);
  await expect(page.getByText('Not connected', { exact: true })).toHaveCount(1);
  await expect(page.getByText(/Connected as maya\.lim@precisionledger\.sg/).first()).toBeVisible();
  await expect(page.locator('main img[src*="zoom"]')).toBeVisible();
  // exact: a plain name is a case-insensitive substring match, and "Disconnect Zoom" contains "connect Zoom".
  await page.getByRole('button', { name: 'Connect Zoom', exact: true }).click();
  await expect(page.getByRole('dialog')).toContainText('Scrooge CRM is requesting access to your Zoom account');
  await page.getByRole('button', { name: 'Allow access' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByText('Connected', { exact: true })).toHaveCount(4);
  await page.getByRole('button', { name: 'Disconnect Zoom' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Disconnect' }).click();
  await expect(page.getByRole('button', { name: 'Connect Zoom', exact: true })).toBeVisible();
  await expect(page.locator('main').getByText(/demo|simulated|unavailable/i)).toHaveCount(0);
});

test('saving to Google Docs works while Google Drive is connected and says what to do when it is not', async ({ page }) => {
  await signIn(page, users.agent);
  await openMeeting(page);
  await page.getByRole('button', { name: 'Prepare meeting brief', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Meeting Brief', exact: true }).first()).toBeVisible();
  const documentUrl = page.url();
  await expect(page.locator('main').getByText(/\b(demo|simulated|unavailable|mock)\b/i)).toHaveCount(0);
  await page.getByRole('button', { name: 'Save to Google Docs' }).click();
  await expect(page.getByRole('link', { name: 'Open Google Doc' })).toHaveAttribute('href', /docs\.google\.com/);

  await page.goto('/app/meetings/connectors');
  await page.getByRole('button', { name: 'Disconnect Google Drive' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Disconnect' }).click();
  await expect(page.getByRole('button', { name: 'Connect Google Drive', exact: true })).toBeVisible();

  await page.goto(documentUrl);
  await page.getByRole('button', { name: 'Save to Google Docs' }).click();
  await expect(page.getByRole('alert')).toContainText('Connect Google Drive');
});

test('download pdf opens the brief in the browser print window', async ({ page, context }) => {
  // Stub print in every window, including the popup, so the test never opens a real dialog.
  await context.addInitScript(() => {
    const flagged = window as unknown as { __printed?: boolean };
    window.print = () => {
      flagged.__printed = true;
    };
  });
  await signIn(page, users.agent);
  await openMeeting(page);
  await page.getByRole('button', { name: 'Prepare meeting brief', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Meeting Brief', exact: true }).first()).toBeVisible();
  const popupPromise = page.waitForEvent('popup');
  await page.getByRole('button', { name: 'Download PDF' }).click();
  const popup = await popupPromise;
  await expect(popup.getByRole('heading', { level: 1 })).toContainText('Meeting Brief');
  await expect(popup.getByText('Client Overview')).toBeVisible();
  expect(await popup.evaluate(() => (window as unknown as { __printed?: boolean }).__printed)).toBe(true);
});

test('mock API enforces ownership for every document operation and preserves citation shape', async ({ page }) => {
  await signIn(page, users.agent);
  const result = await page.evaluate(async () => {
    const serverPath = '/src/mock/server.ts';
    const seedPath = '/src/mock/seed.ts';
    const { mockTransport, mockOpenSession } = await import(serverPath);
    const { MOCK_USER_IDS } = await import(seedPath);
    const owner = mockOpenSession(MOCK_USER_IDS.maya);
    const other = mockOpenSession(MOCK_USER_IDS.wei);
    const admin = mockOpenSession(MOCK_USER_IDS.alex);
    const root = mockOpenSession(MOCK_USER_IDS.root);
    const call = (token: string, method: string, path: string, body?: unknown) =>
      mockTransport({ method, path, body, headers: { Authorization: `Bearer ${token}`, 'X-Correlation-ID': 'copilot-permission-check' } });
    const meetings = await call(owner, 'GET', '/api/v1/meetings');
    const id = meetings.body.items[0].id;
    const message = await call(owner, 'POST', `/api/v1/meetings/${id}/conversation/messages`, { content: 'Prepare a meeting brief' });
    const saved = await call(owner, 'POST', `/api/v1/meetings/${id}/conversation/messages/${message.body.id}/save-as-document`, {
      kind: 'MEETING_BRIEF',
    });
    const documentId = saved.body.id;
    const operations = [
      ['GET', `/api/v1/meetings/${id}`],
      ['GET', `/api/v1/meetings/${id}/context-snapshots/latest`],
      ['GET', `/api/v1/meetings/${id}/conversation/messages`],
      ['POST', `/api/v1/meetings/${id}/conversation/messages`],
      ['POST', `/api/v1/meetings/${id}/conversation/messages/${message.body.id}/save-as-document`],
      ['GET', `/api/v1/documents/${documentId}`],
      ['PATCH', `/api/v1/documents/${documentId}`],
      ['GET', `/api/v1/documents/${documentId}/sources`],
      ['POST', `/api/v1/documents/${documentId}/regenerate`],
      ['POST', `/api/v1/documents/${documentId}/approve`],
      ['GET', `/api/v1/documents/${documentId}/export.pdf`],
      ['POST', `/api/v1/documents/${documentId}/export/google-docs`],
    ];
    const denied = await Promise.all(
      [other, admin, root].flatMap((token) =>
        operations.map(
          async ([method, path]) =>
            (await call(token, method, path, { body: 'changed', content: 'question', kind: 'MEETING_BRIEF' })).status,
        ),
      ),
    );
    const allowed = [];
    for (const [method, path] of operations)
      allowed.push((await call(owner, method, path, { body: 'reviewed', content: 'question', kind: 'MEETING_BRIEF' })).status);
    const otherList = await call(other, 'GET', '/api/v1/meetings');
    const noAuth = await call('', 'GET', `/api/v1/documents/${documentId}`);
    const invalidKind = await call(owner, 'POST', `/api/v1/meetings/${id}/conversation/messages/${message.body.id}/save-as-document`, {
      kind: 'INVALID',
    });
    return {
      denied,
      allowed,
      otherCount: otherList.body.items.length,
      noAuth: noAuth.status,
      invalidKind: invalidKind.status,
      sources: message.body.sources,
    };
  });
  expect(result.denied).toEqual(Array(36).fill(403));
  // The last two are the PDF export (no renderer in the browser prototype) and the Google Docs export.
  expect(result.allowed).toEqual([200, 200, 200, 200, 200, 200, 200, 200, 200, 200, 501, 200]);
  expect(result.noAuth).toBe(401);
  expect(result.invalidKind).toBe(400);
  expect(result.otherCount).toBe(0);
  expect(result.sources).toEqual(
    expect.arrayContaining([
      expect.objectContaining({ sourceType: 'GMAIL_THREAD', sourceId: 'mail-1' }),
      expect.objectContaining({ sourceType: 'CALENDAR_EVENT', sourceId: 'evt-1' }),
    ]),
  );
});

for (const role of ['admin', 'root'] as const) {
  test(`${role} cannot open copilot pages`, async ({ page }) => {
    await signIn(page, users[role]);
    await expect(page.getByRole('link', { name: 'Meeting Prep', exact: true })).toHaveCount(0);
    for (const route of ['/app/meetings', '/app/meetings/connectors', '/app/meetings/unassigned']) {
      await page.goto(route);
      await expect(page.getByRole('heading', { name: 'This area is not available to your role' })).toBeVisible();
    }
  });
}

test('another agent sees an empty list and a denied meeting instead of client context', async ({ page }) => {
  await signIn(page, users.otherAgent);
  const meetingId = await page.evaluate(() => JSON.parse(localStorage.getItem('precision-ledger-mock-db-v2') ?? '{}').meetings[0].id);
  await page.goto('/app/meetings');
  await expect(page.getByText('No upcoming meetings', { exact: true })).toBeVisible();
  // Another agent's clients never appear, even in the client list.
  await expect(page.getByText('Amelia Tan')).toHaveCount(0);
  await capture(page, '10-no-meetings');
  await page.goto(`/app/meetings/${meetingId}`);
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByRole('log')).toHaveCount(0);
});

test('a failing mocked chat API preserves input and supports a successful retry', async ({ page }) => {
  await signIn(page, users.agent);
  await openMeeting(page);
  await page.evaluate(async () => {
    const apiPath = '/src/api/meetingCopilot.ts';
    const { meetingCopilot } = await import(apiPath);
    const original = meetingCopilot.sendMessage;
    meetingCopilot.sendMessage = async () => {
      meetingCopilot.sendMessage = original;
      throw new Error('Simulated chat service failure');
    };
  });
  await page.getByLabel('Message to copilot').fill('Help me prepare');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByLabel('Message to copilot')).toHaveValue('Help me prepare');
  await capture(page, '11-chat-retry');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByLabel('Message to copilot')).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Preview source: Client email' })).toBeVisible();
});

test('connector and source API failures remain visible while the draft stays editable', async ({ page }) => {
  await signIn(page, users.agent);
  await page.evaluate(async () => {
    const apiPath = '/src/api/meetingCopilot.ts';
    const { meetingCopilot } = await import(apiPath);
    meetingCopilot.connectors = async () => {
      throw new Error('Simulated connector failure');
    };
  });
  await page.getByRole('link', { name: 'Meeting Prep', exact: true }).click();
  await page.getByRole('link', { name: 'Connectors', exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByRole('link', { name: 'Meeting Prep', exact: true }).first().click();
  await page.getByRole('link', { name: /Quarterly review/ }).click();
  await page.evaluate(async () => {
    const apiPath = '/src/api/meetingCopilot.ts';
    const { meetingCopilot } = await import(apiPath);
    meetingCopilot.documentSources = async () => {
      throw new Error('Simulated source failure');
    };
  });
  await page.getByRole('button', { name: 'Prepare meeting brief', exact: true }).click();
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByRole('button', { name: 'Edit', exact: true }).click();
  await expect(page.getByLabel('Document content')).toBeEditable();
});

test('mobile copilot and source dialog fit the viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await signIn(page, users.agent);
  await openMeeting(page);
  await page.getByLabel('Message to copilot').fill('Show recent activity');
  await page.getByRole('button', { name: 'Send', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Preview source: Client email' })).toBeVisible();
  await expect
    .poll(() => page.getByRole('log').evaluate((element) => element.scrollHeight - element.scrollTop - element.clientHeight))
    .toBeLessThan(2);
  await capture(page, '12-mobile-chat');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Preview source: Client email' }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  await capture(page, '13-mobile-source');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
});

test('upstream case workflow and existing team pages retain their navigation', async ({ page }) => {
  await signIn(page, users.agent);
  for (const [route, name] of [
    ['/app', '20-team-overview'],
    ['/app/clients', '21-team-clients'],
    ['/app/cases', '22-team-cases'],
    ['/app/profile', '23-team-profile'],
    ['/app/profile/security', '24-team-security'],
    ['/app/specialist', '25-team-specialist'],
  ]) {
    await page.goto(route);
    await expect(page.getByRole('main')).toBeVisible();
    await expect(page.getByRole('link', { name: 'Meeting Prep', exact: true }).first()).toBeVisible();
    await expect(page.getByRole('link', { name: 'Case Inbox', exact: true }).first()).toBeVisible();
    await expect(page.locator('main .animate-pulse')).toHaveCount(0);
    await capture(page, name);
  }
  await page.goto('/app/cases');
  await page.locator('a[href^="/app/cases/"]').first().click();
  await expect(page).toHaveURL(/\/app\/cases\/.+/);
  await capture(page, '26-team-case-detail');
});

test('existing client, account and administration pages remain usable', async ({ page }) => {
  await signIn(page, users.agent);
  await openClient(page, 'Amelia Tan');
  await capture(page, '27-team-client-detail');
  await page.locator('a[href^="/app/accounts/"]').first().click();
  await expect(page.getByRole('heading').first()).toBeVisible();
  await capture(page, '28-team-account-detail');
});

test('existing administration pages remain usable', async ({ page }) => {
  await signIn(page, users.admin);
  await page.goto('/app/team');
  await expect(page.getByRole('link', { name: /Maya Lim/ }).first()).toBeVisible();
  await capture(page, '29-team-directory');
  await page.goto('/app/audit');
  await expect(page.getByRole('heading', { name: /Audit/ }).first()).toBeVisible();
  await capture(page, '30-team-audit');
});

test('legacy browser demo data upgrades without resetting team clients or draft edits', async ({ page }) => {
  await signIn(page, users.agent);
  const before = await page.evaluate(() => {
    const key = 'precision-ledger-mock-db-v2';
    const db = JSON.parse(localStorage.getItem(key) ?? '{}');
    const clients = JSON.stringify(db.clients);
    delete db.meetings;
    delete db.conversations;
    delete db.generatedDocuments;
    delete db.copilotEvents;
    localStorage.setItem(key, JSON.stringify(db));
    return clients;
  });
  await page.reload();
  await page.goto('/app/meetings');
  await expect(page.getByRole('link', { name: /Quarterly review/ })).toBeVisible();
  expect(await page.evaluate(() => JSON.stringify(JSON.parse(localStorage.getItem('precision-ledger-mock-db-v2') ?? '{}').clients))).toBe(
    before,
  );
});

test('late unauthorized responses cannot invalidate logout or a newer session', async ({ page }) => {
  await signIn(page, users.agent);
  const invalidations = await page.evaluate(async () => {
    const httpPath = '/src/api/http.ts';
    const { request, setAccessToken, getAccessToken, onSessionInvalid } = await import(httpPath);
    const currentToken = getAccessToken();
    let count = 0;
    const unsubscribe = onSessionInvalid(() => {
      count++;
    });
    try {
      setAccessToken('mock.expired-session');
      const afterLogout = request('/api/v1/me').catch(() => undefined);
      setAccessToken(null);
      await afterLogout;
      const afterLogoutCount = count;
      setAccessToken('mock.expired-session');
      const afterSignIn = request('/api/v1/me').catch(() => undefined);
      setAccessToken(currentToken);
      await afterSignIn;
      const afterSignInCount = count;
      setAccessToken('mock.expired-current-session');
      await request('/api/v1/me').catch(() => undefined);
      return { afterLogoutCount, afterSignInCount, currentSessionCount: count };
    } finally {
      unsubscribe();
      setAccessToken(currentToken);
    }
  });
  expect(invalidations).toEqual({ afterLogoutCount: 0, afterSignInCount: 0, currentSessionCount: 1 });
});
