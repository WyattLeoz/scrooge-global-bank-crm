import { type RefObject, useLayoutEffect, useRef } from 'react';

const SLIDE = 'reorder-slide';

/**
 * Slides a list's items to their new places when the same items change order, so a moved item visibly travels instead
 * of jumping. Each child carrying `data-key` starts where it was drawn and eases to where it now sits. A list rebuilt
 * with new keys, a first render and reduced motion all stay still. Items need `position: relative` so the moved one
 * can be lifted above the rest.
 */
export function useReorderMotion(list: RefObject<HTMLElement | null>, keys: readonly string[]) {
  const last = useRef<{ order: string; tops: Map<string, number> }>(undefined);
  const order = keys.join('\n');
  // Measured after every render, since an item opening or closing moves the others without changing the order.
  useLayoutEffect(() => {
    const items = [...(list.current?.querySelectorAll<HTMLElement>(':scope > [data-key]') ?? [])];
    const moved = last.current !== undefined && last.current.order !== order;
    // Only this hook's own slides are stopped; an item's entrance keeps playing.
    if (moved) for (const item of items) for (const running of item.getAnimations()) if (running.id === SLIDE) running.cancel();
    const tops = new Map(items.map((item) => [item.dataset.key ?? '', item.getBoundingClientRect().top]));
    const before = last.current;
    last.current = { order, tops };
    if (!before || !moved || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    for (const item of items) {
      const key = item.dataset.key ?? '';
      const was = before.tops.get(key);
      const by = was === undefined ? 0 : was - (tops.get(key) ?? was);
      if (Math.abs(by) < 1) continue;
      // Already on screen and moving: an ease-in-out, quick enough for a control pressed several times in a row. The
      // item that was moved still holds focus from its button, so it passes over the ones making way for it.
      const lift = item.contains(document.activeElement) ? { zIndex: 1 } : {};
      item.animate(
        [
          { translate: `0 ${by}px`, ...lift },
          { translate: '0 0', ...lift },
        ],
        {
          id: SLIDE,
          duration: 220,
          easing: 'cubic-bezier(0.65, 0, 0.35, 1)',
        },
      );
    }
  });
}
