import { test, expect, signIn, users } from './fixtures';
import type { Page } from '@playwright/test';
import { dragWorkflowStep as drag } from './workflow-drag';

async function fixture(page: Page) {
  await signIn(page, users.agent);
  await page.evaluate(async () => {
    const path = '/src/api/outreachWorkflows.ts',
      builderPath = '/src/lib/workflowBuilder.ts';
    const { workflowApi, checkInDefinition } = await import(path),
      { insertAction } = await import(builderPath);
    const state = { saves: 0, publishes: 0, failModel: false, invalidModel: false, saved: null as unknown };
    (window as unknown as { workflowFixture: typeof state }).workflowFixture = state;
    workflowApi.list = async () => (state.saved ? [structuredClone(state.saved)] : []);
    workflowApi.generate = async () => {
      if (state.failModel) throw new Error('Synthetic model outage. Continue with the manual editor.');
      return {
        definition: state.invalidModel ? { ...checkInDefinition, steps: [] } : insertAction(checkInDefinition, 'EMAIL', 2, 'proposal'),
        provider: 'LOCAL_FAKE_MODEL · browser fixture',
        notes: ['Synthetic proposal, not real AI acceptance.'],
      };
    };
    workflowApi.save = async (id: string, campaignId: string, draft: unknown) => {
      state.saves++;
      state.saved = {
        id,
        campaignId,
        draft: structuredClone(draft),
        revision: state.saves,
        publishedVersion: null,
        paused: true,
        stopped: false,
        owner: 'self',
      };
      return structuredClone(state.saved);
    };
    workflowApi.publish = async (w: object) => {
      state.publishes++;
      return { ...w, publishedVersion: 'synthetic-version', paused: false, revision: state.saves + 1 };
    };
    workflowApi.preview = async () => [
      {
        clientId: 'synthetic',
        name: 'Synthetic client',
        included: true,
        reasons: ['Meets current rules'],
        subject: 'Checking in, Ada',
        body: 'Hello Ada',
      },
    ];
  });
  await page
    .locator('a[href="/app/outreach/workflows"]')
    .first()
    .evaluate((el: HTMLAnchorElement) => el.click());
  await expect(page.getByRole('heading', { name: 'Check-in workflows', exact: true })).toBeVisible();
}
test('workflow copy uses product language and limits simulation tools to development', async ({ page }) => {
  const productMode = process.env.WORKFLOW_PRODUCT_UI === 'true';
  await fixture(page);
  await expect(page.getByText('Local workflow sandbox · try a Check-in')).toHaveCount(0);
  await expect(page.getByRole('note').filter({ hasText: 'Email delivery is not enabled yet' })).toBeVisible();
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await expect(page.getByText('AI proposal', { exact: true })).toBeVisible();
  await expect(page.getByText('LOCAL_FAKE_MODEL · browser fixture', { exact: true })).toHaveCount(productMode ? 0 : 1);
  await page.getByRole('button', { name: 'Discard', exact: true }).click();
  await page.getByRole('tab', { name: 'Execution history', exact: true }).click();
  await expect(page.getByText('No workflow activity yet.', { exact: true })).toBeVisible();
  await expect(page.getByText('Development / testing · captured email only', { exact: true })).toHaveCount(productMode ? 0 : 1);
  if (!productMode) await page.getByText('Development / testing · captured email only', { exact: true }).click();
  await expect(page.getByRole('button', { name: 'Advance demo clock 8 days', exact: true })).toHaveCount(productMode ? 0 : 1);
  await expect(page.getByRole('button', { name: 'Run due work (capture only)', exact: true })).toHaveCount(productMode ? 0 : 1);
});
test('generation shows pending feedback and recovers after success or failure without live AI', async ({ page }) => {
  await fixture(page);
  await page.evaluate(async () => {
    const path = '/src/api/outreachWorkflows.ts';
    const { workflowApi, checkInDefinition } = await import(path);
    workflowApi.generate = () =>
      new Promise((resolve, reject) => {
        Object.assign(window, {
          finishWorkflowGeneration: (fail: boolean) =>
            fail
              ? reject(new Error('Synthetic model outage. Continue with the manual editor.'))
              : resolve({ definition: checkInDefinition, notes: ['Synthetic proposal.'], provider: 'LOCAL_FAKE_MODEL' }),
        });
      });
  });
  const generate = page.getByRole('button', { name: 'Generate proposal', exact: true });
  await generate.click();
  const pending = page.getByRole('button', { name: 'Generating proposal…', exact: true });
  await expect(pending).toBeDisabled();
  await expect(pending).toHaveAttribute('aria-busy', 'true');
  await expect(page.getByRole('status').filter({ hasText: 'Preparing your workflow proposal' })).toBeVisible();
  await expect(page.getByLabel('Outreach strategy')).toBeDisabled();
  await page.evaluate(() => (window as unknown as { finishWorkflowGeneration: (fail: boolean) => void }).finishWorkflowGeneration(false));
  await expect(page.getByText('Proposal ready. Review the highlighted steps', { exact: false })).toBeVisible();
  await expect(pending).toHaveCount(0);
  await page.getByRole('button', { name: 'Discard', exact: true }).click();
  await generate.click();
  await expect(pending).toBeVisible();
  await page.evaluate(() => (window as unknown as { finishWorkflowGeneration: (fail: boolean) => void }).finishWorkflowGeneration(true));
  await expect(page.getByRole('alert')).toContainText('Synthetic model outage');
  await expect(generate).toBeEnabled();
  await expect(page.getByLabel('Outreach strategy')).toBeEnabled();
  await expect(page.getByText('Preparing your workflow proposal', { exact: false })).toHaveCount(0);
});
for (const height of [1100, 720]) {
  test(`palette drag inserts persisted steps; refused drops, reorder and remove protect the shape at ${height}px`, async ({ page }) => {
    await page.setViewportSize({ width: 1440, height });
    await fixture(page);
    await page
      .getByTestId('step-card-call-1')
      .getByRole('button', { name: /^Follow-up call.*Create work/ })
      .click();
    await page.getByRole('button', { name: 'Remove action and its wait' }).click();
    await expect(page.getByTestId('step-card-call-1')).toHaveCount(0);
    const palette = page.getByRole('button', { name: 'Drag reminder email from palette', exact: true });
    await drag(page, palette, page.getByTestId('drop-slot-0'));
    await expect(page.getByRole('alert')).toContainText('locked');
    await drag(page, palette, page.getByTestId('drop-slot-2'));
    await expect(page.getByTestId('workflow-canvas').getByText('Reminder email', { exact: true })).toBeVisible();
    await expect(page.getByTestId('workflow-canvas').getByText('Response recorded → End', { exact: true })).toBeVisible();
    await drag(page, page.getByRole('button', { name: 'Drag Reminder email', exact: true }), page.getByTestId('step-card-email-1'));
    const cards = page.getByTestId('workflow-canvas').locator('[data-testid^="step-card-"]');
    await expect(cards.nth(1)).toContainText('Reminder email');
    const campaign = page.getByLabel('Existing lifecycle campaign');
    await campaign.selectOption((await campaign.locator('option').last().getAttribute('value'))!);
    await page.getByRole('button', { name: 'Save draft', exact: true }).click();
    await expect(page.locator('p[role="status"]')).toContainText('Draft saved');
    await page.getByRole('button', { name: 'New draft', exact: true }).click();
    await page.getByRole('button', { name: 'My workflow · Draft', exact: true }).click();
    await expect(cards.nth(1)).toContainText('Reminder email');
    await expect(cards).toHaveCount(5);
  });
}
for (const mobile of [false, true])
  test(`AI proposal Apply/Discard, + and keyboard alternatives, preview and manual fallback ${mobile ? 'mobile' : 'desktop'}`, async ({
    page,
  }) => {
    if (mobile) await page.setViewportSize({ width: 390, height: 844 });
    await fixture(page);
    await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
    await expect(page.getByText('Synthetic proposal, not real AI acceptance.')).toBeVisible();
    await expect(page.getByText('Added', { exact: true })).toHaveCount(2);
    await page.getByRole('button', { name: 'Discard', exact: true }).click();
    await expect(page.getByTestId('workflow-canvas').getByText('Reminder email', { exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Add reminder email at position 2', exact: true }).click();
    await page.getByRole('button', { name: 'Move Reminder email earlier', exact: true }).focus();
    await page.keyboard.press('Enter');
    await expect(page.getByTestId('workflow-canvas').locator('[data-testid^="step-card-"]').nth(1)).toContainText('Reminder email');
    await page
      .getByTestId('workflow-canvas')
      .getByRole('button', { name: /Reminder email.*A short follow-up/ })
      .click();
    await page.getByLabel('Subject', { exact: true }).fill('A manual reminder, {firstName}');
    const campaign = page.getByLabel('Existing lifecycle campaign');
    await campaign.selectOption((await campaign.locator('option').last().getAttribute('value'))!);
    await page.getByRole('tab', { name: 'Audience preview', exact: true }).click();
    await page.getByRole('button', { name: 'Preview my audience', exact: true }).click();
    await expect(page.getByText('Synthetic client · Included')).toBeVisible();
    expect(await page.evaluate(() => (window as unknown as { workflowFixture: { saves: number } }).workflowFixture.saves)).toBe(0);
    await page.getByRole('tab', { name: 'Builder', exact: true }).click();
    await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
    await page.getByRole('button', { name: 'Apply', exact: true }).click();
    await page.getByRole('button', { name: 'Save draft', exact: true }).click();
    expect(await page.evaluate(() => (window as unknown as { workflowFixture: { publishes: number } }).workflowFixture.publishes)).toBe(0);
    await page.getByRole('button', { name: 'Publish saved version', exact: true }).click();
    await expect(page.locator('p[role="status"]')).toContainText('Workflow published');
    await page.evaluate(() => {
      (window as unknown as { workflowFixture: { failModel: boolean } }).workflowFixture.failModel = true;
    });
    await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
    await expect(page.getByRole('alert')).toContainText('manual editor');
    await page.getByLabel('Subject', { exact: true }).fill('Edited after model outage');
    await page.getByRole('button', { name: 'Save draft', exact: true }).click();
    await expect(page.locator('p[role="status"]')).toContainText('Draft saved');
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  });
test('an invalid AI proposal cannot replace the manual canvas', async ({ page }) => {
  await fixture(page);
  await page.evaluate(() => {
    (window as unknown as { workflowFixture: { invalidModel: boolean } }).workflowFixture.invalidModel = true;
  });
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Invalid proposal');
  await expect(page.getByRole('button', { name: 'Apply', exact: true })).toHaveCount(0);
  await expect(page.getByTestId('step-card-email-1')).toBeVisible();
});

test('AI canvas identifies changed and removed steps without mutating the draft', async ({ page }) => {
  await fixture(page);
  await page.evaluate(async () => {
    const path = '/src/api/outreachWorkflows.ts';
    const { workflowApi, checkInDefinition } = await import(path);
    workflowApi.generate = async () => ({
      definition: {
        ...checkInDefinition,
        steps: [
          checkInDefinition.steps[0],
          { ...checkInDefinition.steps[1], email: { ...checkInDefinition.steps[1].email, subject: 'A changed subject' } },
          checkInDefinition.steps.at(-1),
        ],
      },
      provider: 'LOCAL_FAKE_MODEL · browser fixture',
      notes: ['Synthetic email-only proposal.'],
    });
  });
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await expect(page.getByTestId('step-card-email-1').getByText('Changed', { exact: true })).toBeVisible();
  await expect(page.getByText('Removed: Wait before follow-up, Follow-up call')).toBeVisible();
  await page.getByRole('button', { name: 'Discard', exact: true }).click();
  await expect(page.getByTestId('step-card-call-1')).toBeVisible();
  await page.getByRole('button', { name: 'Generate proposal', exact: true }).click();
  await page.getByRole('button', { name: 'Apply', exact: true }).click();
  await expect(page.getByTestId('step-card-call-1')).toHaveCount(0);
  await page.getByLabel('Subject', { exact: true }).fill('A manual edit after Apply');
});

test('fixed steps have no misleading drag handles; unsaved edits recover and replacement requires consent', async ({ page }) => {
  await fixture(page);
  await expect(page.getByRole('button', { name: 'Drag Follow-up call', exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Drag Check-in email', exact: true })).toHaveCount(0);
  await page.getByLabel('Subject', { exact: true }).fill('Keep this unsaved subject');
  page.once('dialog', (dialog) => dialog.dismiss());
  await page.getByRole('button', { name: 'New draft', exact: true }).click();
  await expect(page.getByLabel('Subject', { exact: true })).toHaveValue('Keep this unsaved subject');
  await page.locator('a[href="/app/outreach"]').first().click();
  await expect(page.getByRole('heading', { name: 'Check-in workflows', exact: true })).toHaveCount(0);
  await page.locator('a[href="/app/outreach/workflows"]').first().click();
  await expect(page.getByLabel('Subject', { exact: true })).toHaveValue('Keep this unsaved subject');
  await expect(page.getByText('Recovered unsaved work from this browser tab. Review and save it before publishing.')).toBeVisible();
  page.once('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: 'New draft', exact: true }).click();
  await expect(page.getByLabel('Subject', { exact: true })).toHaveValue('Checking in, {firstName}');
});
