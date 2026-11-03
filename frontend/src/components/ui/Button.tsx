import { forwardRef, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { Link, type LinkProps } from 'react-router-dom';
import { Loader2, type LucideIcon } from 'lucide-react';

type Variant = 'primary' | 'secondary' | 'danger' | 'dangerSolid' | 'warning' | 'ghost';
type Size = 'md' | 'sm' | 'icon';

const base =
  'shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-md text-[13px] font-medium ' +
  'transition-[color,background-color,border-color,box-shadow,scale] duration-150 ease-out ' +
  'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-900 disabled:cursor-not-allowed disabled:opacity-50 ' +
  'active:scale-[0.97]';

const raised = 'shadow-[0_1px_2px_rgb(0_0_0/0.05)]';

const variants: Record<Variant, string> = {
  primary: 'bg-brand text-white hover:bg-brand-hover',
  secondary: `border border-line bg-white text-ink hover:bg-slate-50 ${raised}`,
  danger: `border border-rose-200 bg-white text-rose-600 hover:bg-rose-50 ${raised}`,
  /** The confirming button of a destructive dialog: solid, so its label reads on any background. */
  dangerSolid: 'border border-rose-600 bg-rose-600 text-white hover:bg-rose-700',
  warning: `border border-line bg-white text-ink hover:bg-slate-50 ${raised}`,
  ghost: 'text-ink-secondary hover:bg-slate-100 hover:text-ink',
};

const sizes: Record<Size, string> = {
  md: 'h-8 px-3',
  sm: 'h-7 px-2 text-xs',
  icon: 'h-8 w-8',
};

/** A trailing arrow in a button or link marked `group/arrow` nudges 2px toward where it leads while hovered. */
export const arrowNudge = 'transition-[translate] duration-150 ease-out group-hover/arrow:translate-x-0.5';

/**
 * Two icons that swap in place, such as copy and copied, both stay mounted in one grid cell and cross-fade, so the swap
 * back animates too. Every icon takes `iconSwap`; the one not shown also takes `iconSwapHidden`.
 */
export const iconSwap = 'transition-[opacity,scale,filter] duration-300 ease-[cubic-bezier(0.25,0.1,0,1)]';
export const iconSwapHidden = 'scale-30 opacity-0 blur-[3px]';

/** Shows `from`, or `to` once `swapped`, cross-fading between the two in one place. */
export function IconSwap({
  swapped,
  from: From,
  to: To,
  className,
}: {
  swapped: boolean;
  from: LucideIcon;
  to: LucideIcon;
  className: string;
}) {
  return (
    <span className="inline-grid shrink-0 place-items-center *:col-start-1 *:row-start-1" aria-hidden>
      <From className={`${className} ${iconSwap} ${swapped ? iconSwapHidden : ''}`} />
      <To className={`${className} ${iconSwap} ${swapped ? '' : iconSwapHidden}`} />
    </span>
  );
}

export function buttonClass(variant: Variant = 'secondary', size: Size = 'md', extra = '') {
  const display = /(^|\s)hidden(\s|$)/.test(extra) ? '' : 'inline-flex';
  return `${display} ${base} ${variants[variant]} ${sizes[size]} ${extra}`;
}

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: Variant;
  size?: Size;
  loading?: boolean;
  icon?: ReactNode;
}

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'secondary', size = 'md', loading, icon, children, className = '', disabled, type = 'button', ...rest },
  ref,
) {
  return (
    <button
      ref={ref}
      type={type}
      className={buttonClass(variant, size, className)}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      {...rest}
    >
      {loading && !icon ? (
        // With no icon to stand in for, the spinner sits over the label, which keeps its width (and its accessible name)
        // so nothing beside the button moves while it works.
        <span className="grid place-items-center *:col-start-1 *:row-start-1">
          <span className="opacity-0">{children}</span>
          <Loader2 className="size-3.5 animate-spin" aria-hidden />
        </span>
      ) : (
        <>
          {loading ? <Loader2 className="size-3.5 animate-spin" aria-hidden /> : icon}
          {children}
        </>
      )}
    </button>
  );
});

interface ButtonLinkProps extends LinkProps {
  variant?: Variant;
  size?: Size;
  icon?: ReactNode;
}

export function ButtonLink({ variant = 'secondary', size = 'md', icon, children, className = '', ...rest }: ButtonLinkProps) {
  return (
    <Link className={buttonClass(variant, size, className)} {...rest}>
      {icon}
      {children}
    </Link>
  );
}
