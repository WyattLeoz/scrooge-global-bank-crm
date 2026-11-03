import { useState } from 'react';
import { ChevronRight } from 'lucide-react';
import { Pill, type Tone } from '@/components/ui/Badge';
import { arrowNudge, ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { ErrorPanel, Monogram } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { leavingClass, useDepartures } from '@/components/ui/useDepartures';
import { COLUMN_LABEL, COLUMNS, type ClientFollowUp, type FollowUpColumn, KIND_LABEL, whenLabel } from '@/lib/followUps';
import { CallbacksUnavailable, SourcesUnavailable } from './CallbacksUnavailable';
import { FollowUpPanel } from './FollowUpPanel';
import { useFollowUps } from './useFollowUps';

/** Overview stays short: the most pressing few per tab, and the rest on the Follow-ups page. */
const MAX_ROWS = 5;
const TONE: Record<FollowUpColumn, Tone> = { OVERDUE: 'rose', TODAY: 'amber', WEEK: 'slate' };
const EMPTY: Record<FollowUpColumn, string> = {
  OVERDUE: 'Nothing overdue',
  TODAY: 'Nothing due today',
  WEEK: 'Nothing else due this week',
};

function initialsOf(name: string) {
  const parts = name.split(/\s+/).filter(Boolean);
  return `${parts[0]?.[0] ?? ''}${parts.length > 1 ? parts[parts.length - 1][0] : ''}`.toUpperCase();
}

/** The week's follow-ups on Overview, one tab per due column. Each row opens the follow-up panel. */
export function FollowUpsCard() {
  const { today, items, error, loading, callbacksUnavailable, unavailable, retryCallbacks } = useFollowUps();
  const [chosen, setChosen] = useState<FollowUpColumn | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const count = (column: FollowUpColumn) => items.filter((f) => f.column === column).length;
  // Start on the most pressing column that has anything in it.
  const column = chosen ?? COLUMNS.find((c) => count(c) > 0) ?? 'OVERDUE';
  const rows = items.filter((f) => f.column === column);
  const shown = rows.slice(0, MAX_ROWS);
  // One the agent dealt with fades out of the tab rather than vanishing; switching tabs plays no exit.
  const drawn = useDepartures(loading ? undefined : shown, (f) => f.clientId, column);
  const open = items.find((f) => f.clientId === openId) ?? null;

  return (
    <Card className="flex flex-col">
      <div className="flex flex-wrap items-start justify-between gap-3 px-4 pt-4">
        <div>
          <h2 className="text-sm font-semibold text-ink">Follow-ups</h2>
          <p className="text-[13px] text-ink-muted">Callbacks, promises and notes from client memory</p>
        </div>
        <Segmented
          label="Follow-ups by due date"
          value={column}
          onChange={setChosen}
          options={COLUMNS.map((c) => ({
            value: c,
            label: (
              <>
                {COLUMN_LABEL[c]} <span className="ml-1 text-ink-muted tnum">{loading ? '–' : count(c)}</span>
              </>
            ),
          }))}
        />
      </div>

      <div className="flex min-h-56 flex-1 flex-col pt-2">
        {callbacksUnavailable && !error && !loading && (
          <div className="px-4 pb-1">
            <CallbacksUnavailable onRetry={retryCallbacks} />
          </div>
        )}
        {unavailable.length > 0 && !error && !loading && (
          <div className="px-4 pb-1">
            <SourcesUnavailable missing={unavailable} onRetry={retryCallbacks} />
          </div>
        )}
        {error ? (
          <ErrorPanel error={error} className="m-4" />
        ) : loading ? (
          <p className="px-4 py-3 text-[13px] text-ink-muted">Loading follow-ups…</p>
        ) : drawn.length === 0 ? (
          <div className="flex flex-1 flex-col items-center justify-center px-6 py-8 text-center">
            <p className="text-[13px] font-semibold text-ink">{EMPTY[column]}</p>
            <p className="mt-1 max-w-sm text-[13px] text-ink-secondary">
              Birthdays, milestones, your notes and promises, and callbacks show up here when they're due.
            </p>
          </div>
        ) : (
          <ul aria-label={`${COLUMN_LABEL[column]} follow-ups`} className="divide-y divide-line-subtle">
            {drawn.map(({ item: followUp, leaving }) => (
              <li key={followUp.clientId} inert={leaving} className={leaving ? leavingClass : undefined}>
                <FollowUpItem followUp={followUp} today={today} onOpen={() => setOpenId(followUp.clientId)} />
              </li>
            ))}
          </ul>
        )}
        {rows.length > shown.length && (
          <div className="mt-auto border-t border-line-subtle px-4 py-2.5">
            <ButtonLink to="/app/follow-ups" size="sm" variant="ghost">
              {rows.length - shown.length} more in Client Memory
            </ButtonLink>
          </div>
        )}
      </div>
      <FollowUpPanel followUp={open} today={today} onClose={() => setOpenId(null)} />
    </Card>
  );
}

function FollowUpItem({ followUp, today, onOpen }: { followUp: ClientFollowUp; today: string; onOpen: () => void }) {
  const first = followUp.reasons[0];
  const more = followUp.reasons.length - 1;
  const when = whenLabel(first, today);
  return (
    <button
      type="button"
      onClick={onOpen}
      className="group/arrow flex w-full items-center gap-3 px-4 py-3 text-left transition-colors hover:bg-slate-50 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-slate-900"
    >
      <Monogram text={initialsOf(followUp.clientName)} />
      <span className="min-w-0 flex-1">
        <span className="block truncate text-[13px] font-semibold text-ink" title={followUp.clientName}>
          {followUp.clientName}
        </span>
        <span className="block truncate text-[13px] text-ink-muted" title={first.title}>
          {KIND_LABEL[first.kind]} · {first.title}
          {more > 0 && ` · +${more} more`}
        </span>
      </span>
      {followUp.openCases.length > 0 && (
        <span className="hidden sm:inline-flex" title="This client has a case still open">
          <Pill tone="amber">Open case</Pill>
        </span>
      )}
      <span className="hidden sm:inline-flex">
        <Pill tone={TONE[followUp.column]}>{when.charAt(0).toUpperCase() + when.slice(1)}</Pill>
      </span>
      <ChevronRight className={`size-4 shrink-0 text-ink-muted ${arrowNudge}`} aria-hidden />
    </button>
  );
}
