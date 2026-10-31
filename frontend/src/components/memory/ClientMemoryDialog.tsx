import { useMemo, useRef, useState, type ChangeEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Brain, FileUp, Handshake, Sparkles } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import type { MemoryReading, MemorySource } from '@/api/clientRequests';
import type { AddClientNoteRequest } from '@/api/schema';
import { useMailboxApi } from '@/api/useCasesApi';
import { useCurrentUser } from '@/auth/session';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { sgDate } from '@/lib/clientCalendar';
import {
  atLabel,
  guessAgentSpeaker,
  MAX_MEMORY_TEXT,
  momentNote,
  promiseNote,
  speakersOf,
  TRANSCRIPT_FILE_TYPES,
  whenLabel,
} from '@/lib/clientMemory';
import { NOTE_KIND_LABEL } from '@/lib/clientNotes';
import { describeError, fieldErrorMap } from '@/lib/errors';
import { notesKey } from '@/pages/clients/ClientNotes';

const SOURCES: Array<{ value: MemorySource; label: string }> = [
  { value: 'DEBRIEF', label: 'Type notes' },
  { value: 'TRANSCRIPT', label: 'Meeting transcript' },
];

/** One suggestion the Agent can keep, with the remind-me day they settle on. */
interface Choice {
  key: string;
  keep: boolean;
  remindOn: string;
  note: (remindOn: string | null) => AddClientNoteRequest;
}

/**
 * Client memory from a conversation: the Agent types a few lines or gives a meeting transcript, AI suggests the moments
 * and promises worth coming back to, and the Agent ticks what to keep. Each kept item becomes a client note with a
 * remind-me day, so it comes back on Overview and the calendar. Nothing is kept until the Agent saves.
 */
export function ClientMemoryDialog({
  open,
  onClose,
  clientId,
  firstName,
}: {
  open: boolean;
  onClose: () => void;
  clientId: string;
  firstName: string;
}) {
  const me = useCurrentUser();
  const mailbox = useMailboxApi();
  const queryClient = useQueryClient();
  const toast = useToast();
  const today = sgDate(new Date());
  const file = useRef<HTMLInputElement>(null);

  const [source, setSource] = useState<MemorySource>('DEBRIEF');
  const [text, setText] = useState('');
  const [chosenSpeaker, setChosenSpeaker] = useState<string | null>(null);
  const [meetingDate, setMeetingDate] = useState(today);
  const [fileNote, setFileNote] = useState<string | null>(null);
  const [reading, setReading] = useState<MemoryReading | null>(null);
  const [choices, setChoices] = useState<Choice[]>([]);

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

  function close() {
    setSource('DEBRIEF');
    setText('');
    setChosenSpeaker(null);
    setMeetingDate(today);
    setFileNote(null);
    setReading(null);
    setChoices([]);
    read.reset();
    save.reset();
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
  const update = (key: string, change: Partial<Choice>) => setChoices((all) => all.map((c) => (c.key === key ? { ...c, ...change } : c)));
  const choice = (key: string) => choices.find((c) => c.key === key);

  return (
    <Dialog
      open={open}
      onClose={close}
      title={`Add to ${firstName}'s memory`}
      description={
        reading
          ? 'AI suggestions from what you gave. Tick what to keep; each becomes a note, and dated ones come back as reminders.'
          : 'Type a few lines about your conversation, or give the meeting transcript. AI picks out what to remember; you choose what to keep.'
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
            <Button variant="primary" disabled={kept.length === 0} loading={save.isPending} onClick={() => save.mutate(kept)}>
              {kept.length === 0 ? 'Nothing to save' : `Save ${kept.length} to memory`}
            </Button>
          </>
        ) : (
          <>
            <Button onClick={close}>Cancel</Button>
            <Button
              variant="primary"
              icon={<Sparkles className="size-3.5" />}
              disabled={text.trim().length < 10 || (speakers.length > 0 && !agentSpeaker)}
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
          <Segmented label="What you have" value={source} onChange={setSource} options={SOURCES} />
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
          <TextAreaField
            label={source === 'DEBRIEF' ? 'What did you talk about?' : 'Transcript'}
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
          {reading.moments.length === 0 && reading.promises.length === 0 && (
            <Notice>Nothing to remember was found. Go back to add more, or write a note yourself in the Notes tab.</Notice>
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
