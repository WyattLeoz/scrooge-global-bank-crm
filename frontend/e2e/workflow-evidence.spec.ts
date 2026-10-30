import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test, expect, signIn, users } from './fixtures';
import { dragWorkflowStep } from './workflow-drag';

for (const mobile of [false, true]) {
  test(`standalone campaign navigation keeps CRM fixtures separate ${mobile ? 'mobile' : 'desktop'}`, async ({ page }) => {
    test.skip(!process.env.WORKFLOW_SANDBOX_URL, 'Start dev/workflow-demo.sh first.');
    await page.setViewportSize(mobile ? { width: 390, height: 844 } : { width: 1366, height: 720 });
    await page.goto('/app/outreach/workflows');
    await expect(page.getByText('Local workflow sandbox · try a Check-in')).toBeVisible();
    await expect(page.getByLabel('Existing lifecycle campaign')).not.toHaveValue('');
    const campaignId = await page.getByLabel('Existing lifecycle campaign').inputValue();
    if (mobile) await page.getByRole('button', { name: 'Open navigation', exact: true }).click();
    await page.locator('a[href="/app/outreach/campaigns"]').first().click();
    await expect(page.getByRole('heading', { name: 'Campaigns', exact: true })).toBeVisible();
    await expect(page.getByText(/eligible · .* high · .* converted/).first()).toBeVisible();
    await expect(page.getByText('Synthetic Check-in', { exact: true })).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy();
    if (mobile) await page.getByRole('button', { name: 'Open navigation', exact: true }).click();
    await page.locator('a[href="/app/outreach/workflows"]').first().click();
    await expect(page.getByLabel('Existing lifecycle campaign')).toHaveValue(campaignId);
    await expect(page.getByText('their client records and activity are not synchronised', { exact: false })).toBeVisible();
  });
}

test('standalone sandbox supports scrolling, refresh and saved drafts', async ({ page }) => {
  test.skip(!process.env.WORKFLOW_SANDBOX_URL, 'Start dev/workflow-demo.sh first.');
  await page.setViewportSize({ width: 1366, height: 720 });
  await page.goto('/app/outreach/workflows');
  await expect(page.getByText('Local workflow sandbox · try a Check-in')).toBeVisible();
  test.skip(
    (await page.getByText('Real Bedrock generation · local captured email only.', { exact: false }).count()) > 0,
    'Fake-model browser suite must never invoke live Bedrock.',
  );
  await expect(page.getByLabel('Existing lifecycle campaign')).not.toHaveValue('');
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await page.getByRole('button', { name: 'Apply', exact: true }).click();
  const sequence = page.getByRole('region', { name: 'Workflow sequence', exact: true });
  await sequence.scrollIntoViewIfNeeded();
  await sequence.hover();
  await page.mouse.wheel(0, 1600);
  await expect.poll(() => sequence.evaluate((el) => el.scrollTop)).toBeGreaterThan(0);
  await expect(sequence.getByTestId('step-card-end')).toBeInViewport();
  await sequence.focus();
  await page.keyboard.press('Home');
  await expect.poll(() => sequence.evaluate((el) => el.scrollTop)).toBe(0);
  await page.keyboard.press('End');
  await expect(sequence.getByTestId('step-card-end')).toBeInViewport();
  const output = join(process.cwd(), '../services/engagement-outreach/target/workflow-evidence');
  await mkdir(output, { recursive: true });
  await page.screenshot({ path: join(output, 'sandbox-desktop-scroll.png') });
  await page.getByRole('button', { name: 'Save draft', exact: true }).click();
  await expect(page.getByText('Draft saved. Publishing is a separate action.')).toBeVisible();
  await page.reload();
  await page.getByRole('button', { name: 'My workflow · Draft', exact: true }).last().click();
  await expect(page.getByTestId('workflow-canvas').getByText('Reminder email', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish saved version', exact: true })).toBeEnabled();
  await page.setViewportSize({ width: 390, height: 844 });
  await sequence.scrollIntoViewIfNeeded();
  await sequence.focus();
  await page.keyboard.press('End');
  await expect(sequence.getByTestId('step-card-end')).toBeInViewport();
  await page.getByRole('complementary', { name: 'Step settings' }).scrollIntoViewIfNeeded();
  await expect(page.getByLabel('Subject', { exact: true })).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy();
  await page.screenshot({ path: join(output, 'sandbox-mobile-settings.png') });
  await page.setViewportSize({ width: 1366, height: 720 });
  await page.getByRole('tab', { name: 'Audience preview', exact: true }).click();
  await page.getByRole('button', { name: 'Preview my audience', exact: true }).click();
  await expect(page.getByText('Ada Synthetic · Included')).toBeVisible();
  await expect(page.getByText('Suppressed Synthetic · Excluded')).toBeVisible();
  await page.getByRole('tab', { name: 'Builder', exact: true }).click();
  await page.getByRole('button', { name: 'Publish saved version', exact: true }).click();
  await page.getByRole('tab', { name: 'Execution history', exact: true }).click();
  await page.getByText('Development / testing · captured email only', { exact: true }).click();
  const run = page.getByRole('button', { name: 'Run due work (capture only)', exact: true });
  const advance = page.getByRole('button', { name: 'Advance demo clock 8 days', exact: true });
  await run.click();
  const ada = page.getByTestId(/^run-/).filter({ hasText: 'Ada Synthetic' });
  await ada.getByRole('button', { name: 'Record email response', exact: true }).click();
  await expect(ada.getByText('RESPONDED', { exact: true })).toBeVisible();
  for (let wait = 0; wait < 2; wait++) {
    await advance.click();
    await expect(page.getByText('Demo clock advanced eight calendar days. Run due work to process the next step.')).toBeVisible();
    await run.click();
    await expect(run).toBeEnabled();
  }
  await expect(page.getByText('TASK OPEN', { exact: true })).toHaveCount(1);
  await run.click();
  await expect(run).toBeEnabled();
  await expect(page.getByText('TASK OPEN', { exact: true })).toHaveCount(1);
  await page.screenshot({ path: join(output, 'sandbox-follow-up.png'), fullPage: true });
});

test('real local workflow screenshot evidence', async ({ page, request }) => {
  test.skip(!process.env.WORKFLOW_EVIDENCE_URL, 'Run via WorkflowEvidenceIT with disposable PostgreSQL.');
  test.setTimeout(120_000);
  const backend = process.env.WORKFLOW_EVIDENCE_URL!;
  const token = process.env.WORKFLOW_EVIDENCE_TOKEN!;
  const campaignId = process.env.WORKFLOW_EVIDENCE_CAMPAIGN!;
  const ada = process.env.WORKFLOW_EVIDENCE_ADA!;
  const output = process.env.WORKFLOW_EVIDENCE_OUTPUT!;
  await mkdir(output, { recursive: true });
  await page.route('**/workflow-evidence-api**', async (route) => {
    const incoming = route.request();
    const suffix = new URL(incoming.url()).pathname.replace('/workflow-evidence-api', '');
    const result = await request.fetch(`${backend}/api/v1/outreach/workflows${suffix}`, {
      method: incoming.method(),
      headers: { Authorization: token, 'Content-Type': 'application/json' },
      data: incoming.postData() ?? undefined,
    });
    await route.fulfill({ response: result });
  });
  await page.setViewportSize({ width: 1440, height: 1100 });
  await signIn(page, users.agent);
  await page.evaluate(
    async ({ campaignId }) => {
      const workflowPath = '/src/api/outreachWorkflows.ts';
      const outreachPath = '/src/api/outreach.ts';
      const { workflowApi } = await import(workflowPath);
      const { outreach } = await import(outreachPath);
      // Shell identity/picker are stand-ins; all workflow calls below go to the real local API.
      outreach.campaigns = async () => [{ campaignId, kind: 'LIFECYCLE', name: 'Synthetic Check-in' }];
      const call = async (path: string, method = 'GET', body?: unknown) => {
        const response = await fetch(`/workflow-evidence-api${path}`, {
          method,
          headers: { 'Content-Type': 'application/json' },
          body: body === undefined ? undefined : JSON.stringify(body),
        });
        const data = await response.json();
        if (!response.ok) throw new Error(`${response.status}: ${data.detail ?? data.title}`);
        return data;
      };
      workflowApi.list = () => call('');
      workflowApi.advanceDemoClock = (days: number) => call('/demo/advance', 'POST', { days });
      workflowApi.control = (w: { id: string }, paused: boolean, emergencyStop = false) =>
        call(`/${w.id}/control`, 'POST', { paused, emergencyStop });
      workflowApi.generate = (instruction: string, current: unknown) => call('/generate', 'POST', { instruction, current });
      workflowApi.save = (id: string, campaignId: string, definition: unknown, revision: number) =>
        call(`/${id}`, 'PUT', { campaignId, definition, revision });
      workflowApi.preview = (campaignId: string, definition: unknown) => call('/preview', 'POST', { campaignId, definition });
      workflowApi.publish = (w: { id: string; revision: number }) => call(`/${w.id}/publish`, 'POST', { revision: w.revision });
      workflowApi.runs = (id: string) => call(`/${id}/runs`);
      workflowApi.tick = (id: string) => call(`/${id}/tick`, 'POST');
      workflowApi.respond = (id: string, runId: string) => call(`/${id}/runs/${runId}/response`, 'POST');
    },
    { campaignId },
  );
  await page
    .locator('a[href="/app/outreach/workflows"]')
    .first()
    .evaluate((el: HTMLAnchorElement) => el.click());
  await expect(page.getByRole('heading', { name: 'Check-in workflows', exact: true })).toBeVisible();
  await page.getByLabel('Existing lifecycle campaign').selectOption(campaignId);
  const capture = async (name: string, locator?: ReturnType<typeof page.locator>) => {
    const path = join(output, name);
    if (locator) await locator.screenshot({ path, style: 'header { visibility: hidden !important; }' });
    else {
      await page.evaluate(() => window.scrollTo(0, 0));
      await page.screenshot({ path, fullPage: true, animations: 'disabled' });
    }
    await test.info().attach(name, { path, contentType: 'image/png' });
  };
  await expect(page.getByRole('button', { name: 'Save draft', exact: true })).toBeEnabled();
  await expect(page.getByText(/^Unsaved draft changes/)).toBeVisible();
  await capture('01-editor-desktop.png');
  const reminderPrompt =
    'Check in after six months without successful contact. Send an email, wait three business days, send a second email if no response is recorded, wait five business days, then create a call task if no response is recorded.';
  await page.getByLabel('Outreach strategy').fill(reminderPrompt);
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await expect(page.getByText('Added', { exact: true })).toHaveCount(2);
  await capture('02-generated-proposal.png');
  await page.getByRole('button', { name: 'Apply', exact: true }).click();
  await page.getByTestId('step-card-email-reminder').locator('button[aria-pressed]').click();
  await page.getByRole('button', { name: 'Remove action and its wait', exact: true }).click();
  const palette = page.getByRole('button', { name: 'Drag reminder email from palette', exact: true });
  const slot = page.getByTestId('drop-slot-2');
  await dragWorkflowStep(page, palette, slot, async () => {
    await page.screenshot({ path: join(output, '08-inserting-block.png') });
  });
  await expect(page.getByTestId('workflow-canvas').getByText('Reminder email', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Move Reminder email earlier', exact: true }).click();
  await capture('09-reordered-blocks.png');
  await page
    .getByTestId('workflow-canvas')
    .getByRole('button', { name: /^Wait before reminder 5/ })
    .click();
  await page.getByLabel('Business days after the previous email').fill('3');
  await page
    .getByTestId('workflow-canvas')
    .getByRole('button', { name: /^Reminder email A short follow-up/ })
    .click();
  await page.getByLabel('Subject', { exact: true }).fill('A friendly check-in, {firstName}');
  await capture('10-step-settings.png');
  await page.getByRole('tab', { name: 'Audience preview', exact: true }).click();
  await page.getByRole('button', { name: 'Preview my audience', exact: true }).click();
  await expect(page.getByText('Ada Synthetic · Included')).toBeVisible();
  await expect(page.getByText('Ben Synthetic · Included')).toBeVisible();
  await expect(page.getByText('Recent Synthetic · Excluded')).toBeVisible();
  await expect(page.getByText('Suppressed Synthetic · Excluded')).toBeVisible();
  const audience = page.getByRole('heading', { name: 'Audience preview · no side effects', exact: true }).locator('..');
  await audience
    .locator('details')
    .first()
    .evaluate((el: HTMLDetailsElement) => {
      el.open = true;
    });
  await capture('03-audience-preview.png', audience);
  await page.getByRole('tab', { name: 'Builder', exact: true }).click();
  await page.getByRole('button', { name: 'Save draft', exact: true }).click();
  await expect(page.getByText('Draft saved. Publishing is a separate action.')).toBeVisible();
  await page.getByRole('button', { name: 'Publish saved version', exact: true }).click();
  await expect(page.getByText('Workflow published. Existing client runs keep their original version.')).toBeVisible();
  await capture('04-published-workflow.png');
  await page.getByRole('tab', { name: 'Execution history', exact: true }).click();
  await page.getByText('Development / testing · captured email only', { exact: true }).click();
  await page.getByRole('button', { name: 'Run due work (capture only)', exact: true }).click();
  const history = page.getByRole('heading', { name: 'Execution history and follow-up work', exact: true }).locator('..');
  await expect(history.getByText('WAITING', { exact: true })).toHaveCount(4);
  await history
    .locator('details')
    .filter({ hasText: 'Captured email' })
    .evaluateAll((elements) =>
      elements.forEach((el) => {
        (el as HTMLDetailsElement).open = true;
      }),
    );
  await capture('05-captured-emails.png', history);
  const adaRow = page.getByTestId(`run-${ada}`);
  await adaRow.getByRole('button', { name: 'Record email response', exact: true }).click();
  await expect(adaRow.getByText('RESPONDED', { exact: true })).toBeVisible();
  // First wait elapses: only Ben gets a reminder, and its following wait starts on actual capture.
  const advance = async (days: number) => {
    const r = await request.post(`${backend}/api/v1/outreach/workflows/demo/advance`, {
      headers: { Authorization: token },
      data: { days },
    });
    expect(r.ok()).toBeTruthy();
  };
  await advance(5);
  await page.getByRole('button', { name: 'Run due work (capture only)', exact: true }).click();
  // Wait for the real reminder capture before moving the shared test clock again.
  await expect(history.getByText('CAPTURED', { exact: true })).toHaveCount(2);
  await expect(page.getByRole('button', { name: 'Run due work (capture only)', exact: true })).toBeEnabled();
  await advance(8);
  await page.getByRole('button', { name: 'Run due work (capture only)', exact: true }).click();
  await expect(history.getByText('TASK OPEN', { exact: true })).toHaveCount(1);
  await expect(adaRow.getByText('CANCELLED', { exact: true }).first()).toBeVisible();
  await history
    .locator('details')
    .filter({ hasText: 'Captured email' })
    .evaluateAll((elements) =>
      elements.forEach((el) => {
        (el as HTMLDetailsElement).open = true;
      }),
    );
  await capture('06-reply-and-one-follow-up.png', history);
  await page.getByRole('tab', { name: 'Builder', exact: true }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  await capture('07-editor-mobile.png');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await writeFile(
    join(output, 'result.json'),
    JSON.stringify(
      {
        backend: 'real local Outreach HTTP + PostgreSQL',
        identity: 'signed-token stand-in and mock shell',
        model: 'LOCAL_FAKE_MODEL, not live AI acceptance',
        delivery: 'capture only; no real email',
        clockAdvanceDays: 13,
        includedClients: 2,
        excludedClients: 2,
        capturedEmails: 3,
        recordedResponses: 1,
        openFollowUps: 1,
        screenshots: 10,
      },
      null,
      2,
    ),
  );
});
