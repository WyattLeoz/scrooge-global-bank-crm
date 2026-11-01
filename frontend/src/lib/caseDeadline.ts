import type { DeadlineState } from '../api/clientRequests';

export type DeadlineTone = 'rose' | 'amber' | 'slate';

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/** "6 Nov", in Singapore, where agents work. */
function shortDay(at: Date) {
  return at.toLocaleDateString('en-SG', { day: 'numeric', month: 'short', timeZone: 'Asia/Singapore' });
}

function span(ms: number) {
  if (ms >= 2 * DAY) return `${Math.floor(ms / DAY)}d`;
  return `${Math.max(1, Math.floor(ms / HOUR))}h`;
}

/**
 * How a case's deadline reads in a list: "Overdue 2d" in rose, "Due in 5h" in amber, "Due 6 Nov" in slate. The state
 * comes from the case service; only the wording uses the clock. Null for a closed case or one with no deadline.
 */
export function deadlineLabel(
  c: { dueAt: string | null; deadline: DeadlineState | null },
  now: Date = new Date(),
): { text: string; tone: DeadlineTone; title: string } | null {
  if (!c.deadline || !c.dueAt) return null;
  const due = new Date(c.dueAt);
  const title = `Due ${due.toLocaleString('en-SG', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Singapore' })}`;
  const left = due.getTime() - now.getTime();
  if (c.deadline === 'OVERDUE') return { text: `Overdue ${span(Math.max(0, -left))}`, tone: 'rose', title };
  if (c.deadline === 'DUE_SOON') return { text: `Due in ${span(Math.max(0, left))}`, tone: 'amber', title };
  return { text: `Due ${shortDay(due)}`, tone: 'slate', title };
}
