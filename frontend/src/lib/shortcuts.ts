import { isTypingTarget } from './navOrder';

/** App-wide actions with a key. Sidebar tabs keep their own ⌥1–⌥9 in `navOrder.ts`. */
export type ShortcutAction = 'palette' | 'debrief' | 'refresh' | 'new-case' | 'help';

type KeyEventLike = Pick<KeyboardEvent, 'altKey' | 'ctrlKey' | 'metaKey' | 'shiftKey' | 'code'> & {
  key?: string;
  target?: EventTarget | null;
};

/** ⌥ plus a letter, matched by `event.code` because ⌥ changes the character a Mac key types. */
const ALT_KEYS: Record<string, ShortcutAction> = {
  KeyK: 'palette',
  KeyD: 'debrief',
  KeyR: 'refresh',
  KeyN: 'new-case',
};

/**
 * Which action a key press asks for, or null. ⌘K (Ctrl+K off a Mac) opens the palette even from a text field, as in
 * Slack or Linear; every other key leaves a field's typing alone. Browser keys such as ⌘R stay the browser's.
 */
export function matchShortcut(event: KeyEventLike): ShortcutAction | null {
  const { altKey, ctrlKey, metaKey, shiftKey, code } = event;
  if (code === 'KeyK' && (metaKey || ctrlKey) && !(metaKey && ctrlKey) && !altKey && !shiftKey) return 'palette';
  if (isTypingTarget(event.target ?? null)) return null;
  if (altKey && !ctrlKey && !metaKey && !shiftKey) return ALT_KEYS[code] ?? null;
  // ? by the character it types, since it sits on a different key outside US layouts.
  if (event.key === '?' && !altKey && !ctrlKey && !metaKey) return 'help';
  return null;
}

export function isMac(platform = typeof navigator === 'undefined' ? '' : navigator.platform): boolean {
  return /Mac|iPhone|iPad/.test(platform);
}

export interface ShortcutSpec {
  action: ShortcutAction;
  label: string;
  /** Keys as shown, one string per keycap. */
  keys: (mac: boolean) => string[];
  /** For `aria-keyshortcuts`. */
  aria: (mac: boolean) => string;
}

const alt = (letter: string): Pick<ShortcutSpec, 'keys' | 'aria'> => ({
  keys: (mac) => [mac ? '⌥' : 'Alt', letter],
  aria: () => `Alt+${letter}`,
});

export const SHORTCUTS: Record<ShortcutAction, ShortcutSpec> = {
  palette: {
    action: 'palette',
    label: 'Open the command palette',
    keys: (mac) => [mac ? '⌘' : 'Ctrl', 'K'],
    aria: (mac) => (mac ? 'Meta+K Alt+K' : 'Control+K Alt+K'),
  },
  debrief: { action: 'debrief', label: 'Debrief', ...alt('D') },
  refresh: { action: 'refresh', label: 'Refresh data', ...alt('R') },
  'new-case': { action: 'new-case', label: 'New case', ...alt('N') },
  help: { action: 'help', label: 'Show keyboard shortcuts', keys: () => ['?'], aria: () => 'Shift+?' },
};

/** "Refresh data (⌥R)" for a button's tooltip. */
export function withShortcut(label: string, action: ShortcutAction, mac = isMac()): string {
  const keys = SHORTCUTS[action].keys(mac);
  return `${label} (${mac ? keys.join('') : keys.join('+')})`;
}

/** Case-insensitive match on every word, so "deb" or "new ca" find their rows. */
export function matchesQuery(text: string, query: string): boolean {
  const haystack = text.toLowerCase();
  return query
    .toLowerCase()
    .split(/\s+/)
    .filter(Boolean)
    .every((word) => haystack.includes(word));
}

/** Pages listen for this to open their own memory dialog, so ⌥D on a client's page opens Add to memory for them. */
export const DEBRIEF_EVENT = 'scrooge:debrief';
