import { forwardRef, useId, useState, type InputHTMLAttributes, type ReactNode, type SelectHTMLAttributes } from 'react';
import { Eye, EyeOff } from 'lucide-react';
import { IconSwap } from './Button';

// 16px text on phones stops iOS Safari zooming into a focused field; the 13px UI size returns from sm up.
const control =
  'h-9 w-full rounded-md border bg-white px-3 text-base text-ink shadow-[0_1px_2px_rgb(0_0_0/0.04)] placeholder:text-slate-400 transition-shadow sm:text-[13px] ' +
  'focus:outline-none focus:ring-1 focus:ring-slate-900 disabled:bg-slate-50 disabled:text-ink-muted';

interface FieldShellProps {
  label: string;
  hint?: ReactNode;
  error?: string;
  children: (props: { id: string; describedBy?: string; invalid: boolean }) => ReactNode;
  className?: string;
}

export function FieldShell({ label, hint, error, children, className = '' }: FieldShellProps) {
  const id = useId();
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  const describedBy = [hint ? hintId : null, error ? errorId : null].filter(Boolean).join(' ') || undefined;
  return (
    <div className={className}>
      <label htmlFor={id} className="mb-1.5 block text-xs font-medium text-ink-secondary">
        {label}
      </label>
      {children({ id, describedBy, invalid: Boolean(error) })}
      {hint && !error && (
        <p id={hintId} className="mt-1 text-[11px] text-ink-legal">
          {hint}
        </p>
      )}
      {error && (
        <p id={errorId} className="mt-1 animate-[fade-in_150ms_var(--ease-out)] text-[11px] font-medium text-rose-600">
          {error}
        </p>
      )}
    </div>
  );
}

interface TextFieldProps extends InputHTMLAttributes<HTMLInputElement> {
  label: string;
  hint?: ReactNode;
  error?: string;
  mono?: boolean;
  /** Offers a show/hide control for a password field, so a typo can be seen before it is submitted. */
  reveal?: boolean;
}

export const TextField = forwardRef<HTMLInputElement, TextFieldProps>(function TextField(
  { label, hint, error, mono, reveal = false, className = '', type, ...rest },
  ref,
) {
  const [revealed, setRevealed] = useState(false);
  const secret = reveal && type === 'password';
  return (
    <FieldShell label={label} hint={hint} error={error} className={className}>
      {({ id, describedBy, invalid }) => {
        const field = (
          <input
            ref={ref}
            id={id}
            type={secret && revealed ? 'text' : type}
            aria-describedby={describedBy}
            aria-invalid={invalid || undefined}
            className={`${control} ${invalid ? 'border-rose-300' : 'border-line'} ${mono ? 'font-mono tnum' : ''} ${secret ? 'pr-10' : ''}`}
            {...rest}
          />
        );
        if (!secret) return field;
        return (
          <div className="relative">
            {field}
            <button
              type="button"
              aria-pressed={revealed}
              aria-label={revealed ? `Hide ${label}` : `Show ${label}`}
              onClick={() => setRevealed((shown) => !shown)}
              className="absolute top-1/2 right-1 inline-flex size-7 -translate-y-1/2 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink transition-colors"
            >
              <IconSwap swapped={revealed} from={Eye} to={EyeOff} className="size-3.5" />
            </button>
          </div>
        );
      }}
    </FieldShell>
  );
});

interface TextAreaFieldProps extends InputHTMLAttributes<HTMLTextAreaElement> {
  label: string;
  hint?: ReactNode;
  error?: string;
  mono?: boolean;
}

export const TextAreaField = forwardRef<HTMLTextAreaElement, TextAreaFieldProps>(function TextAreaField(
  { label, hint, error, mono, className = '', ...rest },
  ref,
) {
  return (
    <FieldShell label={label} hint={hint} error={error} className={className}>
      {({ id, describedBy, invalid }) => (
        <textarea
          ref={ref}
          id={id}
          aria-describedby={describedBy}
          aria-invalid={invalid || undefined}
          className={`${control} h-auto min-h-24 py-2 ${invalid ? 'border-rose-300' : 'border-line'} ${mono ? 'font-mono' : ''}`}
          {...rest}
        />
      )}
    </FieldShell>
  );
});

interface SelectFieldProps extends SelectHTMLAttributes<HTMLSelectElement> {
  label: string;
  hint?: ReactNode;
  error?: string;
  options: Array<{ value: string; label: string }>;
  placeholder?: string;
}

export const SelectField = forwardRef<HTMLSelectElement, SelectFieldProps>(function SelectField(
  { label, hint, error, options, placeholder, className = '', ...rest },
  ref,
) {
  return (
    <FieldShell label={label} hint={hint} error={error} className={className}>
      {({ id, describedBy, invalid }) => (
        <select
          ref={ref}
          id={id}
          aria-describedby={describedBy}
          aria-invalid={invalid || undefined}
          className={`${control} ${invalid ? 'border-rose-300' : 'border-line'}`}
          {...rest}
        >
          {placeholder && (
            <option value="" disabled>
              {placeholder}
            </option>
          )}
          {options.map((o) => (
            <option key={o.value} value={o.value}>
              {o.label}
            </option>
          ))}
        </select>
      )}
    </FieldShell>
  );
});

export function SearchInput({
  value,
  onChange,
  placeholder,
  label,
}: {
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
  label: string;
}) {
  return (
    <div className="relative w-full max-w-sm">
      <svg
        className="pointer-events-none absolute top-1/2 left-3 size-3.5 -translate-y-1/2 text-ink-muted"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
        aria-hidden
      >
        <circle cx="11" cy="11" r="7" />
        <path d="m20 20-3.5-3.5" />
      </svg>
      <input
        type="search"
        aria-label={label}
        value={value}
        maxLength={100}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder}
        className="h-10 w-full rounded-md border border-line bg-white pr-3 pl-9 text-base text-ink placeholder:text-slate-400 focus:ring-1 focus:ring-slate-900 focus:outline-none sm:text-xs"
      />
    </div>
  );
}
