import type { ReactNode } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { clientManagement } from '@/api/clientManagement';
import type { ImportRejection, ImportRun } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, ImportRunStatusPill } from '@/components/ui/Badge';
import { Card, PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { CopyId, EmptyState, ErrorPanel, PageSkeleton } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDateTime, formatDuration } from '@/lib/format';

const PAGE_SIZE = 50;

const stageLabel: Record<NonNullable<ImportRun['failure']>['stage'], string> = {
  FETCH: 'Fetching from core banking',
  SAVE: 'Saving to the CRM',
};

const mono = (value: ReactNode) => <span className="font-mono text-xs tnum">{value}</span>;
const muted = (text: string) => <span className="text-ink-muted">{text}</span>;
const none = muted('—');

function Facts({ title, rows }: { title: string; rows: Array<[string, ReactNode]> }) {
  return (
    <Card>
      <h2 className="border-b border-line px-5 py-3 text-sm font-semibold text-ink">{title}</h2>
      <dl className="divide-y divide-line-subtle">
        {rows.map(([label, value]) => (
          <div key={label} className="flex items-center justify-between gap-4 px-5 py-3 text-[13px]">
            <dt className="shrink-0 text-ink-secondary">{label}</dt>
            <dd className="min-w-0 text-right break-words text-ink">{value}</dd>
          </div>
        ))}
      </dl>
    </Card>
  );
}

function emptyMessage(run: ImportRun) {
  if (run.processedCount === 0) return 'This run did not process any records.';
  return run.status === 'RUNNING' ? 'No records have been rejected so far.' : 'Every processed record was accepted.';
}

export function ImportRunPage() {
  const { runId = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page') ?? 0);
  const run = useQuery({ queryKey: ['import-runs', 'run', runId], queryFn: () => clientManagement.importRun(runId) });
  const rejections = useQuery({
    queryKey: ['import-runs', 'rejections', runId, page],
    queryFn: () => clientManagement.importRejections(runId, page, PAGE_SIZE),
    placeholderData: keepPreviousData,
    enabled: run.isSuccess,
  });

  if (run.isPending) return <PageSkeleton />;
  if (run.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Import runs', to: '/app/import-runs' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={run.error} onRetry={() => void run.refetch()} />
      </>
    );
  }
  const r = run.data;
  const failure = r.failure;

  const columns: Column<ImportRejection>[] = [
    {
      key: 'record',
      header: 'Record key',
      hideOnCard: true,
      cell: (x) => (x.sourceRecordKey ? <span className="font-mono text-xs text-ink">{x.sourceRecordKey}</span> : none),
    },
    {
      key: 'reason',
      header: 'Reason code',
      cell: (x) => <span className="font-mono text-xs whitespace-nowrap text-ink">{x.reasonCode}</span>,
    },
    { key: 'detail', header: 'Reason detail', cell: (x) => x.reasonDetail ?? none },
    {
      key: 'time',
      header: 'Time (SGT)',
      cell: (x) => <span className="font-mono text-xs whitespace-nowrap tnum">{formatDateTime(x.occurredAt)}</span>,
    },
  ];
  const data = rejections.data;

  return (
    <>
      <TopBar crumbs={[{ label: 'Import runs', to: '/app/import-runs' }, { label: formatDateTime(r.startedAt) }]} />
      <PageHeader
        title="Import run"
        badges={
          <>
            <ImportRunStatusPill status={r.status} />
            <Chip>{r.sourceSystem}</Chip>
          </>
        }
        description={
          <span className="flex items-center gap-1">
            Run ID <CopyId id={r.runId} chip={false} />
          </span>
        }
      />
      <div className="space-y-4">
        <div className="grid max-w-4xl grid-cols-1 gap-4 md:grid-cols-2">
          <Facts
            title="Timing"
            rows={[
              ['Started (SGT)', mono(formatDateTime(r.startedAt))],
              ['Finished (SGT)', r.completedAt ? mono(formatDateTime(r.completedAt)) : muted('Still running')],
              ['Duration', mono(formatDuration(r.startedAt, r.completedAt))],
            ]}
          />
          <Facts
            title="Records"
            rows={[
              ['Processed', mono(r.processedCount.toLocaleString('en-SG'))],
              ['Accepted', mono(r.acceptedCount.toLocaleString('en-SG'))],
              ['Rejected', mono(r.rejectedCount.toLocaleString('en-SG'))],
            ]}
          />
          {failure && (
            <Facts
              title="Failure"
              rows={[
                ['Stage', stageLabel[failure.stage]],
                ['Category', mono(failure.category)],
                ['Detail', failure.detail ? mono(failure.detail) : none],
                ['Page', failure.pageIndex === null ? none : mono(failure.pageIndex + 1)],
              ]}
            />
          )}
        </div>

        <section>
          <h2 className="mb-2 text-sm font-semibold text-ink">Rejected records</h2>
          {rejections.isError ? (
            <ErrorPanel error={rejections.error} onRetry={() => void rejections.refetch()} />
          ) : (
            <DataTable
              caption="Rejected records"
              columns={columns}
              rows={data?.items ?? []}
              rowKey={(x) => x.rejectionId}
              loading={rejections.isPending}
              cardTitle={(x) =>
                x.sourceRecordKey ? <span className="font-mono text-xs font-semibold text-ink">{x.sourceRecordKey}</span> : none
              }
              empty={<EmptyState title="No rejected records" message={emptyMessage(r)} />}
              footer={
                data && data.page.totalElements > 0 ? (
                  <Pagination
                    noun="rejected records"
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
        </section>
      </div>
    </>
  );
}
