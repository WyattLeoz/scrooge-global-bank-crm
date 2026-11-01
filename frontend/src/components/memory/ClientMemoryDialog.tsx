import { useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Brain, FileUp, FolderOpen, Handshake, Mic, Sparkles, Square } from 'lucide-react';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { CATEGORY_LABEL, type MemoryReading, type MemorySource } from '@/api/clientRequests';
import type { AddClientNoteRequest } from '@/api/schema';
import { useCasesApi, useMailboxApi } from '@/api/useCasesApi';
import { useCurrentUser } from '@/auth/session';
import { Button, iconSwap, iconSwapHidden } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { sgDate } from '@/lib/clientCalendar';
import {
  atLabel,
  guessAgentSpeaker,
  issueCase,
  MAX_MEMORY_TEXT,
  momentNote,
  promiseNote,
  speakersOf,
  TRANSCRIPT_FILE_TYPES,
  whenLabel,
} from '@/lib/clientMemory';
import { NOTE_KIND_LABEL } from '@/lib/clientNotes';
import { type Dictation, MAX_TAKE_SECONDS, startDictation } from '@/lib/dictation';
import { describeError, fieldErrorMap } from '@/lib/errors';
import { notesKey } from '@/pages/clients/ClientNotes';

/** How the Agent gives the conversation. Speaking and typing are both the Agent's own notes. */
type Mode = 'SPEAK' | MemorySource;
const SPEAK: { value: Mode; label: string } = { value: 'SPEAK', label: 'Speak' };
const WRITE: Array<{ value: Mode; label: string }> = [
  { value: 'DEBRIEF', label: 'Type notes' },
  { value: 'TRANSCRIPT', label: 'Meeting transcript' },
];

const NOTETAKER_NOTE = "The AI notetaker's transcript of this meeting. It's deleted from the notetaker once you've debriefed.";

/** One suggestion the Agent can keep, with the remind-me day they settle on. */
interface Choice {
  key: string;
  keep: boolean;
  remindOn: string;
  note: (remindOn: string | null) => AddClientNoteRequest;
}

/**
 * Client memory from a conversation: the Agent speaks or types a few lines, or gives a meeting transcript, AI suggests
 * the moments and promises worth coming back to, and the Agent ticks what to keep. Each kept item becomes a client note
 * with a remind-me day, so it comes back on Overview and the calendar. Nothing is kept until the Agent saves. Problems
 * the client raised are proposed as cases, each opened only when the Agent opens it. Opened without a client (from the
 * top bar), it asks which client first.
 */
export function ClientMemoryDialog({
  open,
  onClose,
  client,
  meetingDay,
  transcript,
  onRead,
}: {
  open: boolean;
  onClose: () => void;
  client?: { clientId: string; firstName: string; lastName?: string };
  /** The day of the meeting being debriefed, when the Agent came from a calendar prompt; today otherwise. */
  meetingDay?: string;
  /** The AI notetaker's transcript of the meeting being debriefed, opened ready to read with the Agent's speaker picked when clear. */
  transcript?: { text: string; agentSpeaker: string | null };
  /** Called once what the Agent gave has been read, whatever was found in it. */
  onRead?: () => void;
}) {
  const me = useCurrentUser();
  const mailbox = useMailboxApi();
  const cases = useCasesApi();
  const queryClient = useQueryClient();
  const toast = useToast();
  const today = sgDate(new Date());
  const file = useRef<HTMLInputElement>(null);

  const options = useQuery({ queryKey: ['client-memory', 'options'], queryFn: mailbox.memoryOptions, enabled: open, staleTime: 300_000 });
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients, enabled: open && !client });
  const [pickedClient, setPickedClient] = useState('');
  const picked = clients.data?.find((c) => c.clientId === pickedClient);
  const target = client ?? (picked ? { clientId: picked.clientId, firstName: picked.firstName, lastName: picked.lastName } : null);
  const clientId = target?.clientId ?? '';
  const firstName = target?.firstName ?? 'the client';
  const fullName = `${target?.firstName ?? ''} ${target?.lastName ?? ''}`.trim();

  const speaking = options.data?.speaking ?? false;
  const [chosenMode, setChosenMode] = useState<Mode | null>(transcript ? 'TRANSCRIPT' : null);
  const mode: Mode = chosenMode === 'SPEAK' && !speaking ? 'DEBRIEF' : (chosenMode ?? (speaking ? 'SPEAK' : 'DEBRIEF'));
  const source: MemorySource = mode === 'TRANSCRIPT' ? 'TRANSCRIPT' : 'DEBRIEF';
  const setSource = (value: Mode) => setChosenMode(value);
  const [text, setText] = useState(transcript?.text ?? '');
  const [chosenSpeaker, setChosenSpeaker] = useState<string | null>(transcript?.agentSpeaker ?? null);
  const [meetingDate, setMeetingDate] = useState(meetingDay ?? today);
  const [fileNote, setFileNote] = useState<string | null>(transcript ? NOTETAKER_NOTE : null);
  const [reading, setReading] = useState<MemoryReading | null>(null);
  const [choices, setChoices] = useState<Choice[]>([]);
  /** Case numbers of the proposed problems the Agent has opened, by their place in the reading. */
  const [opened, setOpened] = useState<Record<number, string>>({});

  const speakers = useMemo(() => (source === 'TRANSCRIPT' ? speakersOf(text) : []), [source, text]);
  const agentSpeaker = chosenSpeaker && speakers.includes(chosenSpeaker) ? chosenSpeaker : (guessAgentSpeaker(speakers, me) ?? '');

  const read = useMutation({
    mutationFn: () =>
      mailbox.readMemory({
        clientId,
        source,
        text: text.trim(),
        agentSpeaker: source === 'TRANSCRIPT' && speakers.length > 0 ? agentSpeaker : null,
        meetingDate,
      }),
    onSuccess: (result) => {
      setReading(result);
      setOpened({});
      setChoices([
        ...result.moments.map((m, i) => ({
          key: `moment-${i}`,
          keep: true,
          remindOn: m.remindOn ?? '',
          note: (remindOn: string | null) => momentNote(m, result.meetingDate, remindOn),
        })),
        ...result.promises.map((p, i) => ({
          key: `promise-${i}`,
          keep: true,
          remindOn: p.remindOn,
          note: (remindOn: string | null) => promiseNote(p, result.meetingDate, remindOn),
        })),
      ]);
      onRead?.();
    },
  });

  const save = useMutation({
    mutationFn: async (kept: Choice[]) => {
      const saved: string[] = [];
      try {
        // One at a time, so a failure part-way leaves a clear list of what was kept.
        for (const choice of kept) {
          await clientManagement.addNote(clientId, choice.note(choice.remindOn || null));
          saved.push(choice.key);
        }
      } finally {
        if (saved.length > 0) {
          setChoices((all) => all.filter((c) => !saved.includes(c.key)));
          await Promise.all([
            queryClient.invalidateQueries({ queryKey: notesKey(clientId) }),
            queryClient.invalidateQueries({ queryKey: ['reminders'] }),
          ]);
        }
      }
      return saved.length;
    },
    onSuccess: (count) => {
      toast(`Saved ${count} to ${firstName}'s memory.`);
      close();
    },
  });

  const openCase = useMutation({
    mutationFn: (index: number) => {
      if (!reading?.issues) throw new Error('Nothing to open');
      return cases.create(issueCase(reading.issues[index], source, reading.meetingDate, { clientId, name: fullName }));
    },
    onSuccess: (created, index) => {
      setOpened((before) => ({ ...before, [index]: created.requestCase.caseNumber }));
      void queryClient.invalidateQueries({ queryKey: ['cases'] });
    },
  });

  function close() {
    setChosenMode(null);
    setPickedClient('');
    setText('');
    setChosenSpeaker(null);
    setMeetingDate(meetingDay ?? today);
    setFileNote(null);
    setReading(null);
    setChoices([]);
    setOpened({});
    read.reset();
    save.reset();
    openCase.reset();
    onClose();
  }

  async function upload(e: ChangeEvent<HTMLInputElement>) {
    const picked = e.target.files?.[0];
    e.target.value = '';
    if (!picked) return;
    const content = await picked.text();
    if (content.length > MAX_MEMORY_TEXT) {
      setFileNote(`${picked.name} is too long to read. Paste the part that matters instead.`);
      return;
    }
    setSource('TRANSCRIPT');
    setText(content);
    setFileNote(`Loaded ${picked.name}.`);
  }

  const errors = fieldErrorMap(read.error);
  const kept = choices.filter((c) => c.keep);
  const issues = reading?.issues ?? [];
  const update = (key: string, change: Partial<Choice>) => setChoices((all) => all.map((c) => (c.key === key ? { ...c, ...change } : c)));
  const choice = (key: string) => choices.find((c) => c.key === key);

  return (
    <Dialog
      open={open}
      onClose={close}
      title={target ? `Add to ${firstName}'s memory` : 'Add to client memory'}
      description={
        reading
          ? 'AI suggestions from what you gave. Tick what to keep; each becomes a note, and dated ones come back as reminders.'
          : 'Say or type a few lines about your conversation, or give the meeting transcript. AI picks out what to remember; you choose what to keep.'
      }
      size="wide"
      scrollable
      icon={<Brain className="size-5 text-ink-muted" aria-hidden />}
      footer={
        reading ? (
          <>
            <Button onClick={() => setReading(null)} disabled={save.isPending}>
              Back
            </Button>
            {choices.length === 0 && issues.length > 0 ? (
              <Button variant="primary" onClick={close}>
                Done
              </Button>
            ) : (
              <Button
                variant="primary"
                className="tnum"
                disabled={kept.length === 0}
                loading={save.isPending}
                onClick={() => save.mutate(kept)}
              >
                {kept.length === 0 ? 'Nothing to save' : `Save ${kept.length} to memory`}
              </Button>
            )}
          </>
        ) : (
          <>
            <Button onClick={close}>Cancel</Button>
            <Button
              variant="primary"
              icon={<Sparkles className="size-3.5" />}
              disabled={!target || text.trim().length < 10 || (speakers.length > 0 && !agentSpeaker)}
              loading={read.isPending}
              onClick={() => read.mutate()}
            >
              Find what to remember
            </Button>
          </>
        )
      }
    >
      {!reading ? (
        <div className="grid gap-4">
          {!client && (
            <SelectField
              label="Which client?"
              value={pickedClient}
              placeholder={clients.isPending ? 'Loading your clients…' : 'Choose a client'}
              options={[...(clients.data ?? [])]
                .sort((a, b) => `${a.firstName} ${a.lastName}`.localeCompare(`${b.firstName} ${b.lastName}`))
                .map((c) => ({ value: c.clientId, label: `${c.firstName} ${c.lastName}` }))}
              onChange={(e) => setPickedClient(e.target.value)}
              className="max-w-sm"
            />
          )}
          <Segmented label="What you have" value={mode} onChange={setSource} options={speaking ? [SPEAK, ...WRITE] : WRITE} />
          {mode === 'SPEAK' && (
            <SpeakPanel
              clientId={target ? clientId : null}
              onHeard={(words) => setText((before) => (before.trim() ? `${before.trim()} ${words}` : words))}
            />
          )}
          {source === 'TRANSCRIPT' && (
            <div className="flex flex-wrap items-center gap-2 text-[13px] text-ink-secondary">
              <Button icon={<FileUp className="size-3.5" />} onClick={() => file.current?.click()}>
                Upload .vtt, .srt or .txt
              </Button>
              <span>or paste it below. Zoom, Teams, Google Meet and Fireflies can all export one.</span>
              <input ref={file} type="file" accept={TRANSCRIPT_FILE_TYPES} className="hidden" onChange={(e) => void upload(e)} />
            </div>
          )}
          {fileNote && <p className="text-[13px] text-ink-secondary">{fileNote}</p>}
          {(mode !== 'SPEAK' || text) && (
            <TextAreaField
              label={
                mode === 'SPEAK'
                  ? 'What you said (fix any word it misheard)'
                  : source === 'DEBRIEF'
                    ? 'What did you talk about?'
                    : 'Transcript'
              }
              value={text}
              maxLength={MAX_MEMORY_TEXT}
              mono={source === 'TRANSCRIPT'}
              onChange={(e) => setText(e.target.value)}
              error={errors.text}
              placeholder={
                source === 'DEBRIEF'
                  ? `e.g. ${firstName}'s daughter is getting married in March. Her FD matures on 12 Dec. I said I'd send new rates by Friday.`
                  : 'Maya Lim: How was the holiday?\nAmelia Tan: Lovely. My daughter is getting married in March!'
              }
            />
          )}
          <div className="flex flex-wrap items-end gap-3">
            {source === 'TRANSCRIPT' && speakers.length > 0 && (
              <SelectField
                label="Which speaker are you?"
                value={agentSpeaker}
                placeholder="Choose yourself"
                options={speakers.map((s) => ({ value: s, label: s }))}
                onChange={(e) => setChosenSpeaker(e.target.value)}
                error={errors.agentSpeaker}
                className="w-60"
              />
            )}
            <TextField
              label="When was it?"
              type="date"
              max={today}
              value={meetingDate}
              onChange={(e) => setMeetingDate(e.target.value || today)}
              error={errors.meetingDate}
              className="w-48"
            />
          </div>
          {source === 'TRANSCRIPT' && text.trim() && speakers.length === 0 && (
            <p className="text-[13px] text-ink-secondary">No speaker names found, so this will be read as your own notes.</p>
          )}
          <p className="text-xs text-ink-muted">
            The text is read once by AI and not stored. Only what you choose to keep is saved, as notes on {firstName}.
          </p>
          {read.isError && !errors.text && !errors.agentSpeaker && !errors.meetingDate && (
            <Notice tone="rose">{describeError(read.error).message}</Notice>
          )}
        </div>
      ) : (
        <div className="grid gap-5">
          {reading.shortened && (
            <Notice tone="amber">This transcript was long, so part of its middle wasn't read. Check nothing is missing.</Notice>
          )}
          {reading.moments.length === 0 && reading.promises.length === 0 && issues.length === 0 && (
            <Notice>Nothing to remember was found. Go back to add more, or write a note yourself in the Notes tab.</Notice>
          )}
          {issues.length > 0 && (
            <section aria-labelledby="memory-issues">
              <h3 id="memory-issues" className="flex items-center gap-1.5 text-sm font-semibold text-ink">
                <FolderOpen className="size-4 text-ink-muted" aria-hidden /> Problems to open as cases
              </h3>
              <p className="mt-0.5 text-xs text-ink-muted">
                Open one and it lands in your Smart Case Desk inbox, linked to {firstName}. Nothing is opened until you do.
              </p>
              <ul className="mt-2 grid gap-2">
                {issues.map((issue, i) => {
                  const caseNumber = opened[i];
                  const at = atLabel(issue.atSeconds);
                  return (
                    <li
                      key={`${issue.category}-${issue.quote}`}
                      className="grid gap-3 rounded-lg border border-amber-200 bg-amber-50/60 px-4 py-3 sm:grid-cols-[1fr_auto] sm:items-center"
                    >
                      <span className="min-w-0">
                        <span className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
                          <span className="text-[13px] font-semibold text-ink">{issue.about}</span>
                          <span className="text-xs text-ink-muted">· {CATEGORY_LABEL[issue.category]}</span>
                        </span>
                        <span className="mt-1 block break-words text-xs text-ink-muted italic">
                          {at && <span className="mr-1 font-mono not-italic tnum">[{at}]</span>}“{issue.quote}”
                        </span>
                      </span>
                      {caseNumber ? (
                        <Link
                          to={`/app/cases/${caseNumber}`}
                          onClick={close}
                          className="text-[13px] font-medium text-emerald-700 underline underline-offset-2"
                        >
                          Opened {caseNumber}
                        </Link>
                      ) : (
                        <Button
                          size="sm"
                          disabled={!fullName || (openCase.isPending && openCase.variables !== i)}
                          loading={openCase.isPending && openCase.variables === i}
                          onClick={() => openCase.mutate(i)}
                        >
                          Open case
                        </Button>
                      )}
                    </li>
                  );
                })}
              </ul>
              {openCase.isError && <Notice tone="rose">{describeError(openCase.error).message}</Notice>}
            </section>
          )}
          {reading.moments.length > 0 && (
            <section aria-labelledby="memory-moments">
              <h3 id="memory-moments" className="text-sm font-semibold text-ink">
                Moments in {firstName}'s life
              </h3>
              <ul className="mt-2 grid gap-2">
                {reading.moments.map((m, i) => {
                  const c = choice(`moment-${i}`);
                  return c ? (
                    <SuggestionRow
                      key={c.key}
                      choice={c}
                      onChange={(change) => update(c.key, change)}
                      kind={NOTE_KIND_LABEL[m.kind]}
                      title={m.about}
                      when={m.happensOn ? whenLabel(m.happensOn, m.precision) : null}
                      quote={m.quote}
                      at={atLabel(m.atSeconds)}
                      today={today}
                    />
                  ) : null;
                })}
              </ul>
            </section>
          )}
          {reading.promises.length > 0 && (
            <section aria-labelledby="memory-promises">
              <h3 id="memory-promises" className="flex items-center gap-1.5 text-sm font-semibold text-ink">
                <Handshake className="size-4 text-ink-muted" aria-hidden /> What you promised
              </h3>
              <ul className="mt-2 grid gap-2">
                {reading.promises.map((p, i) => {
                  const c = choice(`promise-${i}`);
                  return c ? (
                    <SuggestionRow
                      key={c.key}
                      choice={c}
                      onChange={(change) => update(c.key, change)}
                      kind="Promise"
                      title={p.what}
                      when={p.dueOn ? `due ${whenLabel(p.dueOn, 'DAY')}` : null}
                      quote={p.quote}
                      at={atLabel(p.atSeconds)}
                      today={today}
                    />
                  ) : null;
                })}
              </ul>
            </section>
          )}
          {save.isError && (
            <Notice tone="rose">{describeError(save.error).message} Anything already saved has been taken off this list.</Notice>
          )}
          <p className="text-xs text-ink-muted">AI can be wrong. Each suggestion shows the words it came from, so you can check it.</p>
        </div>
      )}
    </Dialog>
  );
}

function SuggestionRow({
  choice,
  onChange,
  kind,
  title,
  when,
  quote,
  at,
  today,
}: {
  choice: Choice;
  onChange: (change: Partial<Choice>) => void;
  kind: string;
  title: string;
  when: string | null;
  quote: string;
  at: string;
  today: string;
}) {
  return (
    <li
      className={`grid gap-3 rounded-lg border px-4 py-3 sm:grid-cols-[1fr_auto] sm:items-center ${
        choice.keep ? 'border-line bg-white' : 'border-line-subtle bg-slate-50 opacity-70'
      }`}
    >
      <label className="flex min-w-0 cursor-pointer gap-3">
        <input
          type="checkbox"
          checked={choice.keep}
          onChange={(e) => onChange({ keep: e.target.checked })}
          className="mt-0.5 size-4 shrink-0 accent-slate-900"
        />
        <span className="min-w-0">
          <span className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
            <span className="text-[13px] font-semibold text-ink">{title}</span>
            {when && <span className="text-xs text-ink-secondary tnum">{when}</span>}
            <span className="text-xs text-ink-muted">· {kind}</span>
          </span>
          <span className="mt-1 block break-words text-xs text-ink-muted italic">
            {at && <span className="mr-1 font-mono not-italic tnum">[{at}]</span>}“{quote}”
          </span>
        </span>
      </label>
      <TextField
        label="Remind me on"
        type="date"
        min={today}
        value={choice.remindOn}
        disabled={!choice.keep}
        onChange={(e) => onChange({ remindOn: e.target.value })}
        hint={choice.remindOn ? undefined : 'No reminder'}
        className="w-44"
      />
    </li>
  );
}

/**
 * Press, talk, press again. The words show as they are heard and, once the Agent stops, join the editable notes. The
 * microphone streams to Amazon Transcribe through an address the case service signs; nothing is recorded or kept.
 */
function SpeakPanel({ clientId, onHeard }: { clientId: string | null; onHeard: (words: string) => void }) {
  const mailbox = useMailboxApi();
  const [state, setState] = useState<'idle' | 'starting' | 'listening' | 'finishing'>('idle');
  const [live, setLive] = useState({ settled: '', speaking: '' });
  const [error, setError] = useState<string | null>(null);
  const [seconds, setSeconds] = useState(0);
  const take = useRef<Dictation | null>(null);

  async function begin() {
    if (!clientId) return;
    setError(null);
    setLive({ settled: '', speaking: '' });
    setSeconds(0);
    setState('starting');
    try {
      const session = await mailbox.startSpeech(clientId);
      take.current = await startDictation(session, {
        onWords: (settled, speaking) => setLive({ settled, speaking }),
        onError: (message) => setError(message),
      });
      setState('listening');
    } catch (e) {
      setError(describeError(e).message);
      setState('idle');
    }
  }

  async function finish() {
    const current = take.current;
    take.current = null;
    if (!current) return;
    setState('finishing');
    const words = (await current.stop()).trim();
    setLive({ settled: '', speaking: '' });
    setState('idle');
    if (words) onHeard(words);
  }

  const finishRef = useRef(finish);
  finishRef.current = finish;
  useEffect(() => {
    if (state !== 'listening') return;
    const started = Date.now();
    const timer = setInterval(() => {
      const elapsed = Math.floor((Date.now() - started) / 1000);
      setSeconds(elapsed);
      if (elapsed >= MAX_TAKE_SECONDS) void finishRef.current();
    }, 500);
    return () => clearInterval(timer);
  }, [state]);
  // Closing the dialog mid-take stops the microphone.
  useEffect(() => () => void take.current?.stop(), []);

  const listening = state === 'listening';
  const clock = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  const status = !clientId
    ? 'Choose the client first.'
    : state === 'starting'
      ? 'Connecting…'
      : listening
        ? `Listening · ${clock} · press to stop`
        : state === 'finishing'
          ? 'Finishing…'
          : 'Press and talk: what they shared, and what you promised.';

  return (
    <div className="grid justify-items-center gap-3 rounded-lg border border-line bg-slate-50 px-4 py-6 text-center">
      <button
        type="button"
        aria-label={listening ? 'Stop speaking' : 'Start speaking'}
        aria-pressed={listening}
        disabled={!clientId || state === 'starting' || state === 'finishing'}
        onClick={() => void (listening ? finish() : begin())}
        className={`relative grid size-16 place-items-center rounded-full text-white transition-[background-color,scale] duration-150 ease-out *:col-start-1 *:row-start-1 active:scale-[0.97] disabled:opacity-50 ${
          listening ? 'motion-listening bg-rose-600 hover:bg-rose-700' : 'bg-slate-900 hover:bg-slate-700'
        }`}
      >
        <Mic className={`size-6 ${iconSwap} ${listening ? iconSwapHidden : ''}`} aria-hidden />
        <Square className={`size-5 ${iconSwap} ${listening ? '' : iconSwapHidden}`} aria-hidden />
      </button>
      <p className="text-[13px] text-ink-secondary tnum">{status}</p>
      {(live.settled || live.speaking) && (
        <p aria-live="polite" className="max-w-xl text-[15px] leading-relaxed text-ink">
          {live.settled} <span className="text-ink-muted">{live.speaking}</span>
        </p>
      )}
      {error && <Notice tone="rose">{error}</Notice>}
      <p className="max-w-md text-xs text-ink-muted">
        Your voice goes to Amazon Transcribe in Singapore to become text. It isn't recorded or kept.
      </p>
    </div>
  );
}
