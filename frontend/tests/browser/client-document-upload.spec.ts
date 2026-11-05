import { expect, test, type Page } from '@playwright/test';

async function openUpload(page: Page, response: 'json' | 'html' = 'json') {
  let posts = 0;
  await page.route('**/runtime-config.json', (route) =>
    route.fulfill({
      json: {
        environment: 'test',
        apiBaseUrl: '/api',
        awsRegion: 'ap-southeast-1',
        cognitoUserPoolId: 'test-pool',
        cognitoClientId: 'test-client',
        cognitoDomain: 'https://provider.example.test',
        cognitoScopes: 'openid email',
      },
    }),
  );
  await page.route('**/api/v1/public/onboarding/synthetic-token', (route) =>
    route.fulfill({ json: { clientFirstName: 'Test', requirements: {} } }),
  );
  await page.route('**/api/v1/public/onboarding/synthetic-token/documents', (route) => {
    posts++;
    return route.fulfill(
      posts === 1
        ? {
            status: 413,
            contentType: response === 'html' ? 'text/html' : 'application/problem+json',
            body: response === 'html' ? '<html>Too large</html>' : JSON.stringify({ detail: 'Upload too large' }),
          }
        : { status: 202, json: { status: 'PROCESSING' } },
    );
  });
  await page.goto('/onboard/verify?token=synthetic-token');
  await expect(page.locator('#idDocument')).toBeAttached();
  return () => posts;
}
const file = (name: string, size: number) => ({
  name,
  mimeType: name.endsWith('.pdf') ? 'application/pdf' : 'image/png',
  buffer: Buffer.alloc(size),
});

for (const field of ['idDocument', 'addressDocument']) {
  for (const method of ['picker', 'drop']) {
    test(`${field} blocks oversized ${method} selection and recovers`, async ({ page }) => {
      const posts = await openUpload(page);
      const other = field === 'idDocument' ? 'addressDocument' : 'idDocument';
      await page.locator(`#${other}`).setInputFiles(file('valid.pdf', 4_500_000));
      if (method === 'picker') await page.locator(`#${field}`).setInputFiles(file('large.pdf', 4_500_001));
      else {
        const dataTransfer = await page.evaluateHandle(() => {
          const data = new DataTransfer();
          data.items.add(new File([new Uint8Array(4_500_001)], 'large.pdf', { type: 'application/pdf' }));
          return data;
        });
        await page.locator(`#${field}`).locator('..').getByRole('button').dispatchEvent('drop', { dataTransfer });
      }
      await expect(page.getByRole('alert')).toContainText('PDF exceeds the 4.5 MB limit. Choose a smaller PDF.');
      const submit = page.getByRole('button', { name: 'Submit documents for verification' });
      await expect(submit).toBeDisabled();
      await page.locator('form').evaluate((form) => form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })));
      expect(posts()).toBe(0);
      await page.getByRole('button', { name: 'Remove large.pdf' }).click();
      await expect(page.getByRole('alert')).toHaveCount(0);
      await page.locator(`#${field}`).setInputFiles(file('valid.png', 3_750_000));
      await expect(submit).toBeEnabled();
      await page.locator(`#${field}`).setInputFiles(file('large.png', 3_750_001));
      await expect(page.getByRole('alert')).toContainText('Image exceeds the 3.75 MB limit. Choose a smaller image.');
      await expect(submit).toBeDisabled();
      expect(posts()).toBe(0);
      await page.locator(`#${field}`).setInputFiles(file('replacement.pdf', 1_500_000));
      await expect(page.getByRole('alert')).toHaveCount(0);
      await expect(submit).toBeEnabled();
    });
  }
}
for (const format of ['json', 'html'] as const) {
  test(`server ${format} 413 warns and permits retry`, async ({ page }) => {
    await openUpload(page, format);
    for (const field of ['idDocument', 'addressDocument']) await page.locator(`#${field}`).setInputFiles(file(`${field}.pdf`, 1_500_000));
    const submit = page.getByRole('button', { name: 'Submit documents for verification' });
    await submit.click();
    await expect(
      page.getByText(
        'Upload too large. Each PDF must be 4.5 MB or smaller and each image 3.75 MB or smaller. Choose smaller files and try again.',
      ),
    ).toBeVisible();
    await page.getByRole('button', { name: 'Remove idDocument.pdf' }).click();
    await page.locator('#idDocument').setInputFiles(file('smaller.pdf', 100));
    await submit.click();
    await expect(page.getByText('Documents submitted', { exact: false }).first()).toBeVisible();
  });
}
