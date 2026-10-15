import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import clsx from 'clsx';
import { Flag } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { Eyebrow } from '../components/ui/Eyebrow';
import { MetricCard } from '../components/ui/MetricCard';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/Table';
import { Button, ButtonLink } from '../components/ui/Button';
import { ErrorPanel } from '../components/ui/misc';
import { Pagination } from '../components/ui/Pagination';
import { CASE_STATUSES, CATEGORY_LABEL, STATUS_LABEL, type CasePage, type CaseStatus } from '../api/clientRequests';
import { formatCaseDate, useCasesApi } from '../api/useCasesApi';
import type { CaseStatus as StatusLabel } from '../types';

const PAGE_SIZE = 20;

export function CaseInboxPage() {
  const api = useCasesApi();
  const [status, setStatus] = useState<CaseStatus | undefined>();
  const [flaggedOnly, setFlaggedOnly] = useState(false);
  const [pageIndex, setPageIndex] = useState(0);
  const [data, setData] = useState<CasePage | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const [counts, setCounts] = useState({ open: 0, escalated: 0, flagged: 0, completed: 0 });

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    api
      .list({ status, flagged: flaggedOnly, page: pageIndex, size: PAGE_SIZE })
      .then(setData)
      .catch(setError)
      .finally(() => setLoading(false));
  }, [api, status, flaggedOnly, pageIndex]);

  useEffect(load, [load]);

  // Headline counts are independent of the active filter; refreshed whenever the list reloads.
  // biome-ignore lint/correctness/useExhaustiveDependencies: data is the refresh trigger
  useEffect(() => {
    const total = (query: Parameters<typeof api.list>[0]) => api.list({ ...query, size: 1 }).then((r) => r.page.totalElements);
    Promise.all([
      total({}),
      total({ status: 'ESCALATED' }),
      total({ flagged: true }),
      total({ status: 'COMPLETED' }),
      total({ status: 'REJECTED' }),
    ])
      .then(([all, escalated, flagged, completed, rejected]) =>
        setCounts({ open: all - completed - rejected, escalated, flagged, completed }),
      )
      .catch(() => undefined);
  }, [api, data]);

  const items = data?.items ?? [];

  return (
    <CasePageFrame breadcrumb="Client requests / Inbox">
      <Eyebrow>Client Request Management</Eyebrow>
      <h1 className="mt-1 text-2xl font-semibold tracking-[-0.035em] text-ink">Request inbox</h1>
      <p className="mt-1 text-sm text-slate-500">Cases assigned to you. Flags are private to you.</p>

      <div className="mt-4 flex flex-wrap gap-2">
        <ButtonLink to="/app/cases/new" variant="primary">
          New case
        </ButtonLink>
        <ButtonLink to="/app/cases">Open NRIC analysis</ButtonLink>
      </div>

      <div className="mt-6 grid grid-cols-2 lg:grid-cols-4 gap-4">
        <MetricCard label="Open cases" value={String(counts.open)} />
        <MetricCard label="Escalated" value={String(counts.escalated)} />
        <MetricCard label="Flagged by me" value={String(counts.flagged)} />
        <MetricCard label="Completed" value={String(counts.completed)} />
      </div>

      <div className="mt-6 flex flex-wrap gap-2">
        <button
          type="button"
          onClick={() => {
            setFlaggedOnly((value) => !value);
            setPageIndex(0);
          }}
          aria-pressed={flaggedOnly}
          className={clsx(
            'h-8 px-3 rounded-lg text-sm font-medium border transition-colors',
            flaggedOnly ? 'bg-rose-700 text-white border-transparent' : 'bg-white text-rose-700 border-rose-200 hover:bg-rose-50',
          )}
        >
          Flagged
        </button>
        {[undefined, ...CASE_STATUSES].map((s) => (
          <button
            key={s ?? 'all'}
            type="button"
            onClick={() => {
              setStatus(s);
              setPageIndex(0);
            }}
            className={clsx(
              'h-8 px-3 rounded-lg text-sm font-medium border transition-colors',
              status === s ? 'bg-brand text-white border-transparent' : 'bg-white text-slate-600 border-slate-200 hover:bg-slate-50',
            )}
          >
            {s ? STATUS_LABEL[s] : 'All'}
          </button>
        ))}
      </div>

      <div className="mt-4">
        {error ? (
          <ErrorPanel error={error} onRetry={load} />
        ) : (
          <TableContainer>
            <table className="w-full min-w-[820px] border-collapse">
              <THead>
                <tr>
                  <Th>Case</Th>
                  <Th>Client</Th>
                  <Th>Category</Th>
                  <Th>Status</Th>
                  <Th>Updated</Th>
                  <Th className="text-right">Action</Th>
                </tr>
              </THead>
              <tbody>
                {items.map((c) => (
                  <Tr key={c.caseNumber}>
                    <Td>
                      <Link
                        to={`/app/cases/${c.caseNumber}`}
                        className="inline-flex items-center gap-1.5 text-sm font-medium text-ink hover:underline"
                      >
                        {c.caseNumber}
                        {c.flaggedByMe && <Flag size={12} className="text-rose-600" aria-label="Flagged by you" />}
                      </Link>
                    </Td>
                    <Td>
                      <div className="text-sm text-ink">{c.clientName}</div>
                      <div className="text-xs font-mono tnum text-slate-400">{c.clientRef}</div>
                    </Td>
                    <Td className="text-sm text-slate-600">{CATEGORY_LABEL[c.category]}</Td>
                    <Td>
                      <CaseStatusBadge status={STATUS_LABEL[c.status] as StatusLabel} />
                    </Td>
                    <Td className="text-xs font-mono tnum text-slate-500">{formatCaseDate(c.updatedAt)}</Td>
                    <Td className="text-right">
                      <Link to={`/app/cases/${c.caseNumber}`}>
                        <Button size="sm" variant="secondary">
                          Open
                        </Button>
                      </Link>
                    </Td>
                  </Tr>
                ))}
                {!loading && items.length === 0 && (
                  <tr>
                    <td colSpan={6} className="py-10 text-center text-sm text-slate-400">
                      No cases match the current filters.
                    </td>
                  </tr>
                )}
                {loading && items.length === 0 && (
                  <tr>
                    <td colSpan={6} className="py-10 text-center text-sm text-slate-400">
                      Loading cases…
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </TableContainer>
        )}
      </div>

      {data && data.page.totalPages > 1 && (
        <Pagination
          page={pageIndex}
          totalPages={data.page.totalPages}
          totalItems={data.page.totalElements}
          size={PAGE_SIZE}
          onPage={setPageIndex}
          noun="cases"
        />
      )}
    </CasePageFrame>
  );
}
