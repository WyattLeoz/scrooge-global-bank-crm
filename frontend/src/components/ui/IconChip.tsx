import type { LucideIcon } from 'lucide-react';

export type ChipTone = 'pink' | 'amber' | 'blue' | 'red' | 'orange' | 'green' | 'violet' | 'slate';

// A soft tint with a darker icon of the same hue, so the icon is readable on its own circle (700-800 on 100).
const TONES: Record<ChipTone, string> = {
  pink: 'bg-pink-100 text-pink-700',
  amber: 'bg-amber-100 text-amber-800',
  blue: 'bg-sky-100 text-sky-700',
  red: 'bg-rose-100 text-rose-700',
  orange: 'bg-orange-100 text-orange-700',
  green: 'bg-emerald-100 text-emerald-700',
  violet: 'bg-violet-100 text-violet-700',
  slate: 'bg-slate-100 text-slate-600',
};

const SIZES = { sm: ['size-5', 'size-3'], md: ['size-7', 'size-3.5'] } as const;

/**
 * A line icon on a soft coloured circle. The colour says what kind of thing it is, the same everywhere, and is never the
 * only signal: the label sits beside it, so the icon is decorative.
 */
export function IconChip({ icon: Icon, tone, size = 'md' }: { icon: LucideIcon; tone: ChipTone; size?: keyof typeof SIZES }) {
  const [box, glyph] = SIZES[size];
  return (
    <span aria-hidden className={`inline-flex ${box} shrink-0 items-center justify-center rounded-full ${TONES[tone]}`}>
      <Icon className={glyph} />
    </span>
  );
}
