import { useEffect, useId, useMemo, useRef, useState, type ComponentType } from 'react';
import { CornerDownLeft, Search } from 'lucide-react';
import { isMac, matchesQuery, SHORTCUTS, type ShortcutAction } from '@/lib/shortcuts';

export interface Command {
  id: string;
  group: 'Actions' | 'Go to';
  label: string;
  icon: ComponentType<{ className?: string; 'aria-hidden'?: boolean }>;
  /** An app shortcut, or a sidebar slot shown as ⌥ and its number. */
  shortcut?: ShortcutAction | number;
  run: () => void;
}

/** Keycaps in the sidebar's style: ⌥ D, ⌘ K, ? */
export function Keys({ keys, className = '' }: { keys: string[]; className?: string }) {
  return (
    <span className={`inline-flex items-center gap-0.5 ${className}`} aria-hidden>
      {keys.map((k) => (
        <kbd
          key={k}
          className="grid h-5 min-w-5 place-items-center rounded border border-line bg-white px-1 font-sans text-[11px] font-medium text-ink-secondary shadow-[0_1px_0_rgb(15_23_42/0.06)]"
        >
          {k}
        </kbd>
      ))}
    </span>
  );
}

export function shortcutKeys(shortcut: ShortcutAction | number, mac = isMac()): string[] {
  return typeof shortcut === 'number' ? [mac ? '⌥' : 'Alt', String(shortcut)] : SHORTCUTS[shortcut].keys(mac);
}

/**
 * ⌘K: type to filter the app's actions and pages, ↑/↓ to move, Enter to run, Esc to close. A native modal dialog, so
 * the browser traps focus and returns it to where it was.
 */
export function CommandPalette({ open, onClose, commands }: { open: boolean; onClose: () => void; commands: Command[] }) {
  const ref = useRef<HTMLDialogElement>(null);
  const listId = useId();
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      setQuery('');
      setActive(0);
      dialog.showModal();
    }
    if (!open && dialog.open) dialog.close();
  }, [open]);

  const shown = useMemo(() => commands.filter((c) => matchesQuery(`${c.group} ${c.label}`, query)), [commands, query]);
  const current = Math.min(active, Math.max(shown.length - 1, 0));

  useEffect(() => {
    document.getElementById(`${listId}-${current}`)?.scrollIntoView({ block: 'nearest' });
  }, [current, listId]);

  const run = (command: Command | undefined) => {
    if (!command) return;
    onClose();
    command.run();
  };

  const onKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      const step = e.key === 'ArrowDown' ? 1 : -1;
      setActive((current + step + shown.length) % Math.max(shown.length, 1));
    } else if (e.key === 'Enter') {
      e.preventDefault();
      run(shown[current]);
    }
  };

  let lastGroup: string | null = null;
  return (
    // biome-ignore lint/a11y/useKeyWithClickEvents: a click on the backdrop closes it; Esc is the keyboard way
    <dialog
      ref={ref}
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClick={(e) => {
        if (e.target === ref.current) onClose();
      }}
      aria-label="Command palette"
      className="motion-dialog mx-auto mt-[12vh] w-[min(560px,calc(100vw-2rem))] rounded-xl border border-line bg-white p-0 text-ink shadow-xl"
    >
      {open && (
        <div>
          <div className="flex items-center gap-2.5 border-b border-line px-4">
            <Search className="size-4 shrink-0 text-ink-muted" aria-hidden />
            <input
              // biome-ignore lint/a11y/noAutofocus: the palette exists to be typed into
              autoFocus
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setActive(0);
              }}
              onKeyDown={onKeyDown}
              placeholder="Type a command or page…"
              aria-label="Search commands"
              role="combobox"
              aria-expanded
              aria-controls={listId}
              aria-activedescendant={shown.length ? `${listId}-${current}` : undefined}
              className="h-12 flex-1 bg-transparent text-[15px] text-ink outline-none placeholder:text-ink-muted"
            />
            <Keys keys={['esc']} />
          </div>
          <div id={listId} role="listbox" aria-label="Commands" className="max-h-[min(380px,60vh)] overflow-y-auto p-1.5">
            {shown.length === 0 && <p className="px-3 py-6 text-center text-[13px] text-ink-secondary">Nothing matches “{query}”.</p>}
            {shown.map((c, i) => {
              const heading = c.group !== lastGroup ? c.group : null;
              lastGroup = c.group;
              return (
                <div key={c.id} role="presentation">
                  {heading && (
                    <p role="presentation" className="px-2.5 pt-2 pb-1 text-[11px] font-medium text-ink-muted">
                      {heading}
                    </p>
                  )}
                  <div
                    id={`${listId}-${i}`}
                    role="option"
                    aria-selected={i === current}
                    tabIndex={-1}
                    onMouseMove={() => setActive(i)}
                    // The input keeps focus and handles ↑/↓/Enter, as in a combobox.
                    onClick={() => run(c)}
                    onKeyDown={undefined}
                    className={`flex h-9 cursor-pointer items-center gap-2.5 rounded-md px-2.5 text-[13px] ${
                      i === current ? 'bg-slate-100 text-ink' : 'text-ink-secondary'
                    }`}
                  >
                    <c.icon className="size-4 shrink-0" aria-hidden />
                    <span className="flex-1 truncate font-medium">{c.label}</span>
                    {c.shortcut !== undefined && <Keys keys={shortcutKeys(c.shortcut)} />}
                    {i === current && c.shortcut === undefined && <CornerDownLeft className="size-3.5 text-ink-muted" aria-hidden />}
                  </div>
                </div>
              );
            })}
          </div>
          <div className="flex items-center gap-4 border-t border-line bg-canvas px-4 py-2 text-[11px] text-ink-muted">
            <span className="inline-flex items-center gap-1.5">
              <Keys keys={['↑', '↓']} /> move
            </span>
            <span className="inline-flex items-center gap-1.5">
              <Keys keys={['↵']} /> run
            </span>
            <span className="ml-auto inline-flex items-center gap-1.5">
              <Keys keys={['?']} /> all shortcuts
            </span>
          </div>
        </div>
      )}
    </dialog>
  );
}
