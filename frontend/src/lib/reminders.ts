import { CATEGORY_LABEL, type CompletedClientCase } from '@/api/clientRequests';
import type { QueueItem } from '@/api/outreachTypes';
import type { NoteReminderResponse, ReminderStateResponse } from '@/api/schema';
import type { Client } from '@/api/types';
import { callbackMoments, clientMoments, sgDate, type Moment } from './clientCalendar';

export type ReminderKind = 'BIRTHDAY' | 'MILESTONE' | 'ANNIVERSARY' | 'CALLBACK' | 'NOTE' | 'CASE_FIXED';
export type ReminderSection = 'OVERDUE' | 'TODAY' | 'UPCOMING';

/** One thing to act on for one client. Dates are Singapore calendar days, YYYY-MM-DD. */
export interface Reminder {
  /** Names this occurrence for Client Management's done and snoozed states, e.g. BIRTHDAY:2026-11-05. */
  key: string;
  kind: ReminderKind;
  clientId: string;
  clientName: string;
  /** The day it is about: the birthday, the callback, the note's remind-me day. */
  date: string;
  section: ReminderSection;
  title: string;
  why: string;
  href: string;
  /** Birthdays, milestones, anniversaries and follow-ups can open a drafted email. */
  draftable: boolean;
  /** A check-in on a case the client's previous agent completed: the Agent is new to them. */
  handedOver?: true;
}

export const REMINDER_LABEL: Record<ReminderKind, string> = {
  BIRTHDAY: 'Birthday',
  MILESTONE: 'Milestone age',
  ANNIVERSARY: 'Years with the bank',
  CALLBACK: 'Callback',
  NOTE: 'Your note',
  CASE_FIXED: 'Case fixed',
};

/** How many days ahead each kind shows up, so there is time to prepare. */
export const LEAD_DAYS: Record<ReminderKind, number> = {
  BIRTHDAY: 3,
  MILESTONE: 14,
  ANNIVERSARY: 7,
  CALLBACK: 0,
  NOTE: 0,
  CASE_FIXED: 0,
};

/** A completed case brings a check-in this many days later: long enough for the fix to show, soon enough to matter. */
export const CHECK_IN_AFTER_FIX_DAYS = 3;

/** Past events stay as overdue for this long; a note or callback stays until it is done. */
export const OVERDUE_DAYS = 14;
const LOOKBACK_DAYS = 30;
export const SECTION_LABEL: Record<ReminderSection, string> = { OVERDUE: 'Overdue', TODAY: 'Today', UPCOMING: 'Coming up' };

export function addDays(date: string, days: number): string {
  const [y, m, d] = date.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10);
}

/** The window of days to load: back far enough for overdue items, ahead far enough for the longest lead. */
export function reminderWindow(today: string) {
  return { from: addDays(today, -LOOKBACK_DAYS), to: addDays(today, Math.max(...Object.values(LEAD_DAYS))) };
}

const keyPart = (value: string) => value.replace(/[^A-Za-z0-9-]/g, '-').slice(0, 60);

export function fromMoment(m: Moment): Omit<Reminder, 'section'> {
  const kind = m.kind as ReminderKind;
  const why =
    kind === 'BIRTHDAY'
      ? `Birthday on ${dayLabel(m.date)}.`
      : kind === 'MILESTONE'
        ? `${m.title.split(' · ')[0]} on ${dayLabel(m.date)}: a natural time to review their plans.`
        : kind === 'ANNIVERSARY'
          ? `Joined the bank on this day: ${m.title}.`
          : `Callback due ${dayLabel(m.date)}.`;
  return {
    key: kind === 'CALLBACK' ? `CALLBACK:${keyPart(m.id.replace(/^callback:/, ''))}` : `${kind}:${m.date}`,
    kind,
    clientId: m.clientId,
    clientName: m.clientName,
    date: m.date,
    title: kind === 'BIRTHDAY' ? `${m.title} on ${dayLabel(m.date)}` : m.title,
    why,
    href: m.href,
    draftable: kind !== 'CALLBACK',
  };
}

/** The key Client Management keeps a calendar moment's done or snoozed state under. */
export function momentKey(m: Moment): string {
  return m.kind === 'NOTE' ? `NOTE:${m.id.replace(/^note:/, '')}` : fromMoment(m).key;
}

export function fromNote(n: NoteReminderResponse): Omit<Reminder, 'section'> {
  return {
    key: `NOTE:${n.noteId}`,
    kind: 'NOTE',
    clientId: n.clientId,
    clientName: n.clientName,
    date: n.remindOn,
    title: n.body.length > 90 ? `${n.body.slice(0, 89)}…` : n.body,
    why: `You asked to be reminded on ${dayLabel(n.remindOn)}.`,
    href: `/app/clients/${n.clientId}`,
    draftable: true,
  };
}

export function fromFixedCase(c: CompletedClientCase): Omit<Reminder, 'section'> {
  const fixedOn = sgDate(c.completedAt);
  const category = CATEGORY_LABEL[c.category].toLowerCase();
  const fixed = {
    key: `CASE_FIXED:${keyPart(c.caseNumber)}`,
    kind: 'CASE_FIXED' as const,
    clientId: c.clientRef,
    clientName: c.clientName,
    date: addDays(fixedOn, CHECK_IN_AFTER_FIX_DAYS),
    draftable: true,
  };
  if (c.handedOver) {
    // The case stays with the agent who completed it, so the new agent is sent to the client instead.
    return {
      ...fixed,
      title: `Introduce yourself after ${category} ${c.caseNumber}`,
      why: `Their ${category} was completed on ${dayLabel(fixedOn)}, before they moved to you. Say hello and ask how it went.`,
      href: `/app/clients/${c.clientRef}`,
      handedOver: true,
    };
  }
  return {
    ...fixed,
    title: `Check in after ${category} ${c.caseNumber}`,
    why: `You completed their ${category} on ${dayLabel(fixedOn)}. Ask how it went.`,
    href: `/app/cases/${c.caseNumber}`,
  };
}

/**
 * Everything due for the Agent today: overdue items, today's, and upcoming ones within their lead time, or within
 * {@code aheadDays} for every kind when it is given. Done reminders are left out, and snoozed ones until their day comes.
 */
export function buildReminders(
  input: {
    today: string;
    clients: Client[];
    queue: QueueItem[];
    notes: NoteReminderResponse[];
    states: ReminderStateResponse[];
    /** Cases completed recently, each bringing a check-in; missing when the case service can't be reached. */
    completedCases?: CompletedClientCase[];
  },
  aheadDays?: number,
): Reminder[] {
  const { today } = input;
  const { from, to } = reminderWindow(today);
  const state = new Map(input.states.map((s) => [`${s.clientId}|${s.key}`, s]));
  const candidates = [
    ...clientMoments(input.clients, from, to).map(fromMoment),
    ...callbackMoments(input.queue, input.clients)
      .filter((m) => m.date <= to)
      .map(fromMoment),
    ...input.notes.map(fromNote),
    ...(input.completedCases ?? []).map(fromFixedCase),
  ];
  const reminders: Reminder[] = [];
  for (const r of candidates) {
    const s = state.get(`${r.clientId}|${r.key}`);
    if (s?.status === 'DONE') continue;
    if (s?.status === 'SNOOZED' && s.snoozedUntil && s.snoozedUntil > today) continue;
    if (r.date > addDays(today, aheadDays ?? LEAD_DAYS[r.kind])) continue;
    const isEvent = r.kind === 'BIRTHDAY' || r.kind === 'MILESTONE' || r.kind === 'ANNIVERSARY';
    if (r.date < today && isEvent && r.date < addDays(today, -OVERDUE_DAYS)) continue;
    const section: ReminderSection = r.date < today ? 'OVERDUE' : r.date === today ? 'TODAY' : 'UPCOMING';
    reminders.push({ ...r, section });
  }
  return reminders.sort((a, b) => a.date.localeCompare(b.date) || a.clientName.localeCompare(b.clientName));
}

export function dayLabel(date: string): string {
  return new Intl.DateTimeFormat('en-SG', { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'Asia/Singapore' }).format(
    new Date(`${date}T00:00:00+08:00`),
  );
}

export interface Draft {
  subject: string;
  body: string;
}

/** Fixed starting points for the email. The Agent edits before sending; nothing is sent on its own. */
export function draftFor(reminder: Reminder, client: { firstName: string }, agentName: string): Draft {
  const first = client.firstName;
  const sign = `\n\nWarm regards,\n${agentName}`;
  switch (reminder.kind) {
    case 'BIRTHDAY':
      return {
        subject: `Happy birthday, ${first}!`,
        body: `Hi ${first},\n\nWishing you a very happy birthday! I hope you have a lovely day.${sign}`,
      };
    case 'MILESTONE': {
      const age = Number(reminder.title.match(/Turns (\d+)/)?.[1]);
      const detail =
        age === 55
          ? 'Your CPF Retirement Account is set up at 55, so it can be a good moment to look at your retirement savings together.'
          : 'CPF LIFE payouts can start from 65, so it can be a good moment to look at how you would like to receive them.';
      return {
        subject: `Happy ${age}th birthday, ${first}`,
        body: `Hi ${first},\n\nHappy ${age}th birthday! ${detail} If that would help, I'd be glad to find a time that suits you.${sign}`,
      };
    }
    case 'ANNIVERSARY': {
      const years = reminder.title.match(/^(\d+)/)?.[1] ?? '';
      const span = years === '1' ? 'a year' : `${years} years`;
      return {
        subject: `Thank you for ${span} with us`,
        body: `Hi ${first},\n\nIt's been ${span} since you joined us, and I wanted to say thank you. If there's anything I can help with, I'm always happy to hear from you.${sign}`,
      };
    }
    case 'CASE_FIXED':
      if (reminder.handedOver) {
        return {
          subject: 'Your new relationship manager',
          body: `Hi ${first},\n\nI'm ${agentName}, and I'm now your relationship manager. I saw your recent request was sorted out, so I wanted to say hello and check that everything has been working as it should since. If anything still isn't right, or there's anything else I can help with, just reply.${sign}`,
        };
      }
      return {
        subject: 'Checking in',
        body: `Hi ${first},\n\nI wanted to check that everything has been working as it should since we sorted out your request. If anything still isn't right, just reply and I'll look into it.${sign}`,
      };
    default:
      return { subject: 'Following up', body: `Hi ${first},\n\nI wanted to follow up with you.${sign}` };
  }
}
