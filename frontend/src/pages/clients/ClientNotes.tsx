import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { BellRing, Pin, PinOff, X } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import type { AddClientNoteRequest, ClientNoteKind, ClientNoteResponse, UpdateClientNoteRequest } from '@/api/schema';
import { Pill } from '@/components/ui/Badge';
import { Button, IconSwap } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Segmented } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { useArrivals } from '@/components/ui/useArrivals';
import { leavingClass, useDepartures } from '@/components/ui/useDepartures';
import { MAX_NOTE_LENGTH, MAX_PINNED, MAX_PINNED_LENGTH, NOTE_KIND_LABEL, NOTE_KINDS, pinBlocker, splitNotes } from '@/lib/clientNotes';
import { describeError } from '@/lib/errors';
import { sgDate } from '@/lib/clientCalendar';
import { formatDate } from '@/lib/format';
import { dayLabel } from '@/lib/reminders';

type KindChoice = ClientNoteKind | 'NONE';
const KIND_OPTIONS: Array<{ value: KindChoice; label: string }> = [
  { value: 'NONE', label: 'No type' },
  ...NOTE_KINDS.map((k) => ({ value: k, label: NOTE_KIND_LABEL[k] })),
];

export const notesKey = (clientId: string) => ['clients', clientId, 'notes'];

export function useClientNotes(clientId: string, enabled = true) {
  return useQuery({ queryKey: notesKey(clientId), queryFn: () => clientManagement.notes(clientId), enabled });
}

function useNoteMutations(clientId: string) {
  const queryClient = useQueryClient();
  const toast = useToast();
  // A note's remind-me date feeds the reminders on Overview and the calendar.
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: notesKey(clientId) }),
      queryClient.invalidateQueries({ queryKey: ['reminders'] }),
    ]);
  const onError = (error: unknown) => toast(describeError(error).message);
  return {
    add: useMutation({
      mutationFn: (body: AddClientNoteRequest) => clientManagement.addNote(clientId, body),
      onSuccess: refresh,
      onError,
    }),
    update: useMutation({
      mutationFn: ({ noteId, ...body }: UpdateClientNoteRequest & { noteId: string }) =>
        clientManagement.updateNote(clientId, noteId, body),
      onSuccess: refresh,
      onError,
    }),
    remove: useMutation({
      mutationFn: (noteId: string) => clientManagement.removeNote(clientId, noteId),
      onSuccess: () => {
        toast('Note deleted.');
        return refresh();
      },
      onError,
    }),
  };
}

/** Short facts kept in view above the client's tabs. Unpinning keeps the note in the Notes tab. */
export function PinnedFacts({ clientId, firstName, canWrite }: { clientId: string; firstName: string; canWrite: boolean }) {
  const notes = useClientNotes(clientId);
  const { add, update } = useNoteMutations(clientId);
  const [draft, setDraft] = useState('');
  const facts = notes.data && splitNotes(notes.data.items).pinned;
  const arrived = useArrivals(
    facts?.map((fact) => fact.noteId),
    clientId,
  );
  const shown = useDepartures(facts, (fact) => fact.noteId, clientId);
  if (notes.isError || notes.isPending) return null;
  const { pinned } = splitNotes(notes.data.items);
  if (!canWrite && pinned.length === 0) return null;

  const submit = (e: FormEvent) => {
    e.preventDefault();
    add.mutate({ body: draft.trim(), pinned: true }, { onSuccess: () => setDraft('') });
  };

  return (
    <section aria-labelledby="pinned-facts" className="mb-8">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 id="pinned-facts" className="text-sm font-semibold text-ink">
          Remember about {firstName}
        </h2>
        <span className="text-xs text-ink-muted tnum">
          {pinned.length}/{MAX_PINNED} pinned
        </span>
      </div>
      <p className="mt-0.5 text-[13px] text-ink-secondary">Short facts kept in view whenever you open this client.</p>
      {shown.length > 0 && (
        <ul className="mt-3 flex flex-wrap gap-2">
          {shown.map(({ item: fact, leaving }) => (
            <li
              key={fact.noteId}
              inert={leaving}
              className={`inline-flex max-w-full items-center gap-1 rounded-full bg-slate-100 py-1 pr-1 pl-3 text-[13px] text-ink ${leaving ? leavingClass : arrived(fact.noteId) ? 'animate-[pop-in_200ms_var(--ease-out)]' : ''}`}
            >
              <span className="min-w-0 break-words">{fact.body}</span>
              {canWrite && (
                <button
                  type="button"
                  aria-label={`Unpin: ${fact.body}`}
                  title="Unpin. It stays in Notes."
                  disabled={update.isPending}
                  onClick={() => update.mutate({ noteId: fact.noteId, pinned: false, recordVersion: fact.recordVersion })}
                  // A 22px circle inside the chip; the pseudo-element takes its target to 30px, within the 8px gap between chips.
                  className="relative shrink-0 rounded-full p-1 text-ink-muted before:absolute before:-inset-1 hover:bg-slate-200 hover:text-ink disabled:opacity-50 transition-colors"
                >
                  <X className="size-3.5" aria-hidden />
                </button>
              )}
            </li>
          ))}
        </ul>
      )}
      {canWrite && pinned.length < MAX_PINNED && (
        <form onSubmit={submit} className="mt-3 flex max-w-xl gap-2">
          <input
            aria-label="New fact to remember"
            value={draft}
            maxLength={MAX_PINNED_LENGTH}
            onChange={(e) => setDraft(e.target.value)}
            placeholder="e.g. Prefers calls after 6pm"
            className="h-9 min-w-0 flex-1 rounded-md border border-line bg-white px-3 text-base text-ink placeholder:text-ink-muted focus:outline-2 focus:outline-offset-1 focus:outline-slate-900 sm:text-[13px]"
          />
          <Button type="submit" icon={<Pin className="size-3.5" />} disabled={!draft.trim()} loading={add.isPending}>
            Pin
          </Button>
        </form>
      )}
    </section>
  );
}

/** Every note about the client, newest first. The owning Agent writes, edits, pins and deletes them. */
export function NotesPanel({ clientId, canWrite }: { clientId: string; canWrite: boolean }) {
  const notes = useClientNotes(clientId);
  const { add } = useNoteMutations(clientId);
  const [draft, setDraft] = useState('');
  const [kind, setKind] = useState<KindChoice>('NONE');
  const [remindOn, setRemindOn] = useState('');
  const today = sgDate(new Date());
  const arrived = useArrivals(
    notes.data?.items.map((note) => note.noteId),
    clientId,
  );
  const shown = useDepartures(notes.data && splitNotes(notes.data.items).notes, (note) => note.noteId, clientId);

  if (notes.isError) return <ErrorPanel error={notes.error} onRetry={() => void notes.refetch()} />;
  const { pinned } = splitNotes(notes.data?.items ?? []);

  const submit = (e: FormEvent) => {
    e.preventDefault();
    add.mutate(
      { body: draft.trim(), kind: kind === 'NONE' ? null : kind, pinned: false, remindOn: remindOn || null },
      {
        onSuccess: () => {
          setDraft('');
          setKind('NONE');
          setRemindOn('');
        },
      },
    );
  };

  return (
    <div className="grid gap-4">
      {canWrite && (
        <Card className="p-5">
          <form onSubmit={submit} className="grid gap-3">
            <TextAreaField
              label="New note"
              value={draft}
              maxLength={MAX_NOTE_LENGTH}
              onChange={(e) => setDraft(e.target.value)}
              placeholder="What did you learn? e.g. Daughter starts university in August"
              hint={
                <span className="tnum">
                  {draft.length}/{MAX_NOTE_LENGTH} characters
                </span>
              }
            />
            <div className="flex flex-wrap items-end justify-between gap-3">
              <div className="flex flex-wrap items-end gap-3">
                <Segmented label="Note type" value={kind} onChange={setKind} options={KIND_OPTIONS} />
                <TextField
                  label="Remind me on (optional)"
                  type="date"
                  min={today}
                  value={remindOn}
                  onChange={(e) => setRemindOn(e.target.value)}
                  className="w-48"
                />
              </div>
              <Button type="submit" variant="primary" disabled={!draft.trim()} loading={add.isPending}>
                Save note
              </Button>
            </div>
          </form>
        </Card>
      )}
      <Card>
        {notes.isPending ? (
          <p className="p-5 text-[13px] text-ink-muted">Loading notes…</p>
        ) : shown.length === 0 ? (
          <EmptyState
            title="No notes yet"
            message={
              canWrite
                ? 'Write down what you learn about this client, so it is there next time.'
                : 'The assigned Agent has not written any notes.'
            }
          />
        ) : (
          <ul aria-label="Notes">
            {shown.map(({ item: note, leaving }) => (
              <NoteRow
                key={note.noteId}
                clientId={clientId}
                note={note}
                pinnedCount={pinned.length}
                canWrite={canWrite}
                arrived={arrived(note.noteId)}
                leaving={leaving}
              />
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}

function NoteRow({
  clientId,
  note,
  pinnedCount,
  canWrite,
  arrived,
  leaving,
}: {
  clientId: string;
  note: ClientNoteResponse;
  pinnedCount: number;
  canWrite: boolean;
  arrived: boolean;
  leaving: boolean;
}) {
  const { update, remove } = useNoteMutations(clientId);
  const [editing, setEditing] = useState<string | null>(null);
  const [editRemindOn, setEditRemindOn] = useState('');
  const [confirmDelete, setConfirmDelete] = useState(false);
  const blocker = pinBlocker(note, pinnedCount);
  const edited = note.updatedAt !== note.createdAt;

  const save = (e: FormEvent) => {
    e.preventDefault();
    if (editing === null) return;
    update.mutate(
      {
        noteId: note.noteId,
        body: editing.trim(),
        recordVersion: note.recordVersion,
        ...(editRemindOn ? { remindOn: editRemindOn } : { clearRemindOn: Boolean(note.remindOn) }),
      },
      { onSuccess: () => setEditing(null) },
    );
  };

  return (
    <li
      inert={leaving}
      className={`border-t border-line-subtle px-5 py-4 first:border-0 ${leaving ? leavingClass : arrived ? 'animate-[rise-in_220ms_var(--ease-out)]' : ''}`}
    >
      <div className="flex flex-wrap items-center gap-2 text-xs text-ink-muted">
        {note.kind && (
          <Pill tone="slate" dot={false}>
            {NOTE_KIND_LABEL[note.kind]}
          </Pill>
        )}
        {note.pinned && (
          <Pill tone="sky" dot={false}>
            Pinned
          </Pill>
        )}
        {note.remindOn && (
          <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2 py-0.5 text-amber-800">
            <BellRing className="size-3" aria-hidden />
            Remind me {dayLabel(note.remindOn)}
          </span>
        )}
        <span className="tnum">
          {formatDate(note.createdAt)}
          {edited ? ' · edited' : ''}
        </span>
      </div>
      {editing === null ? (
        <p className="mt-2 text-sm whitespace-pre-wrap break-words text-ink">{note.body}</p>
      ) : (
        <form onSubmit={save} className="mt-2 grid animate-[fade-in_180ms_var(--ease-out)] gap-2">
          <TextAreaField
            label="Edit note"
            value={editing}
            maxLength={note.pinned ? MAX_PINNED_LENGTH : MAX_NOTE_LENGTH}
            onChange={(e) => setEditing(e.target.value)}
            hint={note.pinned ? `Pinned facts are at most ${MAX_PINNED_LENGTH} characters` : undefined}
          />
          <TextField
            label="Remind me on (optional)"
            type="date"
            value={editRemindOn}
            onChange={(e) => setEditRemindOn(e.target.value)}
            className="w-48"
          />
          <div className="flex gap-2">
            <Button type="submit" size="sm" variant="primary" disabled={!editing.trim()} loading={update.isPending}>
              Save
            </Button>
            <Button size="sm" onClick={() => setEditing(null)}>
              Cancel
            </Button>
          </div>
        </form>
      )}
      {canWrite && editing === null && (
        <div className="mt-2 flex flex-wrap gap-1">
          <Button
            size="sm"
            variant="ghost"
            icon={<IconSwap swapped={note.pinned} from={Pin} to={PinOff} className="size-3.5" />}
            disabled={Boolean(blocker) || update.isPending}
            title={blocker ?? undefined}
            onClick={() => update.mutate({ noteId: note.noteId, pinned: !note.pinned, recordVersion: note.recordVersion })}
          >
            {note.pinned ? 'Unpin' : 'Pin'}
          </Button>
          <Button
            size="sm"
            variant="ghost"
            onClick={() => {
              setEditing(note.body);
              setEditRemindOn(note.remindOn ?? '');
            }}
          >
            Edit
          </Button>
          <Button size="sm" variant="ghost" onClick={() => setConfirmDelete(true)}>
            Delete
          </Button>
        </div>
      )}
      <Dialog
        open={confirmDelete}
        onClose={() => setConfirmDelete(false)}
        title="Delete this note?"
        tone="danger"
        description="It leaves the client's notes. The audit log keeps a record of the change."
        footer={
          <>
            <Button onClick={() => setConfirmDelete(false)}>Cancel</Button>
            <Button
              variant="danger"
              loading={remove.isPending}
              onClick={() => remove.mutate(note.noteId, { onSuccess: () => setConfirmDelete(false) })}
            >
              Delete note
            </Button>
          </>
        }
      />
    </li>
  );
}
