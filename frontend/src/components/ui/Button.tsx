import { forwardRef, type ButtonHTMLAttributes, type ReactNode } from 'react';
import { Link, type LinkProps } from 'react-router-dom';
import { Loader2 } from 'lucide-react';

type Variant = 'primary' | 'secondary' | 'danger' | 'warning' | 'ghost';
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
  warning: `border border-line bg-white text-ink hover:bg-slate-50 ${raised}`,
  ghost: 'text-ink-secondary hover:bg-slate-100 hover:text-ink',
};

const sizes: Record<Size, string> = {
  md: 'h-8 px-3',
  sm: 'h-7 px-2 text-xs',
  icon: 'h-8 w-8',
};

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
      {loading ? <Loader2 className="size-3.5 animate-spin" aria-hidden /> : icon}
      {children}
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
