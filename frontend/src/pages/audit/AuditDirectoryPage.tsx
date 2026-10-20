import { useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { ArrowRight } from 'lucide-react';
import { userManagement, type AuditEventResponse } from '@/api/user-management';
import { TopBar } from '@/components/layout/TopBarSlot';
import { OutcomePill } from '@/components/ui/Badge';
import { ButtonLink } from '@/components/ui/Button';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { CopyId, EmptyState, ErrorPanel, Notice } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDateTime } from '@/lib/format';

const PAGE_SIZE = 20;

function totalPages(totalItems: number, size: number): number {
  return Math.max(1, Math.ceil(totalItems / size));
}

function subject(event: AuditEventResponse): string {
  if (event.clientId) return 'Client';
  if (event.accountId) return 'Account';
  if (event.userId) return 'Staff user';
  return '—';
}

export function AuditDirectoryPage() {
  const [page, setPage] = useState(0);
  const audit = useQuery({
    queryKey: ['audit', 'list', page],
    queryFn: () => userManagement.audit.list(page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  const columns: Column<AuditEventResponse>[] = [
    {
      key: 'time',
      header: 'Timestamp (SGT)',
      hideOnCard: true,
      cell: (e) => <span className="font-mono text-xs text-ink-muted tnum">{formatDateTime(e.occurredAt)}</span>,
    },
    { key: 'action', header: 'Action', cell: (e) => <span className="font-mono text-xs font-semibold text-ink">{e.action}</span> },
    { key: 'source', header: 'Source', cell: (e) => <span className="font-mono text-[11px]">{e.sourceService}</span> },
    { key: 'outcome', header: 'Outcome', cell: (e) => <OutcomePill outcome={e.outcome} /> },
    { key: 'actor', header: 'Actor', cell: (e) => <CopyId id={e.actorId} prefix="usr_" /> },
    { key: 'subject', header: 'Subject', cell: subject },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      hideOnCard: true,
      cell: (e) => (
        <ButtonLink to={`/app/audit/${e.eventId}`} size="sm">
          Detail <ArrowRight className="size-3" aria-hidden />
        </ButtonLink>
      ),
    },
  ];

  const data = audit.data;
  return (
    <>
      <TopBar crumbs={[{ label: 'Audit log', to: '/app/audit' }, { label: 'Directory' }]} />

      <div className="mb-4">
        <Notice tone="slate">
          Sanitized, read-only record of staff and client actions. Events carry references and outcomes only — no payloads, secrets or
          personal data.
        </Notice>
      </div>

      {audit.isError ? (
        <ErrorPanel error={audit.error} onRetry={() => void audit.refetch()} />
      ) : (
        <DataTable
          caption="Audit events"
          columns={columns}
          rows={data?.items ?? []}
          rowKey={(e) => e.eventId}
          loading={audit.isPending}
          cardTitle={(e) => <span className="font-mono text-xs text-ink-muted">{formatDateTime(e.occurredAt)}</span>}
          cardAction={(e) => (
            <ButtonLink to={`/app/audit/${e.eventId}`} size="sm">
              Detail
            </ButtonLink>
          )}
          empty={<EmptyState title="No audit events" message="Audited actions will appear here as they are recorded." />}
          footer={
            data && data.totalItems > 0 ? (
              <Pagination
                noun="events"
                page={data.page}
                size={data.size}
                totalPages={totalPages(data.totalItems, data.size)}
                totalItems={data.totalItems}
                onPage={setPage}
              />
            ) : null
          }
        />
      )}
    </>
  );
}
