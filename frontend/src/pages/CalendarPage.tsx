import { useMemo, useRef, useState } from 'react';
import { CircleCheck } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import clsx from 'clsx';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { outreach } from '@/api/outreach';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { IconChip } from '@/components/ui/IconChip';
import { ErrorPanel } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { REASON_STYLE } from '@/lib/kindStyle';
import { momentKey } from '@/lib/reminders';
import {
  MOMENT_LABEL,
  type Moment,
  type MomentKind,
  callbackMoments,
  clientMoments,
  endOfSgDay,
  monthGrid,
  noteMoments,
  sgDate,
  shiftMonth,
  sortMoments,
} from '@/lib/clientCalendar';

const KINDS: MomentKind[] = ['BIRTHDAY', 'MILESTONE', 'ANNIVERSARY', 'CALLBACK', 'NOTE'];
/** The most callbacks Engagement & Outreach returns in one request. */
const QUEUE_LIMIT = 200;
const WEEKDAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

const dayLabel = (date: string) =>
  new Intl.DateTimeFormat('en-SG', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'Asia/Singapore' }).format(
    new Date(`${date}T00:00:00+08:00`),
  );
const monthLabel = (month: string) =>
  new Intl.DateTimeFormat('en-SG', { month: 'long', year: 'numeric', timeZone: 'Asia/Singapore' }).format(
    new Date(`${month}-01T00:00:00+08:00`),
  );

function MomentRow({ moment }: { moment: Moment }) {
  const { done } = moment;
  return (
    <li className="flex flex-wrap items-start gap-x-3 gap-y-1 border-t border-line-subtle py-3 first:border-0">
      <IconChip icon={done ? CircleCheck : REASON_STYLE[moment.kind].icon} tone={done ? 'slate' : REASON_STYLE[moment.kind].tone} />
      <div className="min-w-0 flex-1 basis-40">
        <p className="text-xs font-medium text-ink-secondary">
          {MOMENT_LABEL[moment.kind]}
          {done && ' · Done'}
        </p>
        <Link to={moment.href} className={clsx('text-sm font-medium hover:underline', done ? 'text-ink-muted' : 'text-ink')}>
          {moment.clientName}
        </Link>
        <p className={clsx('text-[13px]', done ? 'text-ink-muted' : 'text-ink-secondary')}>{moment.title}</p>
      </div>
    </li>
  );
}

/** Client moments by day: birthdays, milestone ages, years with the bank and callbacks. Nothing here contacts a client. */
export function CalendarPage() {
  const today = sgDate(new Date());
  const [month, setMonth] = useState(today.slice(0, 7));
  const [selected, setSelected] = useState(today);
  // The day's moments fade in once the Agent picks a day, never on the first paint.
  const [picked, setPicked] = useState(false);
  const dayPanel = useRef<HTMLElement>(null);
  const [view, setView] = useState<'month' | 'list'>('month');
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients });

  const weeks = monthGrid(month);
  const from = weeks[0][0].date;
  const to = weeks[weeks.length - 1][6].date;
  // Open callbacks due by the last day the grid shows; overdue ones come first, so ask for the most the service allows.
  const until = endOfSgDay(to);
  const queue = useQuery({
    queryKey: ['calendar', 'outreach-queue', until],
    queryFn: () => outreach.queue({ until, limit: QUEUE_LIMIT }),
  });
  const reminders = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to) });
  const byDate = useMemo(() => {
    // A reminder the Agent marked done stays on its day, dimmed, so the calendar still shows what happened.
    const done = new Set((reminders.data?.states ?? []).filter((s) => s.status === 'DONE').map((s) => `${s.clientId}|${s.key}`));
    const moments = sortMoments([
      ...clientMoments(clients.data ?? [], from, to),
      ...callbackMoments(queue.data?.items ?? [], clients.data ?? []).filter((m) => m.date >= from && m.date <= to),
      ...noteMoments(reminders.data?.notes ?? []),
    ]).map((m) => (done.has(`${m.clientId}|${momentKey(m)}`) ? { ...m, done: true } : m));
    const grouped = new Map<string, Moment[]>();
    for (const m of moments) grouped.set(m.date, [...(grouped.get(m.date) ?? []), m]);
    return grouped;
  }, [clients.data, queue.data, reminders.data, from, to]);
  const inMonth = [...byDate.entries()].filter(([date]) => date.startsWith(month));
  const dayMoments = byDate.get(selected) ?? [];

  const goTo = (target: string) => {
    setMonth(target);
    setSelected(target === today.slice(0, 7) ? today : `${target}-01`);
  };

  return (
    <>
      <TopBar crumbs={[{ label: 'Calendar' }]} />
      <PageHeader
        title="Calendar"
        description="Birthdays, milestone ages, years with the bank, callbacks and your note reminders for your clients."
        actions={
          <Segmented
            label="View"
            value={view}
            onChange={setView}
            options={[
              { value: 'month', label: 'Month' },
              { value: 'list', label: 'List' },
            ]}
          />
        }
      />
      {clients.error ? <ErrorPanel error={clients.error} onRetry={() => clients.refetch()} className="mb-4" /> : null}
      <div className="mb-3 flex flex-wrap gap-2">
        {KINDS.map((kind) => (
          <span key={kind} className="inline-flex items-center gap-1.5 text-xs text-ink-secondary">
            <IconChip icon={REASON_STYLE[kind].icon} tone={REASON_STYLE[kind].tone} size="sm" />
            {MOMENT_LABEL[kind]}
          </span>
        ))}
      </div>

      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-line-subtle px-4 py-3">
          <h2 className="text-base font-semibold text-ink">{monthLabel(month)}</h2>
          <div className="flex gap-2">
            <Button size="sm" variant="secondary" onClick={() => goTo(shiftMonth(month, -1))}>
              Previous
            </Button>
            <Button size="sm" variant="secondary" onClick={() => goTo(today.slice(0, 7))} disabled={month === today.slice(0, 7)}>
              This month
            </Button>
            <Button size="sm" variant="secondary" onClick={() => goTo(shiftMonth(month, 1))}>
              Next
            </Button>
          </div>
        </div>

        {view === 'month' ? (
          <div className="lg:grid lg:grid-cols-[minmax(0,1fr)_20rem]">
            <div className="min-w-0">
              <div className="grid grid-cols-7 border-b border-line-subtle">
                {WEEKDAYS.map((d) => (
                  <div key={d} className="px-2 py-2 text-center text-xs font-medium text-ink-muted">
                    {d}
                  </div>
                ))}
              </div>
              <div className="grid grid-cols-7">
                {weeks.flat().map((cell) => {
                  const moments = byDate.get(cell.date) ?? [];
                  const isSelected = cell.date === selected;
                  return (
                    <button
                      key={cell.date}
                      type="button"
                      onClick={() => {
                        setPicked(true);
                        setSelected(cell.date);
                        // Below lg the day's moments sit under the whole month, so bring them into view. From lg they
                        // sit beside the grid and the page stays put.
                        if (!matchMedia('(min-width: 64rem)').matches) {
                          requestAnimationFrame(() =>
                            dayPanel.current?.scrollIntoView({
                              block: 'nearest',
                              behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth',
                            }),
                          );
                        }
                      }}
                      aria-pressed={isSelected}
                      aria-label={`${dayLabel(cell.date)}${moments.length ? `, ${moments.length} ${moments.length === 1 ? 'moment' : 'moments'}` : ''}`}
                      className={clsx(
                        'flex min-h-24 min-w-0 flex-col gap-1 border-b border-r border-line-subtle p-1.5 text-left transition-colors [&:nth-child(7n)]:border-r-0',
                        cell.inMonth ? 'bg-white' : 'bg-slate-50/60',
                        isSelected ? 'ring-2 ring-inset ring-ink/60' : 'hover:bg-slate-50',
                      )}
                    >
                      <span
                        className={clsx(
                          'inline-flex size-6 items-center justify-center rounded-full text-xs',
                          cell.date === today ? 'bg-ink font-semibold text-white' : cell.inMonth ? 'text-ink' : 'text-ink-muted',
                        )}
                      >
                        {cell.day}
                      </span>
                      {moments.slice(0, 2).map((m) => (
                        <span key={m.id} className="flex min-w-0 items-center gap-1 text-[11px] text-ink-secondary">
                          <span
                            className={`size-1.5 shrink-0 rounded-full ${m.done ? 'bg-slate-300' : REASON_STYLE[m.kind].dot}`}
                            aria-hidden
                          />
                          <span className={clsx('truncate', m.done && 'text-ink-muted line-through')}>{m.clientName}</span>
                        </span>
                      ))}
                      {moments.length > 2 && <span className="text-[11px] text-ink-muted">+{moments.length - 2} more</span>}
                    </button>
                  );
                })}
              </div>
            </div>
            <section ref={dayPanel} aria-label="Selected day" className="scroll-mb-4 border-line-subtle p-4 lg:border-l">
              <div key={selected} className={picked ? 'animate-[fade-in_150ms_var(--ease-out)]' : undefined}>
                <h3 className="text-sm font-semibold text-ink">{dayLabel(selected)}</h3>
                {dayMoments.length ? (
                  <ul className="mt-2">
                    {dayMoments.map((m) => (
                      <MomentRow key={m.id} moment={m} />
                    ))}
                  </ul>
                ) : (
                  <p className="mt-2 text-[13px] text-ink-muted">Nothing on this day.</p>
                )}
              </div>
            </section>
          </div>
        ) : (
          <div className="px-4 pb-2">
            {inMonth.length ? (
              inMonth.map(([date, moments]) => (
                <section key={date} className="pt-4">
                  <h3 className="border-b border-line-subtle pb-2 text-sm font-semibold text-ink">{dayLabel(date)}</h3>
                  <ul>
                    {moments.map((m) => (
                      <MomentRow key={m.id} moment={m} />
                    ))}
                  </ul>
                </section>
              ))
            ) : (
              <p className="py-6 text-[13px] text-ink-muted">Nothing this month.</p>
            )}
          </div>
        )}
      </Card>
    </>
  );
}
