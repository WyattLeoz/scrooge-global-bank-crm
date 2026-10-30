import { expect, type Locator, type Page } from '@playwright/test';

/** Use real pointer events, synchronising with the canvas before choosing the drop position. */
export async function dragWorkflowStep(page: Page, source: Locator, target: Locator, beforeDrop?: () => Promise<void>) {
  await source.scrollIntoViewIfNeeded();
  await source.hover();
  const start = await source.boundingBox();
  if (!start) throw new Error('Drag source is not visible');
  const canvas = page.getByTestId('workflow-canvas');
  await page.mouse.move(start.x + start.width / 2, start.y + start.height / 2);
  await page.mouse.down();
  try {
    await page.mouse.move(start.x + start.width / 2 + 8, start.y + start.height / 2, { steps: 3 });
    await expect(canvas).toHaveAttribute('data-active-drag', /.+/);
    // Activation changes drop guidance and may reflow/scroll the page. Locate the target afterwards.
    await target.hover();
    await expect(target).toHaveAttribute('data-drag-over', 'true');
    await beforeDrop?.();
  } finally {
    await page.mouse.up();
  }
  await expect(canvas).not.toHaveAttribute('data-active-drag', /.+/);
}
