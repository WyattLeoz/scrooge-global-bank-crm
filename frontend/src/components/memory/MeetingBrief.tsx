import { useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ChevronRight, FileText, Mic } from 'lucide-react';
import calendarLogo from '@/assets/connectors/google-calendar.svg';
import meetLogo from '@/assets/connectors/google-meet.svg';
import { clientManagement } from '@/api/clientManagement';
import type { ClientAgenda, ClientMeeting, NotetakerTranscript } from '@/api/clientRequests';
import { ApiError } from '@/api/http';
import { outreach } from '@/api/outreach';
import type { Attempt } from '@/api/outreachTypes';
import { useCasesApi, useMailboxApi } from '@/api/useCasesApi';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Monogram, Notice } from '@/components/ui/misc';
import { sgDate } from '@/lib/clientCalendar';
import { describeError } from '@/lib/errors';
import { buildBrief, dueLabel, endedAgo, meetingWhen, NOTETAKER_STATUS, notetakerOffer } from '@/lib/meetingBrief';
import { reminderWindow } from '@/lib/reminders';
import { notesKey } from '@/pages/clients/ClientNotes';
import { ClientMemoryDialog } from './ClientMemoryDialog';

const AGENDA_KEY = ['client-memory', 'agenda'];

const LIVE = new Set(['JOINING', 'WAITING', 'IN_CALL']);
const notetakerLive = (agenda: ClientAgenda | undefined) =>
  (agenda?.upcoming ?? []).some((m) => m.notetaker && LIVE.has(m.notetaker.status));

/**
 * Shared by Overview and the client page, so both read the calendar once a minute at most, or every 15 seconds while a
 * notetaker is joining or in a call.
 */
export function useClientAgenda() {
  const mailbox = useMailboxApi();
  return useQuery({
    queryKey: AGENDA_KEY,
    queryFn: mailbox.agenda,
    staleTime: 60_000,
    retry: 1,
    refetchInterval: (query) => (notetakerLive(query.state.data) ? 15_000 : false),
  });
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
  const clientsAt = (eventId: string) => meetings.filter((m) => m.eventId === eventId).length;

  return (
    <Card>
      <div className="px-4 pt-4">
        <h2 className="flex items-center gap-1.5 text-sm font-semibold text-ink">
          <img src={calendarLogo} alt="" width={16} height={16} className="size-4 shrink-0" /> Coming up with clients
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
                    className="flex w-full items-center gap-3 px-3 py-2.5 text-left transition-colors hover:bg-slate-50"
                  >
                    <Monogram text={initialsOf(m.clientName)} />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-semibold text-ink">{m.clientName}</span>
                      <span className="block truncate text-xs text-ink-muted">{m.title}</span>
                    </span>
                    {m.notetaker && LIVE.has(m.notetaker.status) && (
                      <span
                        className={`hidden shrink-0 items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] font-medium sm:inline-flex ${
                          m.notetaker.status === 'WAITING' ? 'bg-amber-100 text-amber-800' : 'bg-slate-100 text-ink-secondary'
                        }`}
                      >
                        <img src={meetLogo} alt="" width={12} height={12} className="size-3 shrink-0" />
                        {m.notetaker.status === 'WAITING' ? 'Notetaker waiting' : 'Notetaker on'}
                      </span>
                    )}
                    <span className="shrink-0 text-xs font-medium text-ink-secondary tnum">{meetingWhen(m, new Date())}</span>
                    <ChevronRight
                      className={`size-4 shrink-0 text-ink-muted transition-[rotate] duration-200 ease-out ${expanded ? 'rotate-90' : ''}`}
                      aria-hidden
                    />
                  </button>
                  {expanded && (
                    <div className="animate-[fade-in_200ms_var(--ease-out)] border-t border-line-subtle bg-slate-50/60 px-3 py-3">
                      {agenda.data.notetaker && <NotetakerControl meeting={m} clients={clientsAt(m.eventId)} />}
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
 * day, and the prompt goes once what the Agent gave has been read; Nothing to add puts it away. A meeting the notetaker
 * sat in also offers its transcript, opened in client memory ready to read; answering the prompt either way deletes it
 * from the notetaker. Always mounted, so the dialog stays open with what was found after its prompt has gone.
 */
function DebriefPrompts({ meetings }: { meetings: ClientMeeting[] }) {
  const mailbox = useMailboxApi();
  const queryClient = useQueryClient();
  const [debriefing, setDebriefing] = useState<{ meeting: ClientMeeting; transcript?: NotetakerTranscript } | null>(null);
  const transcript = useMutation({
    mutationFn: (meeting: ClientMeeting) => mailbox.notetakerTranscript(meeting.notetaker?.id ?? ''),
    onSuccess: (read, meeting) => setDebriefing({ meeting, transcript: read }),
  });
  const answer = useMutation({
    mutationFn: ({ meeting, outcome }: { meeting: ClientMeeting; outcome: 'DEBRIEFED' | 'DISMISSED' }) =>
      mailbox.answerDebrief({ eventId: meeting.eventId, clientId: meeting.clientId, outcome }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: AGENDA_KEY }),
  });
  const [firstName, ...rest] = (debriefing?.meeting.clientName ?? '').split(' ');

  return (
    <>
      {meetings.length > 0 && (
        <section aria-label="Meetings to debrief" className="grid gap-2 px-4 pt-3">
          {meetings.map((m) => {
            const answering = answer.isPending && answer.variables.meeting === m;
            const reading = transcript.isPending && transcript.variables === m;
            return (
              <div
                key={key(m)}
                className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg border border-line bg-slate-50 px-3 py-2.5"
              >
                <Mic className="size-4 shrink-0 text-ink-muted" aria-hidden />
                <p className="min-w-48 flex-1 text-[13px] text-ink-secondary">
                  <span className="font-medium text-ink">{m.title}</span> with <span className="font-medium text-ink">{m.clientName}</span>{' '}
                  {endedAgo(m, new Date())}. Debrief while it's fresh?
                  {m.notetaker?.note && <span className="mt-0.5 block text-amber-800">{m.notetaker.note}</span>}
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
                    variant={m.notetaker?.transcript ? 'secondary' : 'primary'}
                    disabled={answering}
                    aria-label={`Debrief ${m.title} with ${m.clientName}`}
                    onClick={() => setDebriefing({ meeting: m })}
                  >
                    Debrief
                  </Button>
                  {m.notetaker?.transcript && (
                    <Button
                      size="sm"
                      variant="primary"
                      icon={<FileText className="size-3.5" />}
                      disabled={answering || (transcript.isPending && !reading)}
                      loading={reading}
                      aria-label={`Read the notetaker's transcript of ${m.title} with ${m.clientName}`}
                      onClick={() => transcript.mutate(m)}
                    >
                      Read the transcript
                    </Button>
                  )}
                </span>
              </div>
            );
          })}
          {answer.isError && <p className="text-xs text-rose-700">That could not be saved. Try again.</p>}
          {transcript.isError && <p className="text-xs text-rose-700">{describeError(transcript.error).message}</p>}
        </section>
      )}
      {debriefing && (
        <ClientMemoryDialog
          open
          onClose={() => setDebriefing(null)}
          client={{ clientId: debriefing.meeting.clientId, firstName, lastName: rest.join(' ') }}
          meetingDay={sgDate(debriefing.meeting.startsAt)}
          transcript={debriefing.transcript}
          onRead={() => answer.mutate({ meeting: debriefing.meeting, outcome: 'DEBRIEFED' })}
        />
      )}
    </>
  );
}

/**
 * The AI notetaker for one meeting on Google Meet. It is sent only once the Agent ticks that the client agreed, from 15
 * minutes before the start, and can be taken out again if the client changes their mind. It joins as a guest someone in
 * the call lets in; its audio is transcribed in AWS Singapore and none is kept.
 */
function NotetakerControl({ meeting, clients }: { meeting: ClientMeeting; clients: number }) {
  const mailbox = useMailboxApi();
  const queryClient = useQueryClient();
  const [agreed, setAgreed] = useState(false);
  const refresh = () => queryClient.invalidateQueries({ queryKey: AGENDA_KEY });
  const send = useMutation({
    mutationFn: () => mailbox.sendNotetaker({ eventId: meeting.eventId, clientId: meeting.clientId, clientAgreed: agreed }),
    onSuccess: () => {
      setAgreed(false);
      return refresh();
    },
  });
  const stop = useMutation({ mutationFn: (id: string) => mailbox.stopNotetaker(id), onSuccess: refresh });
  const offer = notetakerOffer(meeting, clients, new Date());
  const firstName = meeting.clientName.split(' ')[0];
  // What the panel opened on stays still; sending, taking it out or a new status from the call fades the new state in.
  const state = offer.kind === 'sent' ? offer.notetaker.status : offer.kind;
  const opening = useRef(state);
  const moved = state !== opening.current;
  if (offer.kind === 'none') return null;
  const live = offer.kind === 'sent' ? offer.notetaker.status : null;

  return (
    <section aria-label="AI notetaker" className="mb-3 rounded-lg border border-line bg-white px-3 py-2.5 text-[13px]">
      <h3 className="flex items-center gap-1.5 font-semibold text-ink">
        <img src={meetLogo} alt="" width={16} height={16} className="size-4 shrink-0" /> AI notetaker
      </h3>
      {offer.kind === 'not-one-client' ? (
        <p className="mt-1 text-ink-secondary">The notetaker joins calls with one client, and {offer.clients} of yours are in this one.</p>
      ) : offer.kind === 'too-early' ? (
        <p className="mt-1 text-ink-secondary">You can send it to this Google Meet call from 15 minutes before it starts ({offer.from}).</p>
      ) : offer.kind === 'sent' ? (
        <div
          key={moved ? state : undefined}
          className={`mt-1 flex flex-wrap items-center gap-x-3 gap-y-2 ${moved ? 'animate-[fade-in_180ms_var(--ease-out)]' : ''}`}
        >
          <div className="flex min-w-48 flex-1 items-center gap-2">
            {live === 'IN_CALL' ? (
              // In the call and listening: the microphone's breathing ring, on a dot.
              <span className="motion-listening relative size-2 shrink-0 rounded-full bg-rose-600" aria-hidden />
            ) : live === 'JOINING' || live === 'WAITING' ? (
              <span className="size-2 shrink-0 rounded-full bg-amber-500" aria-hidden />
            ) : null}
            <p role="status" className="text-ink-secondary">
              {offer.notetaker.note ?? NOTETAKER_STATUS[offer.notetaker.status]}
            </p>
          </div>
          {LIVE.has(offer.notetaker.status) && (
            <Button size="sm" variant="ghost" loading={stop.isPending} onClick={() => stop.mutate(offer.notetaker.id)}>
              Take it out
            </Button>
          )}
        </div>
      ) : (
        <div key={moved ? state : undefined} className={`mt-1 grid gap-2 ${moved ? 'animate-[fade-in_180ms_var(--ease-out)]' : ''}`}>
          {offer.again && <p className="text-ink-secondary">{meeting.notetaker?.note ?? NOTETAKER_STATUS[offer.again]}</p>}
          <label className="flex cursor-pointer items-start gap-2 text-ink">
            <input
              type="checkbox"
              checked={agreed}
              onChange={(e) => setAgreed(e.target.checked)}
              className="mt-0.5 size-4 shrink-0 accent-slate-900"
            />
            <span>{firstName} agreed to the AI notetaker joining this call</span>
          </label>
          <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
            <Button size="sm" variant="primary" disabled={!agreed} loading={send.isPending} onClick={() => send.mutate()}>
              {offer.again ? 'Send it again' : 'Send notetaker'}
            </Button>
            <p className="min-w-48 flex-1 text-xs text-ink-muted">
              “Scrooge notetaker” asks to join the call. Its audio is transcribed in AWS Singapore and none is kept.
            </p>
          </div>
        </div>
      )}
      {(send.isError || stop.isError) && (
        <p className="mt-2 animate-[fade-in_150ms_var(--ease-out)] text-xs text-rose-700">
          {describeError(send.error ?? stop.error).message}
        </p>
      )}
    </section>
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
        <img src={calendarLogo} alt="" width={16} height={16} className="size-4 shrink-0 self-center" /> Before your meeting with{' '}
        {firstName}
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
    // Outreach answers 404 when the Agent may not see this client, which has no contact to show.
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
      <h3 className="eyebrow mb-1">{title}</h3>
      {children}
    </section>
  );
}
