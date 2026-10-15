import type { HTMLAttributes } from 'react';
import clsx from 'clsx';

export type BadgeTone = 'emerald' | 'amber' | 'rose' | 'slate' | 'closed';

interface BadgeProps extends HTMLAttributes<HTMLSpanElement> {
  tone: BadgeTone;
  dot?: boolean;
}

const toneClasses: Record<BadgeTone, { bg: string; text: string; border: string; dot: string }> = {
  emerald: { bg: 'bg-[#ECFDF5]', text: 'text-[#047857]', border: 'border-[#A7F3D0]', dot: 'bg-[#10B981]' },
  amber: { bg: 'bg-[#FFFBEB]', text: 'text-[#B45309]', border: 'border-[#FDE68A]', dot: 'bg-[#F59E0B]' },
  rose: { bg: 'bg-[#FFF1F2]', text: 'text-[#E11D48]', border: 'border-[#FECDD3]', dot: 'bg-[#E11D48]' },
  slate: { bg: 'bg-slate-100', text: 'text-slate-600', border: 'border-slate-200', dot: 'bg-slate-400' },
  closed: { bg: 'bg-slate-100', text: 'text-slate-900', border: 'border-slate-200', dot: 'bg-slate-900' },
};

export function Badge({ tone, dot = true, className, children, ...props }: BadgeProps) {
  const t = toneClasses[tone];
  return (
    <span
      className={clsx(
        'inline-flex items-center gap-1.5 h-6 px-2 rounded-md text-xs font-medium whitespace-nowrap',
        t.bg,
        t.text,
        t.border,
        className,
      )}
      {...props}
    >
      {dot && tone !== 'closed' && <span className={clsx('w-1.5 h-1.5 rounded-full shrink-0', t.dot)} />}
      {children}
    </span>
  );
}
