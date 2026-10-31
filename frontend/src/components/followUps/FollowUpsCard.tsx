import { useState } from 'react';
import { ListChecks } from 'lucide-react';
import { ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { COLUMN_LABEL, type FollowUpColumn } from '@/lib/followUps';
import { FollowUpPanel } from './FollowUpPanel';
import { FollowUpRow } from './FollowUpRow';
import { useFollowUps } from './useFollowUps';

const SHOWN: FollowUpColumn[] = ['OVERDUE', 'TODAY'];
/** Overview stays short: the most pressing few, and the rest on the Follow-ups page. */
const MAX_ROWS = 5;

/** The clients overdue or due today, on Overview. The whole week is on the Follow-ups page. */
export function FollowUpsCard() {
  const { today, items, error, loading } = useFollowUps();
  const [openId, setOpenId] = useState<string | null>(null);
  const now = items.filter((f) => SHOWN.includes(f.column));
  const shown = now.slice(0, MAX_ROWS);
  const rest = items.length - shown.length;
  const open = items.find((f) => f.clientId === openId) ?? null;

  return (
    <Card>
      <div className="flex items-center justify-between border-b border-line px-5 py-4">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-ink">
          <ListChecks className="size-4 text-ink-muted" aria-hidden />
          Follow-ups
          {now.length > 0 && <span className="font-mono text-xs font-normal text-ink-muted tnum">{now.length}</span>}
        </h2>
        <ButtonLink to="/app/follow-ups" size="sm">
          {rest > 0 ? `Open follow-ups · ${rest} more` : 'Open follow-ups'}
        </ButtonLink>
      </div>
      {error ? (
        <ErrorPanel error={error} className="m-4" />
      ) : loading ? (
        <p className="px-5 py-4 text-[13px] text-ink-muted">Loading follow-ups…</p>
      ) : now.length === 0 ? (
        <EmptyState
          title="Nothing overdue or due today"
          message="Birthdays, milestones, your notes and promises, and callbacks show up here when they're due."
        />
      ) : (
        <div className="grid gap-4 p-4 sm:grid-cols-2">
          {SHOWN.map((column) => {
            const rows = shown.filter((f) => f.column === column);
            return (
              <section key={column} aria-label={COLUMN_LABEL[column]}>
                <h3
                  className={`mb-2 text-xs font-semibold ${column === 'OVERDUE' && rows.length ? 'text-rose-600' : 'text-ink-secondary'}`}
                >
                  {COLUMN_LABEL[column]}{' '}
                  <span className="font-mono font-normal text-ink-muted tnum">{now.filter((f) => f.column === column).length}</span>
                </h3>
                {rows.length === 0 ? (
                  <p className="text-xs text-ink-muted">Nothing here</p>
                ) : (
                  <ul className="grid gap-2">
                    {rows.map((followUp) => (
                      <li key={followUp.clientId}>
                        <FollowUpRow followUp={followUp} today={today} onOpen={() => setOpenId(followUp.clientId)} />
                      </li>
                    ))}
                  </ul>
                )}
              </section>
            );
          })}
        </div>
      )}
      <FollowUpPanel followUp={open} today={today} onClose={() => setOpenId(null)} />
    </Card>
  );
}
