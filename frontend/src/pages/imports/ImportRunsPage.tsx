import { Link, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { clientManagement } from '@/api/clientManagement';
import type { ImportRun } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, ImportRunStatusPill } from '@/components/ui/Badge';
import { PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDateTime, formatDuration } from '@/lib/format';

const PAGE_SIZE = 20;

const count = (n: number) => <span className="font-mono text-xs tnum">{n.toLocaleString('en-SG')}</span>;

export function ImportRunsPage() {
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page') ?? 0);
  const list = useQuery({
    queryKey: ['import-runs', page],
    queryFn: () => clientManagement.importRuns(page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  const columns: Column<ImportRun>[] = [
    {
      key: 'started',
      header: 'Started (SGT)',
      hideOnCard: true,
      cell: (r) => (
        <Link
          to={`/app/import-runs/${r.runId}`}
          className="font-mono text-xs whitespace-nowrap text-ink-muted tnum hover:text-ink hover:underline transition-colors"
        >
          {formatDateTime(r.startedAt)}
        </Link>
      ),
    },
    {
      key: 'duration',
      header: 'Duration',
      align: 'right',
      cell: (r) => <span className="font-mono text-xs whitespace-nowrap tnum">{formatDuration(r.startedAt, r.completedAt)}</span>,
    },
    { key: 'status', header: 'Status', hideOnCard: true, cell: (r) => <ImportRunStatusPill status={r.status} /> },
    { key: 'processed', header: 'Processed', align: 'right', cell: (r) => count(r.processedCount) },
    { key: 'accepted', header: 'Accepted', align: 'right', cell: (r) => count(r.acceptedCount) },
    { key: 'rejected', header: 'Rejected', align: 'right', cell: (r) => count(r.rejectedCount) },
    {
      key: 'failure',
      header: 'Failure',
      cell: (r) =>
        r.failure ? (
          <span className="font-mono text-xs whitespace-nowrap text-ink">{r.failure.category}</span>
        ) : (
          <span className="text-ink-muted">—</span>
        ),
    },
    { key: 'source', header: 'Source', hideBelow: 'xl', cell: (r) => <Chip>{r.sourceSystem}</Chip> },
  ];

  const data = list.data;
  return (
    <>
      <TopBar crumbs={[{ label: 'Import runs' }]} />
      <PageHeader
        title="Import runs"
        description="Transactions come from the core banking system every few minutes. Runs are kept for 30 days."
      />

      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="Transaction import runs"
          columns={columns}
          rows={data?.items ?? []}
          rowKey={(r) => r.runId}
          loading={list.isPending}
          cardTitle={(r) => (
            <Link to={`/app/import-runs/${r.runId}`} className="font-mono text-xs font-semibold text-ink tnum">
              {formatDateTime(r.startedAt)}
            </Link>
          )}
          cardAction={(r) => <ImportRunStatusPill status={r.status} />}
          empty={<EmptyState title="No import runs" message="Runs appear here once the scheduled import starts." />}
          footer={
            data && data.page.totalElements > 0 ? (
              <Pagination
                noun="runs"
                page={data.page.page}
                size={data.page.size}
                totalPages={data.page.totalPages}
                totalItems={data.page.totalElements}
                onPage={(p) => setParams(p ? { page: String(p) } : {}, { replace: true })}
              />
            ) : null
          }
        />
      )}
    </>
  );
}
