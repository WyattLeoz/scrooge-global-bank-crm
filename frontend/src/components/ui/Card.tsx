import type { ReactNode } from 'react';

export function Card({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <section className={`rounded-lg border border-line bg-white ${className}`}>{children}</section>;
}

export function MetricCard({ eyebrow, icon, children }: { eyebrow: string; icon?: ReactNode; children: ReactNode }) {
  return (
    <section className="min-w-0 px-5 py-1">
      <div className="mb-3 flex items-center justify-between">
        <h2 className="eyebrow">{eyebrow}</h2>
        <span className="text-ink-muted" aria-hidden>
          {icon}
        </span>
      </div>
      {children}
    </section>
  );
}

/** Label/value row used inside metric cards and detail panels. */
export function DataRow({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex items-center justify-between gap-4 py-1.5 text-[13px]">
      <dt className="shrink-0 text-ink-secondary">{label}</dt>
      <dd className="min-w-0 truncate text-right font-medium text-ink">{children}</dd>
    </div>
  );
}

export function PageHeader({
  title,
  description,
  badges,
  actions,
}: {
  title: ReactNode;
  description?: ReactNode;
  badges?: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <div className="mb-7 flex flex-wrap items-start justify-between gap-4">
      <div className="min-w-0">
        <div className="flex flex-wrap items-center gap-2">
          <h1 className="text-2xl font-semibold tracking-[-0.035em] text-ink">{title}</h1>
          {badges}
        </div>
        {description && <div className="mt-1 text-sm text-ink-secondary">{description}</div>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}
