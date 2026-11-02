import { Link, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { clientManagement } from '@/api/clientManagement';
import type { ImportRun } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { ImportRunStatusPill } from '@/components/ui/Badge';
import { PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatBytes, formatDateTime, formatDuration } from '@/lib/format';
import { NO_FILE } from './importRunText';

const PAGE_SIZE = 20;

const count = (n: number) => n.toLocaleString('en-SG');
const dot = (
  <span className="text-ink-muted" aria-hidden>
    {' · '}
  </span>
);

function FileLink({ run, strong = false }: { run: ImportRun; strong?: boolean }) {
  return (
    <Link
      to={`/app/import-runs/${run.runId}`}
      className={`break-all transition-colors hover:underline ${
        run.file ? `font-mono text-xs text-ink ${strong ? 'font-semibold' : ''}` : 'text-[13px] text-ink-muted hover:text-ink'
      }`}
    >
      {run.file?.name ?? NO_FILE}
    </Link>
  );
}

export function ImportRunsPage() {
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page') ?? 0);
  const list = useQuery({
    queryKey: ['import-runs', page],
    queryFn: () => clientManagement.importRuns(page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  const columns: Column<ImportRun>[] = [
    { key: 'file', header: 'File', hideOnCard: true, cell: (r) => <FileLink run={r} /> },
    {
      key: 'status',
      header: 'Status',
      hideOnCard: true,
      cell: (r) => (
        <span className="flex items-center gap-2 whitespace-nowrap">
          <ImportRunStatusPill status={r.status} />
          {r.failure && <span className="font-mono text-[11px] text-ink-muted">{r.failure.category}</span>}
        </span>
      ),
    },
    {
      key: 'received',
      header: 'Received (SGT) / Duration',
      cell: (r) => (
        // On a phone's record card the duration wraps under the time instead of being cut off.
        <span className="font-mono text-xs whitespace-normal tnum">
          <span className="whitespace-nowrap">{formatDateTime(r.startedAt)}</span>
          {dot}
          <span className="whitespace-nowrap">{formatDuration(r.startedAt, r.completedAt)}</span>
        </span>
      ),
    },
    {
      key: 'counts',
      header: 'Read · Accepted · Rejected',
      align: 'right',
      cell: (r) => (
        <span className="font-mono text-xs whitespace-nowrap tnum">
          {count(r.processedCount)}
          {dot}
          {count(r.acceptedCount)}
          {dot}
          {count(r.rejectedCount)}
        </span>
      ),
    },
    {
      key: 'size',
      header: 'Size',
      align: 'right',
      cell: (r) =>
        r.file ? (
          <span className="font-mono text-xs whitespace-nowrap tnum" title={`${count(r.file.sizeBytes)} bytes`}>
            {formatBytes(r.file.sizeBytes)}
          </span>
        ) : (
          <span className="text-ink-muted">—</span>
        ),
    },
  ];

  const data = list.data;
  return (
    <>
      <TopBar crumbs={[{ label: 'Import runs' }]} />
      <PageHeader
        title="Import runs"
        description="Each run imports one transaction file the bank drops on the file server. New files are picked up every 5 minutes, and runs are kept for 30 days."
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
            <>
              <FileLink run={r} strong />
              {r.failure && <p className="mt-0.5 font-mono text-[11px] text-ink-muted">{r.failure.category}</p>}
            </>
          )}
          cardAction={(r) => <ImportRunStatusPill status={r.status} />}
          empty={
            <EmptyState
              title="No import runs"
              message="Runs appear here once the bank drops a file and the scheduled import picks it up."
            />
          }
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
