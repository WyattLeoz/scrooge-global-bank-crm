import { useState, type ReactNode } from 'react';
import { AlertTriangle, Check, Copy, Inbox, RotateCw } from 'lucide-react';
import { describeError } from '@/lib/errors';
import { shortId } from '@/lib/format';
import { Button, iconSwap, iconSwapHidden } from './Button';

export function Monogram({ text, tone = 'slate' }: { text: string; tone?: 'slate' | 'amber' | 'dark' }) {
  const styles = {
    slate: 'bg-slate-100 text-slate-600 border-slate-200',
    amber: 'bg-slate-100 text-slate-600',
    dark: 'bg-brand text-white border-brand',
  };
  return (
    <span
      className={`inline-flex size-7 shrink-0 items-center justify-center rounded-md font-sans text-[11px] font-medium ${styles[tone]}`}
      aria-hidden
    >
      {text}
    </span>
  );
}

/** Shortened identifier with copy access to the full value. */
export function CopyId({ id, prefix = '', chip = true }: { id: string; prefix?: string; chip?: boolean }) {
  const [copied, setCopied] = useState(false);
  return (
    <button
      type="button"
      title={id}
      onClick={(e) => {
        e.stopPropagation();
        void navigator.clipboard?.writeText(id);
        setCopied(true);
        setTimeout(() => setCopied(false), 1200);
      }}
      className={`group inline-flex h-6 items-center gap-1 whitespace-nowrap rounded-md font-mono text-[11px] font-medium text-ink-secondary tnum hover:text-ink ${
        chip ? 'px-1' : ''
      }`}
      aria-label={`Copy full identifier ${id}`}
    >
      {shortId(id, prefix)}
      <span className="grid size-3 place-items-center *:col-start-1 *:row-start-1" aria-hidden>
        <Copy
          className={`size-3 ${iconSwap} ${copied ? iconSwapHidden : 'opacity-0 group-hover:opacity-100 group-focus-visible:opacity-100'}`}
        />
        <Check className={`size-3 text-emerald-600 ${iconSwap} ${copied ? '' : iconSwapHidden}`} />
      </span>
      <span className="sr-only" aria-live="polite">
        {copied ? 'Copied' : ''}
      </span>
    </button>
  );
}

export function ErrorPanel({ error, onRetry, className = '' }: { error: unknown; onRetry?: () => void; className?: string }) {
  const { title, message, correlationId } = describeError(error);
  return (
    <div role="alert" className={`rounded-md border border-rose-200 bg-rose-50 px-4 py-3 ${className}`}>
      <div className="flex items-start gap-3">
        <AlertTriangle className="mt-0.5 size-4 shrink-0 text-rose-600" aria-hidden />
        <div className="min-w-0 flex-1">
          <p className="text-[13px] font-semibold text-rose-700">{title}</p>
          <p className="mt-0.5 text-[13px] text-rose-700/90">{message}</p>
          {correlationId && (
            <p className="mt-1.5 flex items-center gap-1.5 text-[11px] text-rose-700/80">
              Reference <CopyId id={correlationId} chip={false} />
            </p>
          )}
        </div>
        {onRetry && (
          <Button size="sm" onClick={onRetry} icon={<RotateCw className="size-3" />}>
            Retry
          </Button>
        )}
      </div>
    </div>
  );
}

export function Notice({
  tone = 'slate',
  icon,
  children,
}: {
  tone?: 'slate' | 'amber' | 'emerald' | 'rose' | 'sky';
  icon?: ReactNode;
  children: ReactNode;
}) {
  const styles = {
    slate: 'border-line bg-slate-50 text-ink-secondary',
    amber: 'border-amber-200 bg-amber-50 text-amber-800',
    emerald: 'border-emerald-200 bg-emerald-50 text-emerald-800',
    rose: 'border-rose-200 bg-rose-50 text-rose-800',
    sky: 'border-sky-200 bg-sky-50 text-sky-800',
  };
  return (
    <div className={`flex items-start gap-2.5 rounded-md border px-4 py-3 text-[13px] ${styles[tone]}`}>
      {icon && <span className="mt-0.5 shrink-0">{icon}</span>}
      <div className="min-w-0">{children}</div>
    </div>
  );
}

export function EmptyState({ title, message, action }: { title: string; message: string; action?: ReactNode }) {
  return (
    <div className="flex flex-col items-center px-6 py-14 text-center">
      <span className="mb-3 inline-flex size-10 items-center justify-center rounded-md border border-line bg-slate-50 text-ink-muted">
        <Inbox className="size-5" aria-hidden />
      </span>
      <p className="text-sm font-semibold text-ink">{title}</p>
      <p className="mt-1 max-w-sm text-[13px] text-ink-secondary">{message}</p>
      {action && <div className="mt-4">{action}</div>}
    </div>
  );
}

export function PageSkeleton() {
  return (
    <div className="space-y-4" role="status" aria-busy="true" aria-label="Loading">
      <div className="h-6 w-48 animate-pulse rounded bg-slate-200/70" />
      <div className="h-4 w-72 animate-pulse rounded bg-slate-200/50" />
      <div className="grid gap-4 md:grid-cols-3">
        {[0, 1, 2].map((i) => (
          <div key={i} className="h-36 animate-pulse rounded-lg border border-line bg-white" />
        ))}
      </div>
    </div>
  );
}
