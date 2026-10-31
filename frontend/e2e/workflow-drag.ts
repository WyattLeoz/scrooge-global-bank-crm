import { expect, type Locator, type Page } from '@playwright/test';

/** Use real pointer events, synchronising with the canvas before choosing the drop position. */
export async function dragWorkflowStep(page: Page, source: Locator, target: Locator, beforeDrop?: () => Promise<void>) {
  const canvas = page.getByTestId('workflow-canvas');
  // On a slow machine a press right after the previous drop can be ignored while the canvas settles,
  // so release and press again until the drag starts. A drag that never starts still fails here.
  await expect(async () => {
    await source.scrollIntoViewIfNeeded();
    await source.hover();
    const start = await source.boundingBox();
    if (!start) throw new Error('Drag source is not visible');
    await page.mouse.move(start.x + start.width / 2, start.y + start.height / 2);
    await page.mouse.down();
    try {
      await page.mouse.move(start.x + start.width / 2 + 8, start.y + start.height / 2, { steps: 3 });
      await expect(canvas).toHaveAttribute('data-active-drag', /.+/, { timeout: 1_000 });
    } catch (notStarted) {
      await page.mouse.up();
      throw notStarted;
    }
  }).toPass({ timeout: 10_000 });
  try {
    // Activation changes drop guidance and may reflow/scroll the page. Locate the target afterwards,
    // and point at it again if the page was still moving.
    await expect(async () => {
      await target.hover();
      await expect(target).toHaveAttribute('data-drag-over', 'true', { timeout: 1_000 });
    }).toPass({ timeout: 10_000 });
    await beforeDrop?.();
  } finally {
    await page.mouse.up();
  }
  await expect(canvas).not.toHaveAttribute('data-active-drag', /.+/);
}
