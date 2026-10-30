import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import clsx from 'clsx';
import { Flag } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { Eyebrow } from '../components/ui/Eyebrow';
import { MetricCard } from '../components/ui/MetricCard';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { CaseSourceLabel } from '../components/cases/CaseWorkspace';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/Table';
import { Button, ButtonLink } from '../components/ui/Button';
import { ErrorPanel, Notice } from '../components/ui/misc';
import { Pagination } from '../components/ui/Pagination';
import { Badge } from '../components/ui/Badge';
import { SelectField } from '../components/ui/Field';
import { ConnectorsDialog } from '../components/cases/ConnectorsDialog';
import { GmailFetchActions, fetchSummary } from '../components/cases/GmailFetchActions';
import { connectorRows, connectorsHint, landingNotices } from '../components/cases/connectors';
import {
  CASE_STATUSES,
  CATEGORY_LABEL,
  REQUEST_CATEGORIES,
  STATUS_LABEL,
  type CasePage,
  type CaseSummary,
  type FetchResult,
  type MailboxStatus,
  type MeetingSources,
  type PriorityRule,
  type CaseStatus,
  type RequestCategory,
} from '../api/clientRequests';
import { formatCaseDate, useCasesApi, useMailboxApi, useMeetingSourcesApi } from '../api/useCasesApi';
import type { CaseStatus as StatusLabel } from '../types';

const PAGE_SIZE = 20;

/** The rule the case matched and why, so the agent can see where its priority came from. */
function PriorityCell({ c }: { c: CaseSummary }) {
  if (!c.priority) return <span className="text-xs text-slate-400">{c.nextStatuses.length === 0 ? 'Closed' : 'No rule'}</span>;
  return (
    <div className="flex items-start gap-2">
      <span
        className={clsx(
          'mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-semibold',
          c.priority.rank === 1
            ? 'bg-rose-600 text-white'
            : c.priority.rank <= 3
              ? 'bg-amber-100 text-amber-800'
              : 'bg-slate-100 text-slate-700',
        )}
      >
        {c.priority.rank}
      </span>
      <div className="min-w-0">
        <div className="truncate text-sm text-ink">{c.priority.rule}</div>
        <div className="text-xs text-slate-500">{c.priority.because.join('; ')}</div>
      </div>
    </div>
  );
}

export function CaseInboxPage() {
  const api = useCasesApi();
  const mailboxApi = useMailboxApi();
  const sourcesApi = useMeetingSourcesApi();
  const [params] = useSearchParams();
  const [status, setStatus] = useState<CaseStatus | undefined>();
  const [category, setCategory] = useState<RequestCategory | undefined>();
  const [flaggedOnly, setFlaggedOnly] = useState(false);
  const [priority, setPriority] = useState<number | undefined>();
  const [sort, setSort] = useState<'priority' | 'newest'>('priority');
  const [rules, setRules] = useState<PriorityRule[]>([]);
  const [pageIndex, setPageIndex] = useState(0);
  const [data, setData] = useState<CasePage | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const [counts, setCounts] = useState({ open: 0, escalated: 0, flagged: 0, completed: 0 });
  const [mailbox, setMailbox] = useState<MailboxStatus | null>(null);
  const [sources, setSources] = useState<MeetingSources | null>(null);
  const [fetchResult, setFetchResult] = useState<FetchResult | null>(null);
  const [fetchError, setFetchError] = useState<string | null>(null);
  // Coming back from Google's consent screen, show the connectors so the new state is in front of the agent.
  const [connectorsOpen, setConnectorsOpen] = useState(() => params.has('gmail') || params.has('calendar'));

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    api
      .list({ status, category, flagged: flaggedOnly, priority, sort, page: pageIndex, size: PAGE_SIZE })
      .then(setData)
      .catch(setError)
      .finally(() => setLoading(false));
  }, [api, status, category, flaggedOnly, priority, sort, pageIndex]);

  useEffect(load, [load]);

  // One place loads both connector statuses, so the button hint and the dialog never disagree.
  const reloadConnectors = useCallback(() => {
    mailboxApi
      .status()
      .then(setMailbox)
      .catch(() => setMailbox(null));
    sourcesApi
      .status()
      .then(setSources)
      .catch(() => setSources(null));
  }, [mailboxApi, sourcesApi]);

  useEffect(reloadConnectors, [reloadConnectors]);

  const hint = connectorsHint(connectorRows(mailbox, sources));
  const landing = landingNotices(params.get('gmail'), params.get('calendar'), mailbox?.state === 'CONNECTED');

  // The agent's rules name the priority filter's options.
  useEffect(() => {
    api
      .priorityRules()
      .then((r) => setRules(r.rules))
      .catch(() => setRules([]));
  }, [api]);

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
      <p className="mt-1 text-sm text-slate-500">
        Cases assigned to you, from your clients' emails or entered by hand. Flags are private to you.
      </p>

      <div className="mt-4 flex flex-wrap items-center gap-2">
        <ButtonLink to="/app/cases/new" variant="primary">
          New case
        </ButtonLink>
        <ButtonLink to="/app/cases/priority-rules" variant="secondary">
          Priority rules
        </ButtonLink>
        <Button variant="secondary" onClick={() => setConnectorsOpen(true)}>
          {hint.needsAttention && <span className="size-2 rounded-full bg-amber-500" role="img" aria-label="A connector needs attention" />}
          {hint.label}
        </Button>
        {mailbox?.state === 'CONNECTED' && <GmailFetchActions onResult={setFetchResult} onError={setFetchError} onFetched={load} />}
      </div>

      <div className="mt-3 space-y-2 empty:hidden">
        {landing.map((notice) => (
          <Notice key={notice.text} tone={notice.tone}>
            {notice.text}
          </Notice>
        ))}
        {fetchError && <Notice tone="rose">{fetchError}</Notice>}
        {fetchResult && <Notice tone={fetchResult.failed ? 'amber' : 'emerald'}>{fetchSummary(fetchResult)}</Notice>}
      </div>

      <ConnectorsDialog
        open={connectorsOpen}
        onClose={() => setConnectorsOpen(false)}
        mailbox={mailbox}
        sources={sources}
        onChanged={reloadConnectors}
      />

      <div className="mt-6 grid grid-cols-2 lg:grid-cols-4 gap-4">
        <MetricCard label="Open cases" value={String(counts.open)} />
        <MetricCard label="Escalated" value={String(counts.escalated)} />
        <MetricCard label="Flagged by me" value={String(counts.flagged)} />
        <MetricCard label="Completed" value={String(counts.completed)} />
      </div>

      {/* One even row of filters; each narrows the table and goes back to its first page. */}
      <div className="mt-6 grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-5">
        <SelectField
          label="Priority"
          value={priority === undefined ? '' : String(priority)}
          onChange={(e) => {
            setPriority(e.target.value === '' ? undefined : Number(e.target.value));
            setPageIndex(0);
          }}
          options={[
            { value: '', label: 'All priorities' },
            ...rules.map((rule, i) => ({ value: String(i + 1), label: `${i + 1} · ${rule.name}` })),
            { value: '0', label: 'No rule matched' },
          ]}
        />
        <SelectField
          label="Category"
          value={category ?? ''}
          onChange={(e) => {
            setCategory((e.target.value || undefined) as RequestCategory | undefined);
            setPageIndex(0);
          }}
          options={[
            { value: '', label: 'All categories' },
            ...REQUEST_CATEGORIES.map((value) => ({ value, label: CATEGORY_LABEL[value] })),
          ]}
        />
        <SelectField
          label="Status"
          value={status ?? ''}
          onChange={(e) => {
            setStatus((e.target.value || undefined) as CaseStatus | undefined);
            setPageIndex(0);
          }}
          options={[{ value: '', label: 'All statuses' }, ...CASE_STATUSES.map((value) => ({ value, label: STATUS_LABEL[value] }))]}
        />
        <SelectField
          label="Flag"
          value={flaggedOnly ? 'flagged' : ''}
          onChange={(e) => {
            setFlaggedOnly(e.target.value === 'flagged');
            setPageIndex(0);
          }}
          options={[
            { value: '', label: 'All' },
            { value: 'flagged', label: 'Flagged by me' },
          ]}
        />
        <SelectField
          label="Order"
          value={sort}
          onChange={(e) => {
            setSort(e.target.value as 'priority' | 'newest');
            setPageIndex(0);
          }}
          options={[
            { value: 'priority', label: 'Most urgent' },
            { value: 'newest', label: 'Recently changed' },
          ]}
        />
      </div>

      <div className="mt-4">
        {error ? (
          <ErrorPanel error={error} onRetry={load} />
        ) : (
          <TableContainer>
            <table className="w-full min-w-[1240px] border-collapse">
              <THead>
                <tr>
                  <Th>Priority</Th>
                  <Th>Case</Th>
                  <Th>Client</Th>
                  <Th>Request</Th>
                  <Th>Category</Th>
                  <Th>Documents</Th>
                  <Th>Status</Th>
                  <Th>Received</Th>
                  <Th className="text-right">Action</Th>
                </tr>
              </THead>
              <tbody>
                {items.map((c) => (
                  <Tr key={c.caseNumber}>
                    <Td className="max-w-[220px]">
                      <PriorityCell c={c} />
                    </Td>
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
                      <div className="text-xs text-slate-400">{c.clientEmail ?? c.clientRef}</div>
                    </Td>
                    <Td className="max-w-[260px]">
                      <div className="truncate text-sm text-ink">{c.subject || c.details}</div>
                      <div className="mt-0.5">
                        <CaseSourceLabel c={c} />
                      </div>
                    </Td>
                    <Td>
                      <div className="text-sm text-slate-600">{CATEGORY_LABEL[c.category]}</div>
                      {c.categoryNeedsReview && <div className="text-[11px] font-medium text-amber-700">Confirm category</div>}
                    </Td>
                    <Td>
                      {c.category === 'GENERAL_ENQUIRY' ? (
                        <span className="text-xs text-slate-400">None needed</span>
                      ) : c.requirementsOutstanding ? (
                        <Badge tone="amber">Outstanding</Badge>
                      ) : (
                        <Badge tone="emerald">Complete</Badge>
                      )}
                    </Td>
                    <Td>
                      <CaseStatusBadge status={STATUS_LABEL[c.status] as StatusLabel} />
                    </Td>
                    <Td className="text-xs font-mono tnum text-slate-500">{formatCaseDate(c.receivedAt ?? c.createdAt)}</Td>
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
                    <td colSpan={9} className="py-10 text-center text-sm text-slate-400">
                      No cases match the current filters.
                    </td>
                  </tr>
                )}
                {loading && items.length === 0 && (
                  <tr>
                    <td colSpan={9} className="py-10 text-center text-sm text-slate-400">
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
