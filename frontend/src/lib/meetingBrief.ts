import { CATEGORY_LABEL, type ClientMeeting, type OpenClientCase, STATUS_LABEL } from '@/api/clientRequests';
import type { Attempt } from '@/api/outreachTypes';
import type { ClientNoteResponse } from '@/api/schema';
import { sgDate } from '@/lib/clientCalendar';
import { label } from '@/lib/outreachLabels';

/**
 * The brief before a meeting with a client, from fixed rules over what is already kept: no model reads anything. Pinned
 * facts, notes and promises due by the meeting day and not marked done, the client's open cases, and the last time anyone
 * reached them.
 */
export interface Brief {
  pinned: string[];
  due: Array<{ body: string; on: string }>;
  cases: Array<{ caseNumber: string; text: string }>;
  lastContact: string | null;
}

const MAX_DUE = 5;
const DAY = 86_400_000;
const time = (instant: string) =>
  new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Singapore', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(
    new Date(instant),
  );
const shortDay = (day: string) =>
  new Intl.DateTimeFormat('en-GB', { timeZone: 'UTC', weekday: 'short', day: 'numeric', month: 'short' }).format(
    new Date(`${day}T00:00:00Z`),
  );
const between = (from: string, to: string) => Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY);

/** "Now", "Today, 15:00", "Tomorrow, 10:00" or "Wed 4 Nov, 15:00", in Singapore time. */
export function meetingWhen(meeting: Pick<ClientMeeting, 'startsAt' | 'endsAt'>, now: Date): string {
  const start = Date.parse(meeting.startsAt);
  const end = meeting.endsAt ? Date.parse(meeting.endsAt) : start;
  if (start <= now.getTime() && end > now.getTime()) return 'Now';
  const days = between(sgDate(now), sgDate(meeting.startsAt));
  const day = days === 0 ? 'Today' : days === 1 ? 'Tomorrow' : shortDay(sgDate(meeting.startsAt));
  return `${day}, ${time(meeting.startsAt)}`;
}

/** "ended 20 minutes ago", "ended 3 hours ago", or "ended yesterday at 15:00" for a meeting on an earlier day. */
export function endedAgo(meeting: Pick<ClientMeeting, 'startsAt' | 'endsAt'>, now: Date): string {
  const ended = meeting.endsAt ?? meeting.startsAt;
  const minutes = Math.max(1, Math.round((now.getTime() - Date.parse(ended)) / 60_000));
  const days = between(sgDate(ended), sgDate(now));
  if (days > 0) return `ended ${days === 1 ? 'yesterday' : shortDay(sgDate(ended))} at ${time(ended)}`;
  if (minutes < 60) return `ended ${minutes} minute${minutes === 1 ? '' : 's'} ago`;
  const hours = Math.floor(minutes / 60);
  return `ended ${hours} hour${hours === 1 ? '' : 's'} ago`;
}

export function buildBrief(
  clientId: string,
  meetingDay: string,
  today: string,
  notes: ClientNoteResponse[],
  openCases: OpenClientCase[],
  lastAttempt: Attempt | null,
  /** Notes whose reminder the Agent marked done in Follow-ups. */
  doneNotes: ReadonlySet<string> = new Set(),
): Brief {
  const due = notes
    .filter((n) => n.remindOn && n.remindOn <= meetingDay && !doneNotes.has(n.noteId))
    .sort((a, b) => (a.remindOn ?? '').localeCompare(b.remindOn ?? ''))
    .slice(0, MAX_DUE)
    .map((n) => ({ body: n.body, on: n.remindOn as string }));
  const cases = openCases
    .filter((c) => c.clientRef === clientId)
    .map((c) => ({
      caseNumber: c.caseNumber,
      text: `${CATEGORY_LABEL[c.category]} · ${STATUS_LABEL[c.status]}${c.dueAt ? ` · due ${shortDay(sgDate(c.dueAt))}` : ''}`,
    }));
  return {
    pinned: notes.filter((n) => n.pinned).map((n) => n.body),
    due,
    cases,
    lastContact: lastAttempt ? contactLine(lastAttempt, today) : null,
  };
}

const BY: Record<Attempt['channel'], string> = { PHONE: 'by phone', SMS: 'by SMS', EMAIL: 'by email', BRANCH: 'in branch' };

/** "12 days ago by phone: connected". */
function contactLine(attempt: Attempt, today: string) {
  const days = between(sgDate(attempt.occurredAt), today);
  const ago = days <= 0 ? 'Today' : days === 1 ? 'Yesterday' : `${days} days ago`;
  return `${ago} ${BY[attempt.channel]}: ${label(attempt.outcome).toLowerCase()}`;
}

/** "overdue since 28 Oct" for a reminder already past, else "due Fri 6 Nov". */
export function dueLabel(on: string, today: string): string {
  return on < today ? `overdue since ${shortDay(on).replace(/^\w+ /, '')}` : `due ${shortDay(on)}`;
}
