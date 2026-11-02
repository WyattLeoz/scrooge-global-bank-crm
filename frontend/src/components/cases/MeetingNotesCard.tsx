import { useCallback, useEffect, useState } from 'react';
import { ChevronRight, ExternalLink, Search, Trash2 } from 'lucide-react';
import { Card } from '../ui/Card';
import { Button } from '../ui/Button';
import { Dialog } from '../ui/Dialog';
import { Pill } from '../ui/Badge';
import { Notice } from '../ui/misc';
import { TableContainer, THead, Th, Tr, Td } from '../ui/Table';
import { ApiError } from '../../api/http';
import type { MeetingNote, MeetingOverview } from '../../api/clientRequests';
import { useCasesApi } from '../../api/useCasesApi';
import {
  NOTETAKER_WINDOW_TEXT,
  NO_NOTES_TEXT,
  STATEMENT_LABEL,
  formatDuration,
  formatMeetingDay,
  formatOffset,
  lookupMessage,
  newestFirst,
  nextMeetingText,
  noMeetingsText,
  noteCountsLine,
  recordingLabel,
} from './meetingNotes';

const message = (e: unknown, fallback: string) => (e instanceof ApiError ? (e.detail ?? e.title ?? fallback) : fallback);

/**
 * Meetings with the case's client. Finding meetings stores nothing; adding one has the model read that one transcript and
 * keeps only the facts that were checked against it. Read-only for an administrator, and on a closed case.
 */
export function MeetingNotesCard({
  caseNumber,
  clientName,
  readOnly = false,
  closed = false,
  onNotes,
  onChanged,
}: {
  caseNumber: string;
  clientName: string;
  readOnly?: boolean;
  closed?: boolean;
  onNotes?: (notes: MeetingNote[]) => void;
  /** Called after a note was added or removed, so the page can reload what the change also touched, such as the timeline. */
  onChanged?: () => void;
}) {
  const api = useCasesApi();
  const [overview, setOverview] = useState<MeetingOverview | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [dialogError, setDialogError] = useState<string | null>(null);
  const [added, setAdded] = useState(false);
  const [finding, setFinding] = useState(false);
  const [working, setWorking] = useState<string | null>(null);
  const [toggled, setToggled] = useState<Record<string, boolean>>({});
  const canChange = !readOnly && !closed;

  const show = useCallback(
    (next: MeetingOverview) => {
      setOverview(next);
      onNotes?.(next.notes);
    },
    [onNotes],
  );

  useEffect(() => {
    api
      .meetings(caseNumber)
      .then(show)
      .catch((e) => setError(message(e, 'Could not load the meeting notes')));
  }, [api, caseNumber, show]);

  async function find() {
    setDialogOpen(true);
    setFinding(true);
    setDialogError(null);
    setAdded(false);
    try {
      show(await api.meetings(caseNumber, true));
    } catch (e) {
      setDialogError(message(e, 'Could not look up meetings'));
    } finally {
      setFinding(false);
    }
  }

  async function add(transcriptId: string) {
    setWorking(transcriptId);
    setDialogError(null);
    setAdded(false);
    try {
      await api.addMeeting(caseNumber, transcriptId);
      const fresh = await api.meetings(caseNumber);
      show({
        ...fresh,
        candidates: (overview?.candidates ?? []).map((c) => (c.transcriptId === transcriptId ? { ...c, alreadyAdded: true } : c)),
        nextMeeting: overview?.nextMeeting ?? null,
        lookup: overview?.lookup ?? fresh.lookup,
      });
      setAdded(true);
      onChanged?.();
    } catch (e) {
      setDialogError(message(e, 'Could not add the meeting'));
    } finally {
      setWorking(null);
    }
  }

  async function remove(noteId: string) {
    setWorking(noteId);
    setError(null);
    try {
      await api.removeMeeting(caseNumber, noteId);
      const fresh = await api.meetings(caseNumber);
      show({
        ...fresh,
        candidates: overview?.candidates ?? [],
        nextMeeting: overview?.nextMeeting ?? null,
        lookup: overview?.lookup ?? fresh.lookup,
      });
      onChanged?.();
    } catch (e) {
      setError(message(e, 'Could not remove the note'));
    } finally {
      setWorking(null);
    }
  }

  const notes = newestFirst(overview?.notes ?? []);
  const candidates = newestFirst(overview?.candidates ?? []);
  const lookupText = overview ? lookupMessage(overview.lookup) : null;
  const isOpen = (id: string) => toggled[id] ?? notes.length === 1;

  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-sm font-semibold text-ink">Meetings</h2>
        {canChange && (
          <Button size="sm" variant="secondary" onClick={() => void find()} loading={finding} disabled={finding}>
            <Search size={13} /> Find meetings
          </Button>
        )}
      </div>
      {overview?.nextMeeting && <p className="mt-1 text-xs text-ink-secondary">{nextMeetingText(overview.nextMeeting)}</p>}
      {overview && notes.length === 0 && !error && (
        <p className="mt-1 text-xs text-slate-500">{canChange ? NO_NOTES_TEXT : 'No meeting notes on this case yet.'}</p>
      )}

      {error && (
        <div className="mt-3">
          <Notice tone="rose">{error}</Notice>
        </div>
      )}

      {notes.length > 0 && (
        <ul className="mt-3 divide-y divide-line rounded-md border border-line">
          {notes.map((note) => {
            const open = isOpen(note.id);
            const counts = noteCountsLine(note);
            return (
              <li key={note.id}>
                <button
                  type="button"
                  aria-expanded={open}
                  onClick={() => setToggled((t) => ({ ...t, [note.id]: !open }))}
                  className="flex w-full items-start gap-2 px-3 py-2 text-left hover:bg-slate-50/70 transition-colors"
                >
                  <span className="mt-0.5 shrink-0 text-ink-muted" aria-hidden>
                    <ChevronRight size={14} className={`transition-[rotate] duration-200 ease-out ${open ? 'rotate-90' : ''}`} />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="flex flex-wrap items-baseline justify-between gap-x-2">
                      <span className="truncate text-sm font-medium text-ink">{note.title}</span>
                      <span className="text-xs text-slate-500">
                        {formatMeetingDay(note.startedAt)}
                        {formatDuration(note.durationSeconds) ? ` · ${formatDuration(note.durationSeconds)}` : ''}
                      </span>
                    </span>
                    {!open && <span className="mt-0.5 block truncate text-xs text-ink-secondary">{note.summary}</span>}
                    {counts && <span className="mt-0.5 block text-xs text-ink-muted">{counts}</span>}
                  </span>
                </button>
                {open && (
                  <div
                    // A lone note starts open and stays still; one someone opens fades in.
                    className={`space-y-2 px-3 pb-3 pl-8 text-xs text-slate-600 ${note.id in toggled ? 'animate-[fade-in_180ms_var(--ease-out)]' : ''}`}
                  >
                    <p className="text-sm text-slate-700">{note.summary}</p>
                    {note.statements.length > 0 && (
                      <ul className="space-y-1.5">
                        {note.statements.map((s) => (
                          <li key={`${s.type}-${s.atSeconds}-${s.quote}`}>
                            <span className="font-medium text-ink">{STATEMENT_LABEL[s.type]}</span> · {formatOffset(s.atSeconds)} · “
                            {s.quote}”
                          </li>
                        ))}
                      </ul>
                    )}
                    {note.amounts.length > 0 && <p>Amounts mentioned: {note.amounts.map((a) => `S$${a}`).join(', ')}</p>}
                    {note.agentCommitments.length > 0 && (
                      <div>
                        <p>Agent committed to:</p>
                        <ul className="mt-0.5 list-disc space-y-0.5 pl-4">
                          {note.agentCommitments.map((c) => (
                            <li key={c}>{c}</li>
                          ))}
                        </ul>
                      </div>
                    )}
                    {note.followUps.length > 0 && (
                      <div>
                        <p>Follow-ups:</p>
                        <ul className="mt-0.5 list-disc space-y-0.5 pl-4">
                          {note.followUps.map((f) => (
                            <li key={f}>{f}</li>
                          ))}
                        </ul>
                      </div>
                    )}
                    <div className="flex items-center justify-between gap-2">
                      {note.sourceUrl ? (
                        <a
                          className="inline-flex items-center gap-1 text-xs text-sky-700 hover:underline"
                          href={note.sourceUrl}
                          target="_blank"
                          rel="noreferrer"
                        >
                          Open the recording <ExternalLink size={11} aria-hidden />
                        </a>
                      ) : (
                        <span />
                      )}
                      {canChange && (
                        <Button
                          size="sm"
                          variant="ghost"
                          onClick={() => void remove(note.id)}
                          loading={working === note.id}
                          disabled={working !== null}
                        >
                          <Trash2 size={13} /> Remove
                        </Button>
                      )}
                    </div>
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}

      <Dialog
        open={dialogOpen}
        onClose={() => setDialogOpen(false)}
        title={`Meetings with ${clientName}`}
        scrollable
        size="wide"
        footer={
          <Button variant="secondary" onClick={() => setDialogOpen(false)}>
            Close
          </Button>
        }
      >
        <div className="space-y-3">
          {dialogError && <Notice tone="rose">{dialogError}</Notice>}
          {added && <Notice tone="emerald">Added to the case.</Notice>}
          {lookupText && <Notice tone="amber">{lookupText}</Notice>}
          {overview?.nextMeeting && <p className="text-xs text-ink-secondary">{nextMeetingText(overview.nextMeeting)}</p>}
          {finding && <p className="text-xs text-slate-500">Looking for meetings…</p>}
          {!finding && candidates.length === 0 && !lookupText && !dialogError && (
            <p className="text-[13px] text-ink-secondary">{noMeetingsText(clientName)}</p>
          )}
          {!finding && <p className="text-xs text-ink-muted">{NOTETAKER_WINDOW_TEXT}</p>}
          {candidates.length > 0 && (
            <TableContainer className="rounded-md border">
              <table className="w-full text-xs">
                <THead>
                  <tr>
                    <Th className="px-3 py-2">Date</Th>
                    <Th className="px-3 py-2">Meeting</Th>
                    <Th className="px-3 py-2">Length</Th>
                    <Th className="px-3 py-2">Recording</Th>
                    <Th className="px-3 py-2">
                      <span className="sr-only">Action</span>
                    </Th>
                  </tr>
                </THead>
                <tbody>
                  {candidates.map((c) => (
                    <Tr key={`${c.transcriptId ?? 'calendar'}-${c.startedAt}`} className="h-11">
                      <Td className="whitespace-nowrap px-3 py-2 text-ink-secondary">{formatMeetingDay(c.startedAt)}</Td>
                      <Td className="max-w-[10rem] truncate px-3 py-2 font-medium text-ink" title={c.title}>
                        {c.title}
                      </Td>
                      <Td className="whitespace-nowrap px-3 py-2 text-ink-secondary">{formatDuration(c.durationSeconds) ?? '—'}</Td>
                      <Td className="px-3 py-2">
                        <Pill tone={c.hasTranscript ? 'emerald' : 'slate'}>{recordingLabel(c)}</Pill>
                      </Td>
                      <Td className="px-3 py-2 text-right">
                        {c.hasTranscript && c.transcriptId && c.alreadyAdded && <span className="text-ink-muted">Added</span>}
                        {canChange && c.hasTranscript && c.transcriptId && !c.alreadyAdded && (
                          <Button
                            size="sm"
                            variant="primary"
                            onClick={() => void add(c.transcriptId as string)}
                            loading={working === c.transcriptId}
                            disabled={working !== null}
                          >
                            Add to case
                          </Button>
                        )}
                      </Td>
                    </Tr>
                  ))}
                </tbody>
              </table>
            </TableContainer>
          )}
        </div>
      </Dialog>
    </Card>
  );
}
