import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CalendarClock, ChevronDown, ChevronRight, Mic } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import type { ClientMeeting } from '@/api/clientRequests';
import { ApiError } from '@/api/http';
import { outreach } from '@/api/outreach';
import type { Attempt } from '@/api/outreachTypes';
import { useCasesApi, useMailboxApi } from '@/api/useCasesApi';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Monogram, Notice } from '@/components/ui/misc';
import { sgDate } from '@/lib/clientCalendar';
import { buildBrief, dueLabel, endedAgo, meetingWhen } from '@/lib/meetingBrief';
import { reminderWindow } from '@/lib/reminders';
import { notesKey } from '@/pages/clients/ClientNotes';
import { ClientMemoryDialog } from './ClientMemoryDialog';

const AGENDA_KEY = ['client-memory', 'agenda'];

/** Shared by Overview and the client page, so both read the calendar once a minute at most. */
export function useClientAgenda() {
  const mailbox = useMailboxApi();
  return useQuery({ queryKey: AGENDA_KEY, queryFn: mailbox.agenda, staleTime: 60_000, retry: 1 });
}

function initialsOf(name: string) {
  const parts = name.split(/\s+/).filter(Boolean);
  return `${parts[0]?.[0] ?? ''}${parts.length > 1 ? parts[parts.length - 1][0] : ''}`.toUpperCase();
}

const key = (m: ClientMeeting) => `${m.eventId}|${m.clientId}`;

/**
 * Overview: the Agent's meetings with their clients in the next 7 days, from their own Google Calendar, each opening a
 * brief of what is already known. The soonest starts open. Above them, meetings that ended in the last 48 hours ask to be
 * debriefed until the Agent does or says there is nothing to add.
 */
export function MeetingBriefsCard() {
  const agenda = useClientAgenda();
  const [open, setOpen] = useState<string | null>(null);
  const meetings = agenda.data?.upcoming ?? [];
  const shown = open ?? (meetings[0] ? key(meetings[0]) : null);

  return (
    <Card>
      <div className="px-4 pt-4">
        <h2 className="flex items-center gap-1.5 text-sm font-semibold text-ink">
          <CalendarClock className="size-4 text-ink-muted" aria-hidden /> Coming up with clients
        </h2>
        <p className="text-[13px] text-ink-muted">A brief before each meeting in your calendar this week, and a debrief after</p>
      </div>
      <DebriefPrompts meetings={agenda.data?.calendar === 'OK' ? agenda.data.toDebrief : []} />
      <div className="px-4 pt-3 pb-4">
        {agenda.isPending ? (
          <p className="text-[13px] text-ink-muted">Reading your calendar…</p>
        ) : agenda.isError ? (
          <Notice tone="rose">Your calendar could not be read. Try again shortly.</Notice>
        ) : agenda.data.calendar === 'NOT_CONNECTED' ? (
          <p className="text-[13px] text-ink-secondary">
            Connect Google Calendar in{' '}
            <Link to="/app/profile/connected-apps" className="font-medium text-ink underline underline-offset-2">
              Connected apps
            </Link>{' '}
            to get a brief before each client meeting.
          </p>
        ) : agenda.data.calendar === 'UNAVAILABLE' ? (
          <Notice tone="amber">{agenda.data.message ?? 'Your calendar could not be read.'}</Notice>
        ) : meetings.length === 0 ? (
          <p className="text-[13px] text-ink-muted">No meetings with your clients in the next 7 days.</p>
        ) : (
          <ul className="divide-y divide-line-subtle rounded-lg border border-line">
            {meetings.map((m) => {
              const expanded = shown === key(m);
              return (
                <li key={key(m)}>
                  <button
                    type="button"
                    aria-expanded={expanded}
                    onClick={() => setOpen(expanded ? '' : key(m))}
                    className="flex w-full items-center gap-3 px-3 py-2.5 text-left hover:bg-slate-50"
                  >
                    <Monogram text={initialsOf(m.clientName)} />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-semibold text-ink">{m.clientName}</span>
                      <span className="block truncate text-xs text-ink-muted">{m.title}</span>
                    </span>
                    <span className="shrink-0 text-xs font-medium text-ink-secondary tnum">{meetingWhen(m, new Date())}</span>
                    {expanded ? (
                      <ChevronDown className="size-4 shrink-0 text-ink-muted" aria-hidden />
                    ) : (
                      <ChevronRight className="size-4 shrink-0 text-ink-muted" aria-hidden />
                    )}
                  </button>
                  {expanded && (
                    <div className="border-t border-line-subtle bg-slate-50/60 px-3 py-3">
                      <ClientBrief clientId={m.clientId} meetingDay={sgDate(m.startsAt)} />
                      <Link
                        to={`/app/clients/${m.clientId}`}
                        className="mt-2 inline-block text-xs font-medium text-ink underline underline-offset-2"
                      >
                        Open {m.clientName.split(' ')[0]}'s page
                      </Link>
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </Card>
  );
}

/**
 * Meetings that just ended, each asking to be debriefed while it is fresh. Debrief opens client memory for that client and
 * day, and the prompt goes once what the Agent gave has been read; Nothing to add puts it away. Always mounted, so the
 * dialog stays open with what was found after its prompt has gone.
 */
function DebriefPrompts({ meetings }: { meetings: ClientMeeting[] }) {
  const mailbox = useMailboxApi();
  const queryClient = useQueryClient();
  const [debriefing, setDebriefing] = useState<ClientMeeting | null>(null);
  const answer = useMutation({
    mutationFn: ({ meeting, outcome }: { meeting: ClientMeeting; outcome: 'DEBRIEFED' | 'DISMISSED' }) =>
      mailbox.answerDebrief({ eventId: meeting.eventId, clientId: meeting.clientId, outcome }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: AGENDA_KEY }),
  });
  const [firstName, ...rest] = (debriefing?.clientName ?? '').split(' ');

  return (
    <>
      {meetings.length > 0 && (
        <section aria-label="Meetings to debrief" className="grid gap-2 px-4 pt-3">
          {meetings.map((m) => {
            const answering = answer.isPending && answer.variables.meeting === m;
            return (
              <div
                key={key(m)}
                className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg border border-line bg-slate-50 px-3 py-2.5"
              >
                <Mic className="size-4 shrink-0 text-ink-muted" aria-hidden />
                <p className="min-w-48 flex-1 text-[13px] text-ink-secondary">
                  <span className="font-medium text-ink">{m.title}</span> with <span className="font-medium text-ink">{m.clientName}</span>{' '}
                  {endedAgo(m, new Date())}. Debrief while it's fresh?
                </p>
                <span className="flex gap-2">
                  <Button
                    size="sm"
                    variant="ghost"
                    disabled={answering}
                    aria-label={`Nothing to add from ${m.title} with ${m.clientName}`}
                    onClick={() => answer.mutate({ meeting: m, outcome: 'DISMISSED' })}
                  >
                    Nothing to add
                  </Button>
                  <Button
                    size="sm"
                    variant="primary"
                    disabled={answering}
                    aria-label={`Debrief ${m.title} with ${m.clientName}`}
                    onClick={() => setDebriefing(m)}
                  >
                    Debrief
                  </Button>
                </span>
              </div>
            );
          })}
          {answer.isError && <p className="text-xs text-rose-700">That could not be saved. Try again.</p>}
        </section>
      )}
      {debriefing && (
        <ClientMemoryDialog
          open
          onClose={() => setDebriefing(null)}
          client={{ clientId: debriefing.clientId, firstName, lastName: rest.join(' ') }}
          meetingDay={sgDate(debriefing.startsAt)}
          onRead={() => answer.mutate({ meeting: debriefing, outcome: 'DEBRIEFED' })}
        />
      )}
    </>
  );
}

/** The client page: a brief before the next meeting with this client, when there is one this week. */
export function NextMeetingBrief({ clientId, firstName }: { clientId: string; firstName: string }) {
  const agenda = useClientAgenda();
  const next = agenda.data?.upcoming.find((m) => m.clientId === clientId);
  if (!next) return null;
  return (
    <Card className="mb-8 p-4">
      <h2 className="flex flex-wrap items-baseline gap-x-2 text-sm font-semibold text-ink">
        <CalendarClock className="size-4 self-center text-ink-muted" aria-hidden /> Before your meeting with {firstName}
        <span className="text-xs font-normal text-ink-secondary tnum">
          {meetingWhen(next, new Date())} · {next.title}
        </span>
      </h2>
      <div className="mt-2">
        <ClientBrief clientId={clientId} meetingDay={sgDate(next.startsAt)} showPinned={false} />
      </div>
    </Card>
  );
}

/**
 * What is already known about one client, read live: pinned facts, notes and promises due by the meeting day, open
 * cases, and the last contact. Each part shows on its own, so one service being down hides only its part.
 */
export function ClientBrief({ clientId, meetingDay, showPinned = true }: { clientId: string; meetingDay: string; showPinned?: boolean }) {
  const today = sgDate(new Date());
  const { from, to } = reminderWindow(today);
  const casesApi = useCasesApi();
  const notes = useQuery({ queryKey: notesKey(clientId), queryFn: () => clientManagement.notes(clientId) });
  const reminders = useQuery({ queryKey: ['reminders', from, to], queryFn: () => clientManagement.reminders(from, to) });
  const cases = useQuery({ queryKey: ['cases', 'by-client'], queryFn: () => casesApi.byClient(), retry: 1 });
  const contact = useQuery({
    queryKey: ['outreach', 'attempts', clientId, 'latest'],
    // Outreach answers 404 for a client it has not synced yet, which has no contact to show.
    queryFn: () =>
      outreach.attempts(clientId, { page: 0, size: 1 }).catch((e: unknown) => {
        if (e instanceof ApiError && e.status === 404) return { items: [] as Attempt[] };
        throw e;
      }),
    retry: 1,
  });
  const done = new Set(
    (reminders.data?.states ?? [])
      .filter((s) => s.clientId === clientId && s.status === 'DONE' && s.key.startsWith('NOTE:'))
      .map((s) => s.key.slice('NOTE:'.length)),
  );
  const brief = buildBrief(
    clientId,
    meetingDay,
    today,
    notes.data?.items ?? [],
    cases.data?.open ?? [],
    contact.data?.items[0] ?? null,
    done,
  );

  if (notes.isPending) return <p className="text-xs text-ink-muted">Putting the brief together…</p>;
  const nothing = brief.pinned.length === 0 && brief.due.length === 0 && brief.cases.length === 0;
  return (
    <div className="grid gap-3 text-[13px] sm:grid-cols-2">
      {showPinned && brief.pinned.length > 0 && (
        <Part title="Pinned facts">
          <ul className="flex flex-wrap gap-1.5">
            {brief.pinned.map((p) => (
              <li key={p} className="rounded-md border border-line bg-white px-2 py-0.5 text-xs text-ink">
                {p}
              </li>
            ))}
          </ul>
        </Part>
      )}
      {brief.due.length > 0 && (
        <Part title="Due by then">
          <ul className="grid gap-1">
            {brief.due.map((d) => (
              <li key={`${d.on}-${d.body}`} className="text-ink">
                {d.body}{' '}
                <span className={`text-xs tnum ${d.on < today ? 'text-rose-700' : 'text-ink-muted'}`}>· {dueLabel(d.on, today)}</span>
              </li>
            ))}
          </ul>
        </Part>
      )}
      {brief.cases.length > 0 && (
        <Part title="Open cases">
          <ul className="grid gap-1">
            {brief.cases.map((c) => (
              <li key={c.caseNumber}>
                <Link to={`/app/cases/${c.caseNumber}`} className="font-mono text-xs text-ink underline underline-offset-2">
                  {c.caseNumber}
                </Link>{' '}
                <span className="text-ink-secondary">{c.text}</span>
              </li>
            ))}
          </ul>
        </Part>
      )}
      <Part title="Last contact">
        <p className="text-ink">
          {contact.isError
            ? 'Contact history could not be read.'
            : contact.isPending
              ? '…'
              : (brief.lastContact ?? 'No contact recorded yet.')}
        </p>
      </Part>
      {nothing && <p className="text-xs text-ink-muted sm:col-span-2">Nothing pinned, due or open for this client.</p>}
      {(notes.isError || cases.isError) && (
        <p className="text-xs text-amber-700 sm:col-span-2">
          {notes.isError ? 'Notes could not be read.' : 'Cases could not be read.'} The brief may be missing something.
        </p>
      )}
    </div>
  );
}

function Part({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section>
      <h3 className="mb-1 text-[11px] font-semibold tracking-wide text-ink-muted uppercase">{title}</h3>
      {children}
    </section>
  );
}
