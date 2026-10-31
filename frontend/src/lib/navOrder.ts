/**
 * The sidebar's tab order as each person arranges it, and the ⌥-number shortcuts that follow it. Pure apart from the
 * storage helpers, which tolerate blocked or private storage.
 */

/** ⌥1 to ⌥9 reach the first nine tabs from the top. */
export const SHORTCUT_SLOTS = 9;
const STORAGE_KEY = 'scrooge.sidebar.order';

export type SavedOrders = Record<string, string[]>;

/** The saved order first, for tabs that still exist; tabs added since keep their default place at the end. */
export function applyOrder<T extends { to: string }>(items: T[], saved: string[] | undefined): T[] {
  if (!saved?.length) return items;
  const byPath = new Map(items.map((item) => [item.to, item]));
  const ordered = saved.flatMap((path) => {
    const item = byPath.get(path);
    return item ? [item] : [];
  });
  return [...ordered, ...items.filter((item) => !saved.includes(item.to))];
}

/** Moves one path to where another was, as dropping a dragged tab does. */
export function movePath(paths: string[], from: string, to: string): string[] {
  const start = paths.indexOf(from);
  const end = paths.indexOf(to);
  if (start < 0 || end < 0 || start === end) return paths;
  const next = [...paths];
  const [moved] = next.splice(start, 1);
  next.splice(end, 0, moved);
  return next;
}

/** Whether any group differs from its default order. */
export function isCustomised<T extends { to: string }>(groups: Array<{ title: string; items: T[] }>, saved: SavedOrders): boolean {
  return groups.some((g) => applyOrder(g.items, saved[g.title]).some((item, i) => item.to !== g.items[i]?.to));
}

/** 1–9 for ⌥ with a digit key (by key position, since ⌥1 types "¡" on a Mac), or null for anything else. */
export function shortcutSlot(event: Pick<KeyboardEvent, 'altKey' | 'ctrlKey' | 'metaKey' | 'shiftKey' | 'code'>): number | null {
  if (!event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return null;
  const match = /^Digit([1-9])$/.exec(event.code);
  return match ? Number(match[1]) : null;
}

/** Typing in a field keeps ⌥-digits for the characters they make there. */
export function isTypingTarget(target: EventTarget | null): boolean {
  const el = target as Partial<HTMLElement> | null;
  if (!el || typeof el.tagName !== 'string') return false;
  return Boolean(el.isContentEditable) || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName);
}

export function readOrders(): SavedOrders {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : {};
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as SavedOrders) : {};
  } catch {
    return {};
  }
}

export function writeOrders(orders: SavedOrders) {
  try {
    if (Object.keys(orders).length) localStorage.setItem(STORAGE_KEY, JSON.stringify(orders));
    else localStorage.removeItem(STORAGE_KEY);
  } catch {
    // Private browsing or blocked storage: the order lasts for this visit.
  }
}
