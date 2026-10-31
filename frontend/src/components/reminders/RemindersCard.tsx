import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { BellRing, Check, Clock, Mail } from 'lucide-react';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { outreach } from '@/api/outreach';
import { Pill, type Tone } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { sgDate } from '@/lib/clientCalendar';
import { describeError } from '@/lib/errors';
import {
  addDays,
  buildReminders,
  REMINDER_LABEL,
  type Reminder,
  type ReminderKind,
  type ReminderSection,
  reminderWindow,
  SECTION_LABEL,
} from '@/lib/reminders';
import { DraftEmailDialog } from './DraftEmailDialog';

const TONE: Record<ReminderKind, Tone> = {
  BIRTHDAY: 'rose',
  MILESTONE: 'sky',
  ANNIVERSARY: 'emerald',
  CALLBACK: 'amber',
  NOTE: 'slate',
};
const SECTIONS: ReminderSection[] = ['OVERDUE', 'TODAY', 'UPCOMING'];

/** The Agent's reminders on Overview: what is overdue, due today and coming up, with a drafted email where it fits. */
export function RemindersCard() {
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const queryClient = useQueryClient();
  const toast = useToast();
  const [drafting, setDrafting] = useState<Reminder | null>(null);
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients });
  const queue = useQuery({ queryKey: ['calendar', 'outreach-queue'], queryFn: () => outreach.today({ limit: 200 }) });
  const stored = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to) });

  const setState = useMutation({
    mutationFn: ({ reminder, status, snoozedUntil }: { reminder: Reminder; status: 'DONE' | 'SNOOZED'; snoozedUntil?: string }) =>
      clientManagement.setReminder(reminder.clientId, reminder.key, { status, snoozedUntil: snoozedUntil ?? null }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['reminders'] }),
    onError: (error) => toast(describeError(error).message),
  });

  const error = clients.error ?? stored.error;
  const loading = clients.isPending || stored.isPending;
  const reminders =
    clients.data && stored.data
      ? buildReminders({
          today,
          clients: clients.data,
          queue: queue.data?.items ?? [],
          notes: stored.data.notes,
          states: stored.data.states,
        })
      : [];

  return (
    <Card>
      <div className="flex items-center justify-between border-b border-line px-5 py-4">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-ink">
          <BellRing className="size-4 text-ink-muted" aria-hidden />
          Reminders
          {reminders.length > 0 && <span className="font-mono text-xs font-normal text-ink-muted tnum">{reminders.length}</span>}
        </h2>
        <ButtonLink to="/app/calendar" size="sm">
          Calendar
        </ButtonLink>
      </div>
      {error ? (
        <ErrorPanel error={error} className="m-4" />
      ) : loading ? (
        <p className="px-5 py-4 text-[13px] text-ink-muted">Loading reminders…</p>
      ) : reminders.length === 0 ? (
        <EmptyState
          title="Nothing to remember right now"
          message="Birthdays, milestones, callbacks and your note reminders show up here."
        />
      ) : (
        SECTIONS.map((section) => {
          const items = reminders.filter((r) => r.section === section);
          if (!items.length) return null;
          return (
            <section key={section} aria-label={SECTION_LABEL[section]}>
              <h3
                className={`border-b border-line-subtle px-5 pt-3 pb-2 text-xs font-semibold ${section === 'OVERDUE' ? 'text-rose-600' : 'text-ink-secondary'}`}
              >
                {SECTION_LABEL[section]} <span className="font-mono font-normal text-ink-muted tnum">{items.length}</span>
              </h3>
              <ul className="divide-y divide-line-subtle">
                {items.map((r) => (
                  <ReminderRow
                    key={`${r.clientId}|${r.key}`}
                    reminder={r}
                    today={today}
                    busy={setState.isPending && setState.variables?.reminder.key === r.key}
                    onDraft={() => setDrafting(r)}
                    onDone={() => setState.mutate({ reminder: r, status: 'DONE' })}
                    onSnooze={(until) => setState.mutate({ reminder: r, status: 'SNOOZED', snoozedUntil: until })}
                  />
                ))}
              </ul>
            </section>
          );
        })
      )}
      <DraftEmailDialog
        reminder={drafting}
        onClose={() => setDrafting(null)}
        onSent={(reminder, to) => {
          setDrafting(null);
          setState.mutate({ reminder, status: 'DONE' }, { onSuccess: () => toast(`Sent to ${to} from your Gmail. Reminder marked done.`) });
        }}
      />
    </Card>
  );
}

function ReminderRow({
  reminder: r,
  today,
  busy,
  onDraft,
  onDone,
  onSnooze,
}: {
  reminder: Reminder;
  today: string;
  busy: boolean;
  onDraft: () => void;
  onDone: () => void;
  onSnooze: (until: string) => void;
}) {
  const [snoozing, setSnoozing] = useState(false);
  return (
    <li className="flex flex-wrap items-start gap-x-3 gap-y-2 px-5 py-3">
      <Pill tone={TONE[r.kind]}>{REMINDER_LABEL[r.kind]}</Pill>
      <div className="min-w-0 flex-1 basis-52">
        <p className="text-[13px] text-ink">
          <Link to={r.href} className="font-semibold hover:underline">
            {r.clientName}
          </Link>{' '}
          <span className="text-ink-secondary">· {r.title}</span>
        </p>
        <p className="mt-0.5 text-xs text-ink-muted">{r.why}</p>
      </div>
      <div className="flex flex-wrap items-center gap-1">
        {snoozing ? (
          <>
            <span className="text-xs text-ink-muted">Snooze until</span>
            <Button size="sm" variant="ghost" onClick={() => onSnooze(addDays(today, 1))} disabled={busy}>
              Tomorrow
            </Button>
            <Button size="sm" variant="ghost" onClick={() => onSnooze(addDays(today, 7))} disabled={busy}>
              Next week
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setSnoozing(false)}>
              Cancel
            </Button>
          </>
        ) : (
          <>
            {r.draftable && (
              <Button size="sm" icon={<Mail className="size-3.5" />} onClick={onDraft}>
                Draft email
              </Button>
            )}
            <Button size="sm" variant="ghost" icon={<Check className="size-3.5" />} onClick={onDone} loading={busy}>
              Done
            </Button>
            <Button size="sm" variant="ghost" icon={<Clock className="size-3.5" />} onClick={() => setSnoozing(true)}>
              Snooze
            </Button>
          </>
        )}
      </div>
    </li>
  );
}
