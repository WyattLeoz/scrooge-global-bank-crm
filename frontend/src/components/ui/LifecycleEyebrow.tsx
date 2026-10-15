import type { HTMLAttributes } from 'react';
import clsx from 'clsx';

export function Eyebrow({ className, ...props }: HTMLAttributes<HTMLSpanElement>) {
  return <span className={clsx('text-xs font-medium text-ink-muted', className)} {...props} />;
}
