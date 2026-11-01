import { useEffect, useState } from 'react';

export interface Shown<T> {
  item: T;
  leaving: boolean;
}

/**
 * The list to draw: `items`, plus any that just left it, kept at their old place for `ms` so they can fade out instead
 * of vanishing. `scope` is the list's owner (a client, a case), so moving to another one doesn't play the old list
 * leaving. Lists are compared by key, so one rebuilt on every render or refetched with the same items changes nothing.
 */
export function useDepartures<T>(items: readonly T[] | undefined, keyOf: (item: T) => string, scope: string, ms = 150): Shown<T>[] {
  const keys = items?.map(keyOf).join('\n');
  const [last, setLast] = useState({ keys, items, scope });
  const [gone, setGone] = useState<{ item: T; index: number }[]>([]);
  // Worked out while rendering, not in an effect, so the one leaving keeps its element and can fade rather than being
  // removed and drawn again.
  if (keys !== last.keys || scope !== last.scope) {
    setLast({ keys, items, scope });
    if (scope !== last.scope) setGone([]);
    else if (last.items && items) {
      const kept = new Set(items.map(keyOf));
      const left = last.items.flatMap((item, index) => (kept.has(keyOf(item)) ? [] : [{ item, index }]));
      setGone((before) => {
        // One that came back is drawn from `items` again, not twice.
        const still = before.filter((g) => !kept.has(keyOf(g.item)));
        return left.length || still.length !== before.length ? [...still, ...left] : before;
      });
    }
  }

  useEffect(() => {
    if (gone.length === 0) return;
    const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const timer = setTimeout(() => setGone([]), reduced ? 0 : ms);
    return () => clearTimeout(timer);
  }, [gone, ms]);

  const shown: Shown<T>[] = (items ?? []).map((item) => ({ item, leaving: false }));
  for (const { item, index } of [...gone].sort((a, b) => a.index - b.index)) {
    shown.splice(Math.min(index, shown.length), 0, { item, leaving: true });
  }
  return shown;
}

/** Classes for an item on its way out, which also takes `inert`: it fades quicker than things arrive and can't be used. */
export const leavingClass = 'pointer-events-none opacity-0 transition-opacity duration-150 ease-in';
