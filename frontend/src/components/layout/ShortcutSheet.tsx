import { Dialog } from '@/components/ui/Dialog';
import { isMac, SHORTCUTS, type ShortcutAction } from '@/lib/shortcuts';
import { Keys } from './CommandPalette';

/** What `?` opens: every key the app answers to, with the ones this user can't use left out. */
export function ShortcutSheet({ open, onClose, actions }: { open: boolean; onClose: () => void; actions: ShortcutAction[] }) {
  const mac = isMac();
  const opt = mac ? '⌥' : 'Alt';
  const rows: Array<{ label: string; keys: string[] }> = [
    ...actions.map((a) => ({ label: SHORTCUTS[a].label, keys: SHORTCUTS[a].keys(mac) })),
    { label: 'Open the command palette (also)', keys: [opt, 'K'] },
    { label: 'Go to a sidebar tab', keys: [opt, '1–9'] },
    { label: 'Show the sidebar numbers', keys: [`Hold ${opt}`] },
  ];
  return (
    <Dialog open={open} onClose={onClose} title="Keyboard shortcuts" description="Letter keys are ignored while you type in a field.">
      <ul className="divide-y divide-line">
        {rows.map((r) => (
          <li key={r.label} className="flex items-center justify-between py-2.5 text-[13px] text-ink">
            {r.label}
            <Keys keys={r.keys} />
          </li>
        ))}
      </ul>
    </Dialog>
  );
}
