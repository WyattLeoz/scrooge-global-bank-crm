import { expect, test, type Page } from '@playwright/test';

// Focused component coverage with mocked public API responses, not authenticated acceptance evidence.
async function setup(page: Page, mode: 'success' | 'lost-response' | 'stale' | 'edited-after-review' = 'success') {
  const client = {
    clientId: 'client-a',
    legalEntityId: 'SG-TEST-ENTITY',
    owningAgentId: 'agent-a',
    firstName: 'Jane',
    lastName: 'Tan',
    dateOfBirth: '1990-01-15',
    gender: 'Female',
    email: 'jane@example.test',
    phoneNumber: '+6581234567',
    address: '10 Marina Boulevard',
    city: 'Singapore',
    state: 'Singapore',
    country: 'Singapore',
    postalCode: '018983',
    verificationStatus: 'UNVERIFIED',
    lifecycle: 'INACTIVE',
    recordVersion: 0,
    verifiedProfileVersion: null as number | null,
    createdAt: '2026-10-15T01:00:00Z',
    updatedAt: '2026-10-15T01:00:00Z',
  };
  const requests: Array<{ key: string; body: Record<string, unknown> }> = [];
  const receipts: Array<Record<string, unknown>> = [];
  await page.route('**/api/v1/clients/client-a', (route) => route.fulfill({ json: client }));
  await page.route('**/api/v1/clients/client-a/verification-reviews**', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({
        json: {
          items: [...receipts].reverse(),
          page: { page: 0, size: 10, totalElements: receipts.length, totalPages: receipts.length ? 1 : 0 },
        },
      });
      return;
    }
    const body = route.request().postDataJSON() as Record<string, unknown>;
    const key = route.request().headers()['idempotency-key'];
    requests.push({ key, body });
    if (mode === 'stale' && requests.length === 1) {
      client.recordVersion = 1;
      await route.fulfill({ status: 409, json: { code: 'stale-version', title: 'Profile changed', detail: 'Reload the profile.' } });
      return;
    }
    if (receipts.length === 0) {
      receipts.push({
        ...body,
        reviewId: 'review-a',
        clientId: client.clientId,
        legalEntityId: client.legalEntityId,
        reviewedBy: 'agent-a',
        reviewedAt: '2026-10-15T02:00:00Z',
        approvedAtSubmission: body.result === 'PASSED',
      });
      if (body.result === 'PASSED') {
        client.verificationStatus = 'APPROVED';
        client.lifecycle = 'ACTIVE';
        client.verifiedProfileVersion = Number(body.profileVersion);
        client.recordVersion += 1;
      }
    }
    if ((mode === 'lost-response' || mode === 'edited-after-review') && requests.length === 1) {
      if (mode === 'edited-after-review') {
        client.recordVersion += 1;
        client.verificationStatus = 'UNVERIFIED';
        client.lifecycle = 'INACTIVE';
        client.verifiedProfileVersion = null;
      }
      await route.abort('failed');
      return;
    }
    await route.fulfill({ status: requests.length > 1 ? 200 : 201, json: receipts[0] });
  });
  await page.goto('/tests/browser/verification-review.html');
  await page.getByRole('button', { name: 'Review verification', exact: true }).click();
  return { requests };
}

async function fillPassingReview(page: Page, reference = 'CHECK-001') {
  await page.getByLabel('Review method', { exact: true }).selectOption('IN_PERSON');
  await page.getByLabel('Evidence reference', { exact: true }).fill(reference);
  await page.getByLabel('I reviewed the identity evidence', { exact: true }).check();
  await page.getByLabel('The name matches this profile', { exact: true }).check();
  await page.getByLabel('The date of birth matches this profile', { exact: true }).check();
  await page.getByLabel('Review result', { exact: true }).selectOption('PASSED');
  await page.getByLabel('I confirm these findings accurately reflect the review I performed.', { exact: true }).check();
}

test('requires explicit findings, records approval and shows current review despite the version increment', async ({ page }) => {
  const { requests } = await setup(page);
  const submit = page.getByRole('button', { name: 'Submit review and approve', exact: true });
  await expect(submit).toBeDisabled();
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(0);
  await fillPassingReview(page);
  await page.screenshot({ path: '/tmp/manual-verification-dialog.png', fullPage: true });
  await submit.click();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  await expect(page.getByText('Approved', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'View findings and history' }).click();
  await expect(page.getByText('Current profile', { exact: true })).toBeVisible();
  await expect(page.locator('article').getByText('Passed', { exact: true })).toBeVisible();
  await expect(page.getByText('CHECK-001', { exact: true })).toBeVisible();
  expect(requests).toHaveLength(1);
  expect(requests[0].body).toMatchObject({ profileVersion: 0, result: 'PASSED', attested: true });
  expect(requests[0].key).toMatch(/^[\da-f-]{36}$/i);
  expect(await page.evaluate(() => localStorage.length)).toBe(0);
});

test('records a failed review and leaves account eligibility unapproved', async ({ page }) => {
  const { requests } = await setup(page);
  await fillPassingReview(page);
  await page.getByLabel('The name matches this profile', { exact: true }).uncheck();
  await page.getByLabel('Review result', { exact: true }).selectOption('FAILED');
  const submit = page.getByRole('button', { name: 'Record failed review', exact: true });
  await expect(submit).toBeDisabled();
  await page.getByLabel('Reason', { exact: true }).selectOption('IDENTITY_MISMATCH');
  await submit.click();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  await expect(page.getByText('Review required', { exact: true })).toBeVisible();
  // The recorded outcome must be explicit: a failure reason alone does not say a review failed.
  const summary = page.locator('p').filter({ hasText: 'Latest review:' });
  await expect(summary).toContainText('Failed');
  await expect(summary).toContainText('Identity details do not match');
  await page.getByRole('button', { name: 'View findings and history' }).click();
  const receipt = page.locator('article');
  await expect(receipt.getByText('Failed', { exact: true })).toBeVisible();
  await expect(receipt).not.toContainText('Passed');
  expect(requests[0].body).toMatchObject({ result: 'FAILED', nameMatches: false, reasonCode: 'IDENTITY_MISMATCH' });
});

test('a lost response preserves the form and retries the same key and payload', async ({ page }) => {
  const { requests } = await setup(page, 'lost-response');
  await fillPassingReview(page);
  const submit = page.getByRole('button', { name: 'Submit review and approve', exact: true });
  await submit.click();
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.getByLabel('Evidence reference', { exact: true })).toHaveValue('CHECK-001');
  await expect(submit).toBeEnabled();
  await submit.click();
  await expect(page.getByText('Approved', { exact: true })).toBeVisible();
  expect(requests).toHaveLength(2);
  expect(requests[1]).toEqual(requests[0]);
});

test('stale profile reload clears attestations and requires a fresh review and key', async ({ page }) => {
  const { requests } = await setup(page, 'stale');
  await fillPassingReview(page);
  await page.getByRole('button', { name: 'Submit review and approve', exact: true }).click();
  await page.getByRole('button', { name: 'Reload latest profile', exact: true }).click();
  await expect(page.getByRole('checkbox', { checked: true })).toHaveCount(0);
  await expect(page.getByLabel('Evidence reference', { exact: true })).toHaveValue('');
  await expect(page.getByRole('button', { name: 'Submit review and approve', exact: true })).toBeDisabled();
  await fillPassingReview(page, 'FRESH-CHECK-002');
  await page.getByRole('button', { name: 'Submit review and approve', exact: true }).click();
  await expect(page.getByText('Approved', { exact: true })).toBeVisible();
  expect(requests[1].body.profileVersion).toBe(1);
  expect(requests[1].key).not.toBe(requests[0].key);
});

test('replaying a receipt after a profile edit does not show the client as approved', async ({ page }) => {
  await setup(page, 'edited-after-review');
  await fillPassingReview(page);
  const submit = page.getByRole('button', { name: 'Submit review and approve', exact: true });
  await submit.click();
  await expect(page.getByRole('alert')).toBeVisible();
  await submit.click();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  await expect(page.getByText('Review required', { exact: true })).toBeVisible();
  await expect(page.getByText('Approved', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'View findings and history' }).click();
  await expect(page.getByText('Historical profile', { exact: true })).toBeVisible();
});

test('review form remains usable at a narrow viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await setup(page);
  await fillPassingReview(page);
  await expect(page.getByRole('button', { name: 'Submit review and approve', exact: true })).toBeEnabled();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.screenshot({ path: '/tmp/manual-verification-mobile.png', fullPage: true });
});
