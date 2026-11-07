import { Mic } from 'lucide-react';
import { SHORTCUTS, withShortcut } from '@/lib/shortcuts';
import { ClientMemoryDialog } from './ClientMemoryDialog';

/**
 * The Agent's way into client memory from anywhere in the app: after a call, press Debrief (or ⌥D), pick the client and
 * talk. A client's own page has Add to memory instead, already for that client. The shell owns `open` so the shortcut
 * and the command palette can open it too.
 */
export function DebriefButton({ open, onOpenChange, hint }: { open: boolean; onOpenChange: (open: boolean) => void; hint?: boolean }) {
  return (
    <>
      <button
        type="button"
        onClick={() => onOpenChange(true)}
        className="relative inline-flex h-8 items-center gap-1.5 rounded-lg border border-line px-2.5 text-[13px] font-medium text-ink-secondary hover:bg-slate-50 hover:text-ink transition-colors"
        title={withShortcut('Add what a client shared to their memory', 'debrief')}
        aria-keyshortcuts={SHORTCUTS.debrief.aria(true)}
      >
        <Mic className="size-3.5" aria-hidden />
        Debrief
        {hint !== undefined && <HeaderHint shown={hint} letter="D" />}
      </button>
      <ClientMemoryDialog open={open} onClose={() => onOpenChange(false)} />
    </>
  );
}

/** The letter under a header button while ⌥ is held, like the sidebar's numbers. */
export function HeaderHint({ shown, letter }: { shown: boolean; letter: string }) {
  return (
    <kbd
      aria-hidden
      className={`pointer-events-none absolute -bottom-2.5 left-1/2 grid h-5 min-w-5 -translate-x-1/2 place-items-center rounded border border-line bg-white px-1 font-sans text-[11px] font-medium text-ink-secondary shadow-[0_1px_0_rgb(15_23_42/0.06)] transition-[opacity,translate] duration-150 ease-out motion-reduce:transition-none ${
        shown ? 'translate-y-0 opacity-100' : '-translate-y-0.5 opacity-0'
      }`}
    >
      {letter}
    </kbd>
  );
}
