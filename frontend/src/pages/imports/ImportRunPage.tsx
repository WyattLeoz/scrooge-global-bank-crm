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
import { formatBytes, formatDateTime, formatDuration } from '@/lib/format';
import { failureStage, fileFormat, NO_FILE } from './importRunText';

const PAGE_SIZE = 50;

const mono = (value: ReactNode) => <span className="font-mono text-xs tnum">{value}</span>;
const muted = (text: string) => <span className="text-ink-muted">{text}</span>;
const none = muted('—');
const count = (n: number) => mono(n.toLocaleString('en-SG'));
const fileName = (name: string) => <span className="font-mono text-xs break-all">{name}</span>;
const fileSize = (bytes: number) => (
  <span className="font-mono text-xs tnum" title={`${bytes.toLocaleString('en-SG')} bytes`}>
    {formatBytes(bytes)}
  </span>
);
// Shortened like other identifiers; the full hash is in the title and copies on click.
const sha256 = (hash: string) => <CopyId id={hash} chip={false} />;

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

function fileRows(r: ImportRun): Array<[string, ReactNode]> {
  const file = r.file;
  if (!file) return [['File', muted(NO_FILE)]];
  // The hash, format and trailer are only known once the whole file has been read.
  const unread = muted(r.status === 'RUNNING' ? 'Not read yet' : 'Not read');
  return [
    ['Name', fileName(file.name)],
    ['Size', fileSize(file.sizeBytes)],
    ['Detected format', file.format ? fileFormat(file.format) : unread],
    ['SHA-256', file.sha256 ? sha256(file.sha256) : unread],
  ];
}

function emptyMessage(run: ImportRun) {
  if (!run.file) return 'No file was picked up.';
  if (run.status === 'SKIPPED') return 'The file was skipped, so no lines were read.';
  if (run.status === 'RUNNING') return 'No lines have been rejected so far.';
  if (run.processedCount === 0)
    return run.failure ? 'The file was not imported, so no lines were checked.' : 'The file had no transactions.';
  return 'Every line read was accepted.';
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
      key: 'line',
      header: 'Line',
      align: 'right',
      hideOnCard: true,
      cell: (x) => (x.lineNumber === null ? none : count(x.lineNumber)),
    },
    {
      key: 'transaction',
      header: 'Transaction ID',
      cell: (x) => (x.sourceRecordKey ? <span className="font-mono text-xs text-ink">{x.sourceRecordKey}</span> : none),
    },
    {
      key: 'field',
      header: 'Field',
      cell: (x) => (x.fieldName ? <span className="font-mono text-xs whitespace-nowrap text-ink">{x.fieldName}</span> : none),
    },
    {
      key: 'reason',
      header: 'Reason',
      cell: (x) => (
        <span className="block">
          <span className="font-mono text-xs whitespace-nowrap text-ink">{x.reasonCode}</span>
          {x.reasonDetail && <span className="block text-ink-secondary">{x.reasonDetail}</span>}
        </span>
      ),
    },
  ];
  const data = rejections.data;
  const trailer = r.file?.expectedRecordCount;

  return (
    <>
      <TopBar crumbs={[{ label: 'Import runs', to: '/app/import-runs' }, { label: r.file?.name ?? formatDateTime(r.startedAt) }]} />
      <PageHeader
        title={r.file ? <span className="break-all">{r.file.name}</span> : 'Import run'}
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
          <Facts title="File" rows={fileRows(r)} />
          <Facts
            title="Records"
            rows={[
              [
                'Expected (trailer)',
                typeof trailer === 'number' ? count(trailer) : muted(r.file && r.status !== 'RUNNING' ? 'No trailer read' : '—'),
              ],
              ['Read', count(r.processedCount)],
              ['Accepted', count(r.acceptedCount)],
              ['Rejected', count(r.rejectedCount)],
            ]}
          />
          <Facts
            title="Timing"
            rows={[
              ['Received (SGT)', mono(formatDateTime(r.startedAt))],
              ['Finished (SGT)', r.completedAt ? mono(formatDateTime(r.completedAt)) : muted('Still running')],
              ['Duration', mono(formatDuration(r.startedAt, r.completedAt))],
            ]}
          />
          {failure && (
            <Facts
              title={r.status === 'SKIPPED' ? 'Why it was skipped' : 'Failure'}
              rows={[
                ['Stage', failureStage(failure, r.file !== null)],
                ['Category', mono(failure.category)],
                ['Detail', failure.detail ? mono(failure.detail) : none],
                ...(failure.lineNumber === null ? [] : [['Line', count(failure.lineNumber)] as [string, ReactNode]]),
                ...(failure.pageIndex === null ? [] : [['Page', count(failure.pageIndex + 1)] as [string, ReactNode]]),
              ]}
            />
          )}
        </div>

        <section>
          <h2 className="mb-2 text-sm font-semibold text-ink">Rejected lines</h2>
          {rejections.isError ? (
            <ErrorPanel error={rejections.error} onRetry={() => void rejections.refetch()} />
          ) : (
            <DataTable
              caption="Rejected lines"
              columns={columns}
              rows={data?.items ?? []}
              rowKey={(x) => x.rejectionId}
              loading={rejections.isPending}
              cardTitle={(x) => (
                <span className="font-mono text-xs font-semibold text-ink tnum">
                  {x.lineNumber === null ? 'Line unknown' : `Line ${x.lineNumber.toLocaleString('en-SG')}`}
                </span>
              )}
              empty={<EmptyState title="No rejected lines" message={emptyMessage(r)} />}
              footer={
                data && data.page.totalElements > 0 ? (
                  <Pagination
                    noun="rejected lines"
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
