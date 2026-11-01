import { useState } from 'react';
import { Mic } from 'lucide-react';
import { ClientMemoryDialog } from './ClientMemoryDialog';

/**
 * The Agent's way into client memory from anywhere in the app: after a call, press Debrief, pick the client and talk.
 * A client's own page has Add to memory instead, already for that client.
 */
export function DebriefButton() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-line px-2.5 text-[13px] font-medium text-ink-secondary hover:bg-slate-50 hover:text-ink transition-colors"
        title="Add what a client shared to their memory"
      >
        <Mic className="size-3.5" aria-hidden />
        Debrief
      </button>
      <ClientMemoryDialog open={open} onClose={() => setOpen(false)} />
    </>
  );
}
