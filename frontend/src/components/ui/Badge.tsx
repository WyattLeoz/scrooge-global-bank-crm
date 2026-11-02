import type { ReactNode } from 'react';
import type { AuditOutcome, ClientLifecycle, ImportRunStatus, UserStatus, VerificationStatus } from '@/api/types';

export type Tone = 'emerald' | 'amber' | 'rose' | 'slate' | 'sky';
export type BadgeTone = Tone | 'closed';

// Attio-style tags: a soft tint with darker text of the same hue, square corners, no dot.
const tones: Record<Tone, { pill: string; dot: string }> = {
  emerald: { pill: 'bg-emerald-50 text-emerald-700', dot: 'bg-emerald-500' },
  amber: { pill: 'bg-amber-50 text-amber-800', dot: 'bg-amber-500' },
  rose: { pill: 'bg-rose-50 text-rose-700', dot: 'bg-rose-500' },
  slate: { pill: 'bg-slate-100 text-slate-700', dot: 'bg-slate-400' },
  sky: { pill: 'bg-sky-50 text-sky-700', dot: 'bg-sky-500' },
};

interface PillProps {
  tone: Tone;
  children: ReactNode;
  mono?: boolean;
  dot?: boolean;
}

/** Status pill: tone is reinforced by text, never communicated by colour alone. */
export function Pill({ tone, children, mono = false, dot = false }: PillProps) {
  return (
    <span
      className={`inline-flex h-[22px] shrink-0 items-center gap-1.5 whitespace-nowrap rounded-md px-1.5 text-xs font-medium ${
        mono ? 'font-mono' : ''
      } ${tones[tone].pill}`}
    >
      {dot && <span className={`size-1.5 rounded-full ${tones[tone].dot}`} aria-hidden />}
      {children}
    </span>
  );
}

/** Quiet inline status: dot plus plain text, used for secondary state columns. */
export function DotStatus({ tone, children }: { tone: Tone; children: ReactNode }) {
  return (
    <span className="inline-flex items-center gap-1.5 whitespace-nowrap text-[13px] text-ink-secondary">
      <span className={`size-1.5 rounded-full ${tones[tone].dot}`} aria-hidden />
      {children}
    </span>
  );
}

/** Monospace chip for identifiers, service boundaries and branch codes. */
export function Chip({ children, title }: { children: ReactNode; title?: string }) {
  return (
    <span
      title={title}
      className="inline-flex h-6 items-center whitespace-nowrap rounded px-1 font-mono text-[11px] font-medium text-ink-secondary tnum"
    >
      {children}
    </span>
  );
}

export function VerificationPill({ status }: { status: VerificationStatus }) {
  if (status === 'APPROVED') return <Pill tone="emerald">Approved</Pill>;
  if (status === 'REJECTED') return <Pill tone="rose">Rejected</Pill>;
  if (status === 'PENDING_SUBMISSION') return <Pill tone="slate">Link sent</Pill>;
  if (status === 'PROCESSING') return <Pill tone="sky">Processing</Pill>;
  if (status === 'MANUAL_REVIEW_REQUIRED') return <Pill tone="amber">Manual review</Pill>;
  return <Pill tone="amber">Unverified</Pill>;
}

export function LifecycleStatus({ lifecycle }: { lifecycle: ClientLifecycle }) {
  const tone: Tone = lifecycle === 'ACTIVE' ? 'emerald' : lifecycle === 'DELETED' ? 'rose' : 'slate';
  return <DotStatus tone={tone}>{statusLabel(lifecycle)}</DotStatus>;
}

/** A service's status code in sentence case, for showing as it is: PROCESSED reads Processed, NOT_FOUND Not found. */
export function statusLabel(code: string) {
  return code.charAt(0) + code.slice(1).toLowerCase().replaceAll('_', ' ');
}

export function UserStatusPill({ status }: { status: UserStatus }) {
  const tone: Record<UserStatus, Tone> = { ACTIVE: 'emerald', PENDING: 'amber', DISABLED: 'slate', DELETED: 'rose' };
  const label: Record<UserStatus, string> = { ACTIVE: 'Active', PENDING: 'Pending', DISABLED: 'Disabled', DELETED: 'Deleted' };
  return <Pill tone={tone[status]}>{label[status]}</Pill>;
}

export function OutcomePill({ outcome }: { outcome: AuditOutcome | string }) {
  const success = outcome === 'SUCCEEDED' || outcome === 'SUCCESS';
  const tone: Tone = success ? 'emerald' : outcome === 'DENIED' ? 'rose' : 'amber';
  return <Pill tone={tone}>{success ? 'Success' : statusLabel(outcome)}</Pill>;
}

/** Shared status→tone mapping so transaction and import status render consistently. */
export function transactionStatusTone(status: string): Tone {
  return status === 'COMPLETED' ? 'emerald' : status === 'PENDING' ? 'amber' : 'rose';
}

export function importRunStatusTone(status: string): Tone {
  if (status === 'RUNNING') return 'sky';
  // A file the bank sent again: nothing went wrong, so it isn't red.
  if (status === 'SKIPPED') return 'slate';
  return status === 'SUCCEEDED' ? 'emerald' : status === 'PARTIALLY_SUCCESSFUL' ? 'amber' : 'rose';
}

export function ImportRunStatusPill({ status }: { status: ImportRunStatus }) {
  return <Pill tone={importRunStatusTone(status)}>{statusLabel(status)}</Pill>;
}

const badgeTones: Record<BadgeTone, string> = {
  emerald: 'bg-emerald-50 text-emerald-700',
  amber: 'bg-amber-50 text-amber-800',
  rose: 'bg-rose-50 text-rose-700',
  slate: 'bg-slate-100 text-slate-700',
  sky: 'bg-sky-50 text-sky-700',
  closed: 'bg-slate-100 text-slate-500',
};

/** Compact case workflow badge retained alongside the CRM's status pills. */
export function Badge({ tone, children, dot = false }: { tone: BadgeTone; children: ReactNode; dot?: boolean }) {
  return (
    <span
      className={`inline-flex h-[22px] shrink-0 items-center gap-1.5 whitespace-nowrap rounded-md px-1.5 text-xs font-medium ${badgeTones[tone]}`}
    >
      {dot && <span className={`size-1.5 rounded-full ${tone === 'closed' ? 'bg-slate-400' : tones[tone].dot}`} aria-hidden />}
      {children}
    </span>
  );
}
