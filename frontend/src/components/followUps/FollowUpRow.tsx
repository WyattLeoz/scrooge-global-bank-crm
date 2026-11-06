import { IconChip } from '@/components/ui/IconChip';
import { type ClientFollowUp, KIND_LABEL, whenLabel } from '@/lib/followUps';
import { REASON_STYLE } from '@/lib/kindStyle';

const SHOWN_REASONS = 3;

/** One client to follow up with, on one or two short lines: who, and every reason as a chip. Opens the panel. */
export function FollowUpRow({ followUp, today, onOpen }: { followUp: ClientFollowUp; today: string; onOpen: () => void }) {
  const first = followUp.reasons[0];
  const more = followUp.reasons.length - SHOWN_REASONS;
  return (
    <button
      type="button"
      onClick={onOpen}
      className="flex w-full items-start gap-2.5 rounded-lg border border-line bg-white px-3 py-2 text-left hover:border-slate-300 hover:bg-slate-50 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-slate-900 transition-colors"
    >
      <span className="mt-0.5">
        <IconChip icon={REASON_STYLE[first.kind].icon} tone={first.column === 'OVERDUE' ? 'red' : REASON_STYLE[first.kind].tone} />
      </span>
      <span className="min-w-0 flex-1">
        <span className="flex items-baseline justify-between gap-2">
          <span className="min-w-0 truncate text-[13px] font-semibold text-ink">{followUp.clientName}</span>
          <span
            className={`shrink-0 text-xs tnum first-letter:uppercase ${first.column === 'OVERDUE' ? 'text-rose-600' : 'text-ink-muted'}`}
          >
            {whenLabel(first, today)}
          </span>
        </span>
        <span className="mt-1 flex flex-wrap gap-1">
          {followUp.reasons.slice(0, SHOWN_REASONS).map((r) => (
            <span key={r.id} className="rounded bg-slate-100 px-1.5 py-0.5 text-[11px] text-ink-secondary">
              {KIND_LABEL[r.kind]}
              {r !== first && ` · ${whenLabel(r, today)}`}
            </span>
          ))}
          {more > 0 && <span className="px-1 py-0.5 text-[11px] text-ink-muted">+{more}</span>}
          {followUp.openCases.length > 0 && (
            <span className="rounded bg-amber-100 px-1.5 py-0.5 text-[11px] font-medium text-amber-900">
              {followUp.openCases.length === 1 ? 'Open case' : `${followUp.openCases.length} open cases`}
            </span>
          )}
        </span>
      </span>
    </button>
  );
}
