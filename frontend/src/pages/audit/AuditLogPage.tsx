import { Link, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Download, Lock } from 'lucide-react';
import type { AuditEvent } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { TopBar } from '@/components/layout/TopBarSlot';
import { OutcomePill, Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { CopyId, EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDateTime } from '@/lib/format';
import { Actor, ServiceChip, targetOf, useActorDirectory } from './shared';

const PAGE_SIZE = 20;

function exportCsv(rows: AuditEvent[]) {
  const header = [
    'eventId',
    'occurredAt',
    'sourceService',
    'action',
    'outcome',
    'reasonCode',
    'actorId',
    'userId',
    'clientId',
    'accountId',
    'correlationId',
  ];
  const lines = rows.map((e) => header.map((k) => `"${String(e[k as keyof AuditEvent] ?? '')}"`).join(','));
  const url = URL.createObjectURL(new Blob([[header.join(','), ...lines].join('\n')], { type: 'text/csv' }));
  Object.assign(document.createElement('a'), { href: url, download: `audit-events-${new Date().toISOString().slice(0, 10)}.csv` }).click();
  URL.revokeObjectURL(url);
}

export function AuditLogPage() {
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page') ?? 0);
  const lookup = useActorDirectory();
  const list = useQuery({
    queryKey: ['audit', page],
    queryFn: () => userManagement.listAuditEvents(page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  const columns: Column<AuditEvent>[] = [
    {
      key: 'time',
      header: 'Timestamp (SGT)',
      hideOnCard: true,
      cell: (e) => (
        <Link
          to={`/app/audit/${e.eventId}`}
          className="font-mono text-xs whitespace-nowrap text-ink-muted tnum hover:text-ink hover:underline"
        >
          {formatDateTime(e.occurredAt)}
        </Link>
      ),
    },
    { key: 'service', header: 'Service Boundary', cell: (e) => <ServiceChip service={e.sourceService} /> },
    {
      key: 'action',
      header: 'Action',
      cell: (e) => <span className="font-mono text-xs font-semibold whitespace-nowrap text-ink">{e.action}</span>,
    },
    { key: 'outcome', header: 'Outcome', cell: (e) => <OutcomePill outcome={e.outcome} /> },
    { key: 'actor', header: 'Actor / Operator', cell: (e) => <Actor actorId={e.actorId} lookup={lookup} /> },
    {
      key: 'target',
      header: 'Target Resource',
      cell: (e) => {
        const t = targetOf(e);
        return t ? <CopyId id={t.id} prefix={t.prefix} chip={false} /> : <span className="text-ink-muted">—</span>;
      },
    },
    { key: 'correlation', header: 'Correlation', hideBelow: 'xl', cell: (e) => <CopyId id={e.correlationId} chip={false} /> },
  ];

  const data = list.data;
  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Compliance' },
          {
            label: (
              <span className="flex items-center gap-2">
                Immutable Audit Log
                <span className="hidden items-center gap-1 rounded-md border border-line bg-slate-50 px-2 py-0.5 font-mono text-[11px] text-ink-secondary sm:inline-flex">
                  <Lock className="size-3" aria-hidden /> Append-only
                </span>
              </span>
            ),
          },
        ]}
        actions={
          <Button icon={<Download className="size-3.5" />} onClick={() => data && exportCsv(data.items)} disabled={!data?.items.length}>
            Export Page
          </Button>
        }
      />
      <PageHeader
        title="Audit Event Directory"
        description="Sanitized, write-once events from User, Client and Account Management. Payloads, tokens and session identifiers are never shown."
        actions={
          <Pill tone="slate" mono>
            Newest first · pagination only
          </Pill>
        }
      />

      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="Audit events"
          columns={columns}
          rows={data?.items ?? []}
          rowKey={(e) => e.eventId}
          loading={list.isPending}
          cardTitle={(e) => (
            <Link to={`/app/audit/${e.eventId}`} className="font-mono text-xs font-semibold text-ink">
              {e.action}
            </Link>
          )}
          cardAction={(e) => <span className="font-mono text-[11px] text-ink-muted">{formatDateTime(e.occurredAt)}</span>}
          empty={<EmptyState title="No audit events" message="Events appear here once services record activity." />}
          footer={
            data && data.totalItems > 0 ? (
              <Pagination
                noun="entries"
                page={data.page}
                size={data.size}
                totalItems={data.totalItems}
                totalPages={Math.ceil(data.totalItems / data.size)}
                // The audit store reports a lower bound (items seen plus one if more exist);
                // it is exact only once this page reaches the end.
                exactTotal={data.totalItems <= (data.page + 1) * data.size}
                onPage={(p) => setParams(p ? { page: String(p) } : {}, { replace: true })}
              />
            ) : null
          }
        />
      )}
    </>
  );
}
