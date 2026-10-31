import type { ReactNode } from 'react';
import type { UseQueryResult } from '@tanstack/react-query';
import { Link, useLocation } from 'react-router-dom';
import { ApiError, API_MODE } from '@/api/http';
import type { PageMetadata, Priority } from '@/api/outreachTypes';
import { label, accents, formatScore } from '@/lib/outreachLabels';
import { outreachError } from '@/lib/outreachErrors';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Card, PageHeader } from '@/components/ui/Card';
import { Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Pagination } from '@/components/ui/Pagination';
import { PageSkeleton } from '@/components/ui/misc';
export function Status({ value }: { value?: string | null }) {
  return (
    <Pill tone={accents[value ?? ''] ?? 'slate'} mono={false}>
      {label(value)}
    </Pill>
  );
}
export function PriorityCell({ priority }: { priority?: Priority | null }) {
  return priority ? (
    <details>
      <summary className="cursor-pointer whitespace-nowrap rounded-sm text-xs">
        <span className="mr-2 font-mono tnum">{formatScore(priority.score)}</span>
        <Status value={priority.tier} />
      </summary>
      <ul className="mt-3 min-w-40 space-y-2 text-xs text-ink-secondary">
        {priority.reasons.map((r, index) => (
          <li key={`${r.code}-${index}`}>
            <span className="font-mono">
              {r.points >= 0 ? '↑ +' : '↓ '}
              {r.points}
            </span>{' '}
            {r.text}
          </li>
        ))}
      </ul>
    </details>
  ) : (
    <span>—</span>
  );
}
export function OutreachError({ error, retry }: { error: unknown; retry?: () => void }) {
  return (
    <div role="alert" className="space-y-2 rounded-xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-700">
      <p>{outreachError(error)}</p>
      {error instanceof ApiError && (
        <>
          {error.violations.map((v) => (
            <p key={v.code}>{v.message}</p>
          ))}
          <p className="font-mono text-xs">Ref: {error.correlationId ?? '—'}</p>
        </>
      )}
      <div className="flex flex-wrap items-center gap-3">
        {retry && <Button onClick={retry}>Retry</Button>}
        <Link to="/app" className="underline">
          Back to overview
        </Link>
      </div>
    </div>
  );
}
export function QueryView<T>({ query, children }: { query: UseQueryResult<T, Error>; children: (data: T) => ReactNode }) {
  if (query.isPending) return <PageSkeleton />;
  if (query.isError) return <OutreachError error={query.error} retry={() => void query.refetch()} />;
  return <>{children(query.data)}</>;
}
export function Frame({
  title,
  description,
  actions,
  children,
}: {
  title: string;
  description?: string;
  actions?: ReactNode;
  children: ReactNode;
}) {
  const { pathname } = useLocation();
  const admin = pathname.includes('/admin/');
  const home = admin ? '/app/outreach/admin/campaigns' : '/app/outreach';
  const campaignList = admin ? '/app/outreach/admin/campaigns' : '/app/outreach/campaigns';
  // Agents reach a campaign from Outreach Today, so only admins have a campaign list to go back to.
  const nestedCampaign = admin && pathname.includes('/campaigns/') && pathname !== campaignList;
  return (
    <div className="outreach min-w-0 space-y-6">
      <TopBar
        crumbs={[{ label: 'Outreach', to: home }, ...(nestedCampaign ? [{ label: 'Campaigns', to: campaignList }] : []), { label: title }]}
      />
      <PageHeader
        title={title}
        description={description}
        actions={actions}
        badges={
          API_MODE === 'mock' ? (
            <span className="rounded border border-line bg-subtle px-2 py-0.5 text-[11px] font-normal text-ink-legal">
              {import.meta.env.VITE_WORKFLOW_LOCAL_DEMO && pathname.endsWith('/workflows')
                ? 'Local workflow backend'
                : 'Mock data · in-browser'}
            </span>
          ) : undefined
        }
      />
      {children}
    </div>
  );
}
export function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <Card className="min-w-0 space-y-4 p-5">
      <h2 className="text-sm font-semibold text-ink">{title}</h2>
      {children}
    </Card>
  );
}
export function Metrics({ values }: { values: Record<string, ReactNode> }) {
  return (
    <div className="grid grid-cols-2 gap-x-6 gap-y-4 border-y border-line py-5 lg:grid-cols-4">
      {Object.entries(values).map(([key, value]) => (
        <div key={key} className="min-w-0">
          <p className="text-xs font-medium text-ink-secondary">{key}</p>
          <p className="mt-2 font-mono text-2xl font-medium tracking-tight text-ink tnum">{value ?? '—'}</p>
        </div>
      ))}
    </div>
  );
}
export function Pager({ page, onPage }: { page: PageMetadata; onPage: (n: number) => void }) {
  return (
    <Pagination
      page={page.page}
      size={page.size}
      totalItems={page.totalElements}
      totalPages={page.totalPages}
      onPage={onPage}
      noun="results"
    />
  );
}
