import { useState } from 'react';
import { CallbacksUnavailable, SourcesUnavailable } from '@/components/followUps/CallbacksUnavailable';
import { FollowUpPanel } from '@/components/followUps/FollowUpPanel';
import { FollowUpRow } from '@/components/followUps/FollowUpRow';
import { useFollowUps } from '@/components/followUps/useFollowUps';
import { TopBar } from '@/components/layout/TopBarSlot';
import { PageHeader } from '@/components/ui/Card';
import { leavingClass, useDepartures } from '@/components/ui/useDepartures';
import { ErrorPanel } from '@/components/ui/misc';
import { COLUMN_LABEL, COLUMNS, type FollowUpColumn } from '@/lib/followUps';

/** On a phone the columns stack, so each shows this many before "Show more"; wider screens scroll each column instead. */
const STACKED_SHOWN = 5;

/**
 * The clients to get back to, in columns by when: overdue, today and this week. Each client shows once with every
 * reason; opening one gives the follow-up panel. On wider screens the board fills the window and each column scrolls on
 * its own, so the page never grows long.
 */
export function FollowUpsPage() {
  const { today, items, error, loading, callbacksUnavailable, unavailable, retryCallbacks } = useFollowUps();
  const [openId, setOpenId] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<FollowUpColumn[]>([]);
  const open = items.find((f) => f.clientId === openId) ?? null;
  // Keyed by column too, so a snoozed client fades out of the column it left.
  const board = useDepartures(loading ? undefined : items, (f) => `${f.clientId}:${f.column}`, 'board');

  return (
    <>
      <TopBar crumbs={[{ label: 'Client Memory' }]} />
      <PageHeader
        title="Client Memory"
        description="The clients to get back to, and why: what they shared with you, what you promised, and callbacks they asked for."
      />
      {callbacksUnavailable && !error && !loading && (
        <div className="mb-4">
          <CallbacksUnavailable onRetry={retryCallbacks} />
        </div>
      )}
      {unavailable.length > 0 && !error && !loading && (
        <div className="mb-4">
          <SourcesUnavailable missing={unavailable} onRetry={retryCallbacks} />
        </div>
      )}
      {error ? (
        <ErrorPanel error={error} />
      ) : loading ? (
        <p className="text-[13px] text-ink-muted">Loading follow-ups…</p>
      ) : (
        <div data-follow-up-board className="grid items-start gap-4 md:grid-cols-3">
          {COLUMNS.map((column) => {
            const rows = board.filter(({ item }) => item.column === column);
            const count = rows.filter(({ leaving }) => !leaving).length;
            const all = expanded.includes(column);
            return (
              <section
                key={column}
                aria-labelledby={`follow-ups-${column}`}
                className="flex min-w-0 flex-col rounded-lg border border-line bg-subtle md:max-h-[calc(100dvh-13rem)]"
              >
                <h2
                  id={`follow-ups-${column}`}
                  className={`flex shrink-0 items-baseline gap-2 px-3 pt-3 pb-2 text-sm font-semibold ${column === 'OVERDUE' && count ? 'text-rose-600' : 'text-ink'}`}
                >
                  {COLUMN_LABEL[column]}
                  <span className="font-mono text-xs font-normal text-ink-muted tnum">{count}</span>
                </h2>
                {rows.length === 0 ? (
                  <p className="mx-3 mb-3 rounded-lg border border-dashed border-line px-3 py-4 text-center text-xs text-ink-muted">
                    Nothing here
                  </p>
                ) : (
                  <ul className="grid min-h-0 gap-2 px-3 pb-3 md:overflow-y-auto">
                    {rows.map(({ item: followUp, leaving }, i) => (
                      <li
                        key={followUp.clientId}
                        inert={leaving}
                        // Rows that "Show more" reveals rise in, so it's clear where the list grew.
                        className={`${i < STACKED_SHOWN ? '' : all ? 'max-md:animate-[rise-in_220ms_var(--ease-out)]' : 'max-md:hidden'} ${leaving ? leavingClass : ''}`}
                      >
                        <FollowUpRow followUp={followUp} today={today} onOpen={() => setOpenId(followUp.clientId)} />
                      </li>
                    ))}
                  </ul>
                )}
                {!all && count > STACKED_SHOWN && (
                  <button
                    type="button"
                    onClick={() => setExpanded((e) => [...e, column])}
                    className="mx-3 mb-3 rounded-lg py-1.5 text-xs font-medium text-ink-secondary hover:bg-slate-100 md:hidden transition-colors"
                  >
                    Show {count - STACKED_SHOWN} more
                  </button>
                )}
              </section>
            );
          })}
        </div>
      )}
      <FollowUpPanel followUp={open} today={today} onClose={() => setOpenId(null)} />
    </>
  );
}
