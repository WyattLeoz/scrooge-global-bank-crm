import type {
  CalendarState,
  FirefliesState,
  MeetingCandidate,
  MeetingLookup,
  MeetingNote,
  MeetingStatementType,
} from '../../api/clientRequests';

/** The checklist item a kept statement is evidence for. Mirrors the backend's StatementType; the others show on the note only. */
export const STATEMENT_REQUIREMENT: Record<MeetingStatementType, string | null> = {
  NEW_DETAILS: 'NEW_DETAILS_STATED',
  DISPUTE_REASON: 'DISPUTE_REASON',
  CARD_STATUS: 'CARD_STATUS',
  TRANSACTION_DETAILS: 'TRANSACTION_DETAILS',
  DOCUMENT_PROMISED: null,
  OTHER: null,
};

export const STATEMENT_LABEL: Record<MeetingStatementType, string> = {
  NEW_DETAILS: 'New details',
  DISPUTE_REASON: 'Reason for the dispute',
  CARD_STATUS: 'Card status',
  TRANSACTION_DETAILS: 'Transaction details',
  DOCUMENT_PROMISED: 'Document promised',
  OTHER: 'Other',
};

/** Where in the recording a sentence starts, as minutes and seconds ("12:04"). */
export function formatOffset(seconds: number): string {
  const whole = Math.max(0, Math.floor(seconds));
  return `${String(Math.floor(whole / 60)).padStart(2, '0')}:${String(whole % 60).padStart(2, '0')}`;
}

/** "8 Oct 2026", in Singapore time like the rest of the case pages. */
export function formatMeetingDay(iso: string): string {
  return new Date(iso).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Asia/Singapore' });
}

export function formatDuration(seconds: number | null): string | null {
  if (seconds === null || seconds <= 0) return null;
  return `${Math.max(1, Math.round(seconds / 60))} min`;
}

/** A copy of the list with the most recent meeting first. */
export function newestFirst<T extends { startedAt: string }>(items: readonly T[]): T[] {
  return [...items].sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt));
}

export function recordingLabel(candidate: Pick<MeetingCandidate, 'hasTranscript'>): string {
  return candidate.hasTranscript ? 'Transcript' : 'Calendar only';
}

/** "3 checklist answers · 2 commitments · S$89.90": what a stored note holds, for its collapsed row. */
export function noteCountsLine(note: Pick<MeetingNote, 'statements' | 'agentCommitments' | 'amounts'>): string {
  const answers = note.statements.filter((s) => STATEMENT_REQUIREMENT[s.type] !== null).length;
  const commitments = note.agentCommitments.length;
  const parts = [
    answers > 0 ? `${answers} checklist ${answers === 1 ? 'answer' : 'answers'}` : null,
    commitments > 0 ? `${commitments} ${commitments === 1 ? 'commitment' : 'commitments'}` : null,
    note.amounts.length > 0 ? note.amounts.map((a) => `S$${a}`).join(', ') : null,
  ];
  return parts.filter((p) => p !== null).join(' · ');
}

const NEXT_MEETING_FORMAT = new Intl.DateTimeFormat('en-GB', {
  weekday: 'short',
  day: 'numeric',
  month: 'short',
  hour: 'numeric',
  minute: '2-digit',
  hour12: true,
  timeZone: 'Asia/Singapore',
});

/** "Next meeting: Card review · Thu, 5 Nov, 2:30 pm", in Singapore time. */
export function nextMeetingText(next: { title: string; startsAt: string }): string {
  const p = Object.fromEntries(NEXT_MEETING_FORMAT.formatToParts(new Date(next.startsAt)).map((part) => [part.type, part.value]));
  return `Next meeting: ${next.title} · ${p.weekday}, ${p.day} ${p.month}, ${p.hour}:${p.minute} ${String(p.dayPeriod).toLowerCase()}`;
}

export function noMeetingsText(clientName: string): string {
  return `No meetings with ${clientName} were found in the last 30 days before this case or the next 14 days.`;
}

export const NO_NOTES_TEXT = 'Add a recorded meeting with this client to use what was said on the call.';

export interface MeetingEvidence {
  quote: string;
  atSeconds: number;
  startedAt: string;
  title: string;
}

/** Kept statements by the checklist item they answer, for items still pending. Never ticks anything. */
export function meetingEvidence(
  requirements: ReadonlyArray<{ code: string; status: string }>,
  notes: readonly MeetingNote[],
): Record<string, MeetingEvidence[]> {
  const pending = new Set(requirements.filter((r) => r.status === 'PENDING').map((r) => r.code));
  const evidence: Record<string, MeetingEvidence[]> = {};
  for (const note of notes) {
    for (const statement of note.statements) {
      const code = STATEMENT_REQUIREMENT[statement.type];
      if (!code || !pending.has(code)) continue;
      const lines = evidence[code] ?? [];
      lines.push({ quote: statement.quote, atSeconds: statement.atSeconds, startedAt: note.startedAt, title: note.title });
      evidence[code] = lines;
    }
  }
  return evidence;
}

export function evidenceText(e: MeetingEvidence): string {
  return `Said in the meeting on ${formatMeetingDay(e.startedAt)} at ${formatOffset(e.atSeconds)}: “${e.quote}”`;
}

/** Why the lookup found less than it could, in plain words; null when there is nothing to say. */
export function lookupMessage(lookup: MeetingLookup): string | null {
  switch (lookup.status) {
    case 'NOT_RUN':
    case 'OK':
      return null;
    case 'NO_CLIENT_EMAIL':
      return lookup.message ?? 'This case has no client email, so its meetings cannot be matched.';
    case 'CASE_CLOSED':
      return lookup.message ?? 'This case is closed, so no meetings can be added.';
    case 'READ_ONLY':
      return lookup.message ?? 'Only the agent on this case can look for meetings.';
    case 'PARTIAL':
      return lookup.message ?? 'One meeting source could not be read.';
    case 'UNAVAILABLE':
      return lookup.message ?? 'Meetings could not be looked up right now.';
  }
}

export const BUILT_IN_MEETINGS_TEXT =
  'This environment uses built-in example meetings. No Google Calendar or Fireflies account is connected.';

export function calendarStateText(state: CalendarState): string {
  switch (state) {
    case 'CONNECTED':
      return 'Connected through Gmail.';
    case 'RECONNECT_FOR_CALENDAR':
      return 'Reconnect Gmail and allow Calendar access to see meetings with clients.';
    case 'NOT_CONNECTED':
      return 'Connect Gmail first. Calendar access is requested with it.';
    case 'NOT_CONFIGURED':
      return 'Google is not set up for this environment yet.';
  }
}

/** The button that starts the Gmail sign-in with the Calendar permission; null when there is nothing to do. */
export function calendarAction(state: CalendarState): 'Connect' | 'Reconnect' | null {
  switch (state) {
    case 'NOT_CONNECTED':
      return 'Connect';
    case 'RECONNECT_FOR_CALENDAR':
      return 'Reconnect';
    case 'CONNECTED':
    case 'NOT_CONFIGURED':
      return null;
  }
}

export function firefliesStateText(state: FirefliesState, accountEmail: string | null): string {
  switch (state) {
    case 'CONNECTED':
      return accountEmail ? `Connected as ${accountEmail}.` : 'Connected.';
    case 'NOT_CONNECTED':
      return 'Add your Fireflies API key to find recorded meetings with clients. You can find it in Fireflies under Integrations, then Fireflies API.';
    case 'NOT_CONFIGURED':
      return 'Saving a Fireflies key is not set up for this environment yet.';
  }
}
