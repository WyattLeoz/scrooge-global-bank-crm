import type { QueueItem } from '@/api/outreachTypes';
import type { NoteReminderResponse } from '@/api/schema';
import type { Client } from '@/api/types';

export type MomentKind = 'BIRTHDAY' | 'MILESTONE' | 'ANNIVERSARY' | 'CALLBACK' | 'NOTE';

/** Something about one client on one day. Dates are Singapore calendar days, YYYY-MM-DD. */
export interface Moment {
  id: string;
  date: string;
  kind: MomentKind;
  clientId: string;
  clientName: string;
  title: string;
  href: string;
  /** The Agent marked this reminder done; the calendar still shows it, dimmed. */
  done?: boolean;
}

export const MOMENT_LABEL: Record<MomentKind, string> = {
  BIRTHDAY: 'Birthday',
  MILESTONE: 'Milestone age',
  ANNIVERSARY: 'Years with the bank',
  CALLBACK: 'Callback',
  NOTE: 'Note reminder',
};

/** Ages that change a client's money decisions in Singapore. */
const MILESTONES: Record<number, string> = {
  55: 'CPF Retirement Account is set up',
  65: 'CPF LIFE payouts can start',
};

/** The title of a birthday, milestone or anniversary moment: "Turns 36", "Turns 55 · CPF ...", "5 years with the bank". */
export function momentTitle(kind: 'BIRTHDAY' | 'MILESTONE' | 'ANNIVERSARY', count: number): string {
  if (kind === 'ANNIVERSARY') return count === 1 ? '1 year with the bank' : `${count} years with the bank`;
  const milestone = MILESTONES[count];
  return milestone ? `Turns ${count} · ${milestone}` : `Turns ${count}`;
}

const pad = (n: number) => String(n).padStart(2, '0');
const ymd = (y: number, m: number, d: number) => `${y}-${pad(m)}-${pad(d)}`;
const isLeap = (y: number) => (y % 4 === 0 && y % 100 !== 0) || y % 400 === 0;

/** A yearly date in a given year; 29 February falls on 28 February in other years. */
function yearly(year: number, month: number, day: number) {
  return month === 2 && day === 29 && !isLeap(year) ? ymd(year, 2, 28) : ymd(year, month, day);
}

/** The Singapore calendar day of an instant. */
export function sgDate(instant: string | Date): string {
  const date = typeof instant === 'string' ? new Date(instant) : instant;
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Singapore', year: 'numeric', month: '2-digit', day: '2-digit' }).format(date);
}

/** The instant a Singapore calendar day ends (Singapore has no daylight saving), for the callbacks due by then. */
export function endOfSgDay(date: string): string {
  return new Date(Date.parse(`${date}T00:00:00+08:00`) + 86_400_000).toISOString();
}

/** The Agent's clients by id, with the name the app shows. Deleted clients are left out. */
export function clientNames(clients: Client[]): Map<string, string> {
  return new Map(clients.filter((c) => c.lifecycle !== 'DELETED').map((c) => [c.clientId, `${c.firstName} ${c.lastName}`]));
}

/** Birthdays, milestone ages and round years with the bank between from and to, inclusive. */
export function clientMoments(clients: Client[], from: string, to: string): Moment[] {
  const moments: Moment[] = [];
  const firstYear = Number(from.slice(0, 4));
  const lastYear = Number(to.slice(0, 4));
  for (const c of clients) {
    if (c.lifecycle === 'DELETED') continue;
    const clientName = `${c.firstName} ${c.lastName}`;
    const href = `/app/clients/${c.clientId}`;
    const [bornYear, bornMonth, bornDay] = c.dateOfBirth.split('-').map(Number);
    const [joinedYear, joinedMonth, joinedDay] = sgDate(c.createdAt).split('-').map(Number);
    for (let year = firstYear; year <= lastYear; year++) {
      const birthday = yearly(year, bornMonth, bornDay);
      const age = year - bornYear;
      if (age > 0 && birthday >= from && birthday <= to) {
        const milestone = MILESTONES[age];
        moments.push({
          id: `${c.clientId}:birthday:${year}`,
          date: birthday,
          kind: milestone ? 'MILESTONE' : 'BIRTHDAY',
          clientId: c.clientId,
          clientName,
          title: momentTitle(milestone ? 'MILESTONE' : 'BIRTHDAY', age),
          href,
        });
      }
      const years = year - joinedYear;
      const anniversary = yearly(year, joinedMonth, joinedDay);
      if ((years === 1 || (years > 0 && years % 5 === 0)) && anniversary >= from && anniversary <= to) {
        moments.push({
          id: `${c.clientId}:joined:${year}`,
          date: anniversary,
          kind: 'ANNIVERSARY',
          clientId: c.clientId,
          clientName,
          title: momentTitle('ANNIVERSARY', years),
          href,
        });
      }
    }
  }
  return sortMoments(moments);
}

/**
 * Open callbacks from the outreach queue, on the day they are due. Outreach sends no names, so each takes the client's
 * name from the Agent's own clients; a callback for a client not among them is left out.
 */
export function callbackMoments(items: QueueItem[], clients: Client[]): Moment[] {
  const names = clientNames(clients);
  return sortMoments(
    items.flatMap((item) => {
      const clientName = names.get(item.client.clientId);
      if (!clientName) return [];
      return [
        {
          id: `callback:${item.itemId}`,
          date: sgDate(item.dueAt),
          kind: 'CALLBACK' as const,
          clientId: item.client.clientId,
          clientName,
          title: 'Callback',
          href: `/app/clients/${item.client.clientId}?tab=contacts`,
        },
      ];
    }),
  );
}

/** Notes the agent asked to be reminded about, on their remind-me day. */
export function noteMoments(notes: NoteReminderResponse[]): Moment[] {
  return sortMoments(
    notes.map((n) => ({
      id: `note:${n.noteId}`,
      date: n.remindOn,
      kind: 'NOTE' as const,
      clientId: n.clientId,
      clientName: n.clientName,
      title: n.body.length > 90 ? `${n.body.slice(0, 89)}…` : n.body,
      href: `/app/clients/${n.clientId}`,
    })),
  );
}

export function sortMoments(moments: Moment[]): Moment[] {
  return [...moments].sort((a, b) => a.date.localeCompare(b.date) || a.clientName.localeCompare(b.clientName));
}

export interface DayCell {
  date: string;
  day: number;
  inMonth: boolean;
}

/** The weeks shown for a month (YYYY-MM), Monday first, padded with the neighbouring months' days. */
export function monthGrid(month: string): DayCell[][] {
  const [year, m] = month.split('-').map(Number);
  const first = Date.UTC(year, m - 1, 1);
  const lead = (new Date(first).getUTCDay() + 6) % 7;
  const days = new Date(Date.UTC(year, m, 0)).getUTCDate();
  const weeks: DayCell[][] = [];
  for (let i = 0; i < Math.ceil((lead + days) / 7) * 7; i++) {
    const date = new Date(first + (i - lead) * 86_400_000);
    if (i % 7 === 0) weeks.push([]);
    weeks[weeks.length - 1].push({
      date: date.toISOString().slice(0, 10),
      day: date.getUTCDate(),
      inMonth: date.getUTCMonth() === m - 1,
    });
  }
  return weeks;
}

/** The month before or after a month, as YYYY-MM. */
export function shiftMonth(month: string, by: number): string {
  const [year, m] = month.split('-').map(Number);
  const date = new Date(Date.UTC(year, m - 1 + by, 1));
  return date.toISOString().slice(0, 7);
}
