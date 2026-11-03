import type { ClientCases, CompletedClientCase, OpenClientCase } from '@/api/clientRequests';
import type { FollowUpBoardReason, FollowUpBoardResponse, QueueItem } from '@/api/outreachTypes';
import type { NoteReminderResponse, ReminderStateResponse } from '@/api/schema';
import type { Client } from '@/api/types';
import { clientNames, momentTitle, sgDate } from './clientCalendar';
import {
  addDays,
  buildReminders,
  fromFixedCase,
  fromMoment,
  fromNote,
  type Reminder,
  type ReminderKind,
  type ReminderSection,
} from './reminders';

/**
 * Follow-ups: the clients the Agent should get back to, and why. Reasons come from client memory (birthdays, milestone
 * ages, years with the bank, and notes or promises with a remind-me day), from Smart Case Desk (a check-in after a case
 * is completed) and from Engagement & Outreach (callbacks the client asked for). Each client shows once, in the column of
 * their most pressing reason, with any case still open for them, so no one pitches a product to a client waiting on a
 * fix. Pure.
 */

export type FollowUpColumn = 'OVERDUE' | 'TODAY' | 'WEEK';
export type ReasonKind = ReminderKind | 'PROMISE';

export interface FollowUpReason {
  id: string;
  kind: ReasonKind;
  column: FollowUpColumn;
  /** The Singapore day it is due or about. */
  date: string;
  title: string;
  why: string;
  /** Set for client memory reasons: done and snoozed in Client Management. */
  reminder?: Reminder;
  /** Set for callbacks: resolved by recording a contact with Engagement & Outreach. */
  queueItem?: QueueItem;
}

export interface ClientFollowUp {
  clientId: string;
  clientName: string;
  column: FollowUpColumn;
  /** The most pressing reason's day. */
  date: string;
  /** Most pressing first. */
  reasons: FollowUpReason[];
  /** The client's cases still open with this Agent, soonest due first. */
  openCases: OpenClientCase[];
}

/** "This week" is the next seven days after today. */
export const WEEK_DAYS = 7;
export const COLUMNS: FollowUpColumn[] = ['OVERDUE', 'TODAY', 'WEEK'];
export const COLUMN_LABEL: Record<FollowUpColumn, string> = { OVERDUE: 'Overdue', TODAY: 'Today', WEEK: 'This week' };
export const KIND_LABEL: Record<ReasonKind, string> = {
  BIRTHDAY: 'Birthday',
  MILESTONE: 'Milestone age',
  ANNIVERSARY: 'Years with us',
  NOTE: 'Your note',
  PROMISE: 'Promise',
  CALLBACK: 'Callback',
  CASE_FIXED: 'Case fixed',
};

/** Notes saved from client memory start this way when they record what the Agent promised. */
const PROMISE = /^I promised:/;
const ORDER: Record<FollowUpColumn, number> = { OVERDUE: 0, TODAY: 1, WEEK: 2 };

function fromReminder(r: Reminder): FollowUpReason {
  return {
    id: `memory:${r.key}`,
    kind: r.kind === 'NOTE' && PROMISE.test(r.title) ? 'PROMISE' : r.kind,
    column: r.section === 'OVERDUE' ? 'OVERDUE' : r.section === 'TODAY' ? 'TODAY' : 'WEEK',
    date: r.date,
    title: r.title,
    why: r.why,
    reminder: r,
  };
}

/** A callback within the week. */
function fromCallback(item: QueueItem, today: string): FollowUpReason | null {
  const date = sgDate(item.dueAt);
  if (date > addDays(today, WEEK_DAYS)) return null;
  return {
    id: `callback:${item.itemId}`,
    kind: 'CALLBACK',
    column: item.overdue || date < today ? 'OVERDUE' : date === today ? 'TODAY' : 'WEEK',
    date,
    title: 'Asked you to call back',
    why: item.whyInQueue,
    queueItem: item,
  };
}

const pressing = (a: FollowUpReason, b: FollowUpReason) => ORDER[a.column] - ORDER[b.column] || a.date.localeCompare(b.date);

/**
 * Every client to follow up with this week, most pressing first. Client memory reasons show up to a week ahead; done
 * ones are left out, and snoozed ones until their day. Outreach sends callbacks without names, so each takes its
 * client's name from the Agent's own clients, and one for a client not among them is left out.
 */
export function buildFollowUps(input: {
  today: string;
  clients: Client[];
  /** Open callbacks from Engagement & Outreach; empty when it can't be reached. */
  queue: QueueItem[];
  notes: NoteReminderResponse[];
  states: ReminderStateResponse[];
  /** Missing while loading or when the case service can't be reached: no warnings or check-ins then. */
  cases?: ClientCases;
  /** Clients who asked not to be contacted, as far as they are known: they get no check-in. */
  closed?: ReadonlySet<string>;
}): ClientFollowUp[] {
  const memory = buildReminders({ ...input, queue: [], completedCases: input.cases?.completed }, WEEK_DAYS);
  const open = new Map<string, OpenClientCase[]>();
  for (const c of input.cases?.open ?? []) open.set(c.clientRef, [...(open.get(c.clientRef) ?? []), c]);
  const names = new Map<string, string>();
  const reasons = new Map<string, FollowUpReason[]>();
  const add = (clientId: string, name: string, reason: FollowUpReason) => {
    names.set(clientId, names.get(clientId) ?? name);
    reasons.set(clientId, [...(reasons.get(clientId) ?? []), reason]);
  };
  const mine = clientNames(input.clients);
  for (const r of memory) {
    // A check-in is for the client's own Agent, and Outreach would refuse it for a client who asked not to be contacted.
    if (r.kind === 'CASE_FIXED' && (!mine.has(r.clientId) || input.closed?.has(r.clientId))) continue;
    add(r.clientId, r.clientName, fromReminder(r));
  }
  for (const item of input.queue) {
    const name = mine.get(item.client.clientId);
    const reason = fromCallback(item, input.today);
    if (name && reason) add(item.client.clientId, name, reason);
  }
  return [...reasons.entries()]
    .map(([clientId, list]) => {
      const sorted = [...list].sort(pressing);
      return {
        clientId,
        clientName: names.get(clientId) ?? '',
        column: sorted[0].column,
        date: sorted[0].date,
        reasons: sorted,
        openCases: open.get(clientId) ?? [],
      };
    })
    .sort((a, b) => ORDER[a.column] - ORDER[b.column] || a.date.localeCompare(b.date) || a.clientName.localeCompare(b.clientName));
}

const SECTION: Record<FollowUpColumn, ReminderSection> = { OVERDUE: 'OVERDUE', TODAY: 'TODAY', WEEK: 'UPCOMING' };

/** One reason from the server's board, with the same title, why and reminder the browser used to work out itself. */
function fromBoardReason(r: FollowUpBoardReason, clientId: string, clientName: string, today: string): FollowUpReason | null {
  if (r.kind === 'CALLBACK') {
    const reason = r.callback ? fromCallback(r.callback, today) : null;
    return reason ? { ...reason, column: r.column } : null;
  }
  let base: Omit<Reminder, 'section'> | null = null;
  if (r.kind === 'BIRTHDAY' || r.kind === 'MILESTONE' || r.kind === 'ANNIVERSARY') {
    const count = r.kind === 'ANNIVERSARY' ? r.years : r.age;
    if (count === undefined) return null;
    base = fromMoment({
      id: `${clientId}:${r.kind}:${r.date}`,
      date: r.date,
      kind: r.kind,
      clientId,
      clientName,
      title: momentTitle(r.kind, count),
      href: `/app/clients/${clientId}`,
    });
  } else if ((r.kind === 'NOTE' || r.kind === 'PROMISE') && r.note) {
    base = fromNote(r.note);
  } else if (r.kind === 'CASE_FIXED' && r.completedCase) {
    base = fromFixedCase(r.completedCase as CompletedClientCase);
  }
  if (!base) return null;
  const reminder: Reminder = { ...base, key: r.reminderKey ?? base.key, section: SECTION[r.column] };
  return { ...fromReminder(reminder), id: r.id, column: r.column };
}

/** The board Engagement & Outreach merged, as the app shows it. Order is the server's. */
export function followUpsFromBoard(board: FollowUpBoardResponse): ClientFollowUp[] {
  return board.items.map((item) => ({
    clientId: item.clientId,
    clientName: item.clientName,
    column: item.column,
    date: item.date,
    reasons: item.reasons.flatMap((r) => fromBoardReason(r, item.clientId, item.clientName, board.today) ?? []),
    openCases: item.openCases as OpenClientCase[],
  }));
}

const SHORT_DAY = new Intl.DateTimeFormat('en-SG', { weekday: 'short', timeZone: 'Asia/Singapore' });

/** "2d late", "today" or "Mon": when a reason is, from today. */
export function whenLabel(reason: Pick<FollowUpReason, 'date'>, today: string): string {
  if (reason.date === today) return 'today';
  const days = Math.round((Date.parse(`${today}T00:00:00Z`) - Date.parse(`${reason.date}T00:00:00Z`)) / 86_400_000);
  if (days > 0) return `${days}d late`;
  return days === -1 ? 'tomorrow' : SHORT_DAY.format(new Date(`${reason.date}T00:00:00+08:00`));
}
