import { Award, Cake, CalendarHeart, CircleCheck, Handshake, Mail, MessageSquare, Phone, StickyNote, Store } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import type { ChipTone } from '@/components/ui/IconChip';

/** One icon and colour per kind of reason to get back to a client, used on the board, the panel and the calendar. */
export interface KindStyle {
  icon: LucideIcon;
  tone: ChipTone;
  /** The solid colour of a small dot for the same tone. */
  dot: string;
}

export const REASON_STYLE = {
  BIRTHDAY: { icon: Cake, tone: 'pink', dot: 'bg-pink-500' },
  MILESTONE: { icon: Award, tone: 'pink', dot: 'bg-pink-500' },
  ANNIVERSARY: { icon: CalendarHeart, tone: 'pink', dot: 'bg-pink-500' },
  NOTE: { icon: StickyNote, tone: 'blue', dot: 'bg-sky-500' },
  PROMISE: { icon: Handshake, tone: 'amber', dot: 'bg-amber-500' },
  CALLBACK: { icon: Phone, tone: 'green', dot: 'bg-emerald-500' },
  CASE_FIXED: { icon: CircleCheck, tone: 'green', dot: 'bg-emerald-500' },
} as const satisfies Record<string, KindStyle>;

export type ReasonStyleKind = keyof typeof REASON_STYLE;

/** How a contact was made: a call is green, an email blue, a text violet, a visit neutral. */
export const CHANNEL_STYLE = {
  PHONE: { icon: Phone, tone: 'green' },
  EMAIL: { icon: Mail, tone: 'blue' },
  SMS: { icon: MessageSquare, tone: 'violet' },
  BRANCH: { icon: Store, tone: 'slate' },
} as const satisfies Record<string, { icon: LucideIcon; tone: ChipTone }>;
