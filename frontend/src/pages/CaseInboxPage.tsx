import { useCallback, useEffect, useState } from 'react';
import { Link, Navigate, useSearchParams } from 'react-router-dom';
import { Flag, Mail, Plus } from 'lucide-react';
import { CasePageFrame } from '../components/layout/AppShell';
import { CaseStatusBadge } from '../components/ui/CaseStatusBadge';
import { TableContainer, THead, Th, Tr, Td } from '../components/ui/Table';
import { ButtonLink } from '../components/ui/Button';
import { PageHeader } from '../components/ui/Card';
import { ErrorPanel, Notice } from '../components/ui/misc';
import { Pagination } from '../components/ui/Pagination';
import { Pill, type Tone } from '../components/ui/Badge';
import { Tabs } from '../components/ui/Tabs';
import { GmailFetchActions, fetchSummary } from '../components/cases/GmailFetchActions';
import { CONNECTED_APPS_PATH, connectorRows, connectorsHint, googleReturnTarget } from '../components/cases/connectors';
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
import { formatRelative } from '../lib/format';
import { formatCaseDate, useCasesApi, useMailboxApi, useMeetingSourcesApi } from '../api/useCasesApi';
import type { CaseStatus as StatusLabel } from '../types';

const PAGE_SIZE = 20;

/** Status views as tabs; the backend filters by one status, so the first tab is every case rather than only open ones. */
type View = 'ALL' | 'ESCALATED' | 'FLAGGED' | 'COMPLETED';
const VIEW_LABEL: Record<View, string> = { ALL: 'All', ESCALATED: 'Escalated', FLAGGED: 'Flagged by me', COMPLETED: 'Completed' };
const VIEW_EMPTY: Record<View, string> = {
  ALL: 'No cases match these filters.',
  ESCALATED: 'Cases you escalate to a specialist show up here.',
  FLAGGED: 'Flag a case to keep it here. Flags are private to you.',
  COMPLETED: 'Cases move here when you complete them.',
};

function priorityTone(rank: number): Tone {
  return rank === 1 ? 'rose' : rank <= 3 ? 'amber' : 'slate';
}

/** The rule the case matched; why it matched is on hover here and spelled out on the case page. */
function PriorityCell({ c }: { c: CaseSummary }) {
  if (!c.priority) return <span className="text-ink-muted">{c.nextStatuses.length === 0 ? 'Closed' : 'No rule'}</span>;
  const because = c.priority.because.join('; ');
  return (
    <div className="relative z-[1] flex min-w-0 items-center gap-2" title={because}>
      <Pill tone={priorityTone(c.priority.rank)}>
        <span className="tnum">P{c.priority.rank}</span>
      </Pill>
      <span className="truncate text-ink">{c.priority.rule}</span>
      <span className="sr-only">, because {because}</span>
    </div>
  );
}

/** A compact, label-less filter for the toolbar; the accessible name says what it filters. */
function FilterSelect({
  label,
  value,
  onChange,
  options,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  options: { value: string; label: string }[];
}) {
  return (
    <select
      aria-label={label}
      value={value}
      onChange={(e) => onChange(e.target.value)}
      className="h-8 max-w-56 truncate rounded-md border border-line bg-white px-2.5 text-base text-ink shadow-[0_1px_2px_rgb(0_0_0/0.04)] transition-shadow focus:ring-1 focus:ring-slate-900 focus:outline-none sm:text-[13px]"
    >
      {options.map((o) => (
        <option key={o.value} value={o.value}>
          {o.label}
        </option>
      ))}
    </select>
  );
}

export function CaseInboxPage() {
  const [params] = useSearchParams();
  const returnTarget = googleReturnTarget(params);
  return returnTarget ? <Navigate to={returnTarget} replace /> : <CaseInbox />;
}

function CaseInbox() {
  const api = useCasesApi();
  const mailboxApi = useMailboxApi();
  const sourcesApi = useMeetingSourcesApi();
  const [view, setView] = useState<View>('ALL');
  const [status, setStatus] = useState<CaseStatus | undefined>();
  const [category, setCategory] = useState<RequestCategory | undefined>();
  const [priority, setPriority] = useState<number | undefined>();
  const [sort, setSort] = useState<'priority' | 'newest'>('priority');
  const [rules, setRules] = useState<PriorityRule[]>([]);
  const [pageIndex, setPageIndex] = useState(0);
  const [data, setData] = useState<CasePage | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const [counts, setCounts] = useState<Record<View, number> | null>(null);
  const [mailbox, setMailbox] = useState<MailboxStatus | null>(null);
  const [sources, setSources] = useState<MeetingSources | null>(null);
  const [fetchResult, setFetchResult] = useState<FetchResult | null>(null);
  const [fetchError, setFetchError] = useState<string | null>(null);

  // A status tab fixes the status; the Status filter only narrows All and Flagged by me.
  const statusFilter = view === 'ESCALATED' || view === 'COMPLETED' ? view : status;
  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    api
      .list({ status: statusFilter, category, flagged: view === 'FLAGGED', priority, sort, page: pageIndex, size: PAGE_SIZE })
      .then(setData)
      .catch(setError)
      .finally(() => setLoading(false));
  }, [api, statusFilter, view, category, priority, sort, pageIndex]);

  useEffect(load, [load]);

  // Both connector statuses feed the Connected apps button's hint.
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

  // The agent's rules name the priority filter's options.
  useEffect(() => {
    api
      .priorityRules()
      .then((r) => setRules(r.rules))
      .catch(() => setRules([]));
  }, [api]);

  // Tab counts ignore the toolbar filters; refreshed whenever the list reloads.
  // biome-ignore lint/correctness/useExhaustiveDependencies: data is the refresh trigger
  useEffect(() => {
    const total = (query: Parameters<typeof api.list>[0]) => api.list({ ...query, size: 1 }).then((r) => r.page.totalElements);
    Promise.all([total({}), total({ status: 'ESCALATED' }), total({ flagged: true }), total({ status: 'COMPLETED' })])
      .then(([ALL, ESCALATED, FLAGGED, COMPLETED]) => setCounts({ ALL, ESCALATED, FLAGGED, COMPLETED }))
      .catch(() => undefined);
  }, [api, data]);

  const items = data?.items ?? [];
  const filtered = Boolean(category || priority !== undefined || (status && !['ESCALATED', 'COMPLETED'].includes(view)));
  const reset =
    <T,>(set: (value: T) => void) =>
    (value: T) => {
      set(value);
      setPageIndex(0);
    };

  return (
    <CasePageFrame breadcrumb="Client requests / Inbox">
      <PageHeader
        title="Request inbox"
        description="Cases assigned to you, from your clients' emails or entered by hand. Flags are private to you."
        actions={
          <>
            {mailbox?.state === 'CONNECTED' && <GmailFetchActions onResult={setFetchResult} onError={setFetchError} onFetched={load} />}
            <ButtonLink to={CONNECTED_APPS_PATH} variant="ghost">
              {hint.needsAttention && (
                <span className="size-2 rounded-full bg-amber-500" role="img" aria-label="A connected app needs attention" />
              )}
              {hint.label}
            </ButtonLink>
            <ButtonLink to="/app/cases/priority-rules" variant="secondary">
              Priority rules
            </ButtonLink>
            <ButtonLink to="/app/cases/new" variant="primary" icon={<Plus className="size-3.5" />}>
              New case
            </ButtonLink>
          </>
        }
      />

      <div className="-mt-3 mb-3 space-y-2 empty:hidden">
        {fetchError && <Notice tone="rose">{fetchError}</Notice>}
        {fetchResult && <Notice tone={fetchResult.failed ? 'amber' : 'emerald'}>{fetchSummary(fetchResult)}</Notice>}
      </div>

      <Tabs
        label="Cases by status"
        value={view}
        onChange={(v) => reset(setView)(v)}
        options={(Object.keys(VIEW_LABEL) as View[]).map((v) => ({ value: v, label: VIEW_LABEL[v], count: counts?.[v] }))}
      />

      <div className="flex flex-wrap items-center gap-2 py-3">
        <FilterSelect
          label="Priority"
          value={priority === undefined ? '' : String(priority)}
          onChange={(v) => reset(setPriority)(v === '' ? undefined : Number(v))}
          options={[
            { value: '', label: 'Any priority' },
            ...rules.map((rule, i) => ({ value: String(i + 1), label: `P${i + 1} · ${rule.name}` })),
            { value: '0', label: 'No rule matched' },
          ]}
        />
        <FilterSelect
          label="Category"
          value={category ?? ''}
          onChange={(v) => reset(setCategory)((v || undefined) as RequestCategory | undefined)}
          options={[{ value: '', label: 'Any category' }, ...REQUEST_CATEGORIES.map((value) => ({ value, label: CATEGORY_LABEL[value] }))]}
        />
        {(view === 'ALL' || view === 'FLAGGED') && (
          <FilterSelect
            label="Status"
            value={status ?? ''}
            onChange={(v) => reset(setStatus)((v || undefined) as CaseStatus | undefined)}
            options={[{ value: '', label: 'Any status' }, ...CASE_STATUSES.map((value) => ({ value, label: STATUS_LABEL[value] }))]}
          />
        )}
        <FilterSelect
          label="Order"
          value={sort}
          onChange={(v) => reset(setSort)(v as 'priority' | 'newest')}
          options={[
            { value: 'priority', label: 'Most urgent first' },
            { value: 'newest', label: 'Recently changed first' },
          ]}
        />
        {data && (
          <span className="ml-auto text-xs text-ink-muted tnum">
            {data.page.totalElements} case{data.page.totalElements === 1 ? '' : 's'}
          </span>
        )}
      </div>

      <div id={`panel-${view}`} role="tabpanel" aria-labelledby={`tab-${view}`}>
        {error ? (
          <ErrorPanel error={error} onRetry={load} />
        ) : (
          <TableContainer>
            <table className="w-full min-w-[720px] table-fixed border-collapse text-[13px]">
              <caption className="sr-only">{VIEW_LABEL[view]} cases</caption>
              <colgroup>
                <col className="w-[22%]" />
                <col />
                <col className="hidden w-[17%] xl:table-column" />
                <col className="w-[13%]" />
                <col className="w-[12%]" />
                <col className="w-[10%]" />
              </colgroup>
              <THead>
                <tr>
                  <Th>Priority</Th>
                  <Th>Request</Th>
                  <Th className="hidden xl:table-cell">Category</Th>
                  <Th>Documents</Th>
                  <Th>Status</Th>
                  <Th className="text-right">Received</Th>
                </tr>
              </THead>
              <tbody>
                {items.map((c) => (
                  <Tr key={c.caseNumber} className="relative h-12 [&>td]:whitespace-nowrap">
                    <Td>
                      <PriorityCell c={c} />
                    </Td>
                    <Td className="max-w-0">
                      {/* The request link stretches over the whole row, so any cell opens the case. */}
                      <Link
                        to={`/app/cases/${c.caseNumber}`}
                        className="flex min-w-0 items-center gap-1.5 font-medium text-ink after:absolute after:inset-0 hover:underline focus-visible:outline-none focus-visible:after:outline-2 focus-visible:after:-outline-offset-2 focus-visible:after:outline-slate-900"
                      >
                        {c.source === 'GMAIL' && <Mail className="size-3.5 shrink-0 text-ink-muted" aria-label="From email" />}
                        <span className="truncate">{c.subject || c.details}</span>
                        {c.flaggedByMe && <Flag className="size-3 shrink-0 text-rose-600" aria-label="Flagged by you" />}
                      </Link>
                      <div className="truncate text-xs text-ink-muted">
                        {c.clientName} · <span className="font-mono">{c.caseNumber}</span>
                      </div>
                    </Td>
                    <Td className="hidden max-w-0 xl:table-cell">
                      <div className="truncate text-ink-secondary">{CATEGORY_LABEL[c.category]}</div>
                      {c.categoryNeedsReview && <div className="text-xs font-medium text-amber-800">Confirm category</div>}
                    </Td>
                    <Td>
                      {c.category === 'GENERAL_ENQUIRY' ? (
                        <span className="text-ink-muted">None needed</span>
                      ) : c.requirementsOutstanding ? (
                        <Pill tone="amber">Outstanding</Pill>
                      ) : (
                        <Pill tone="emerald">Complete</Pill>
                      )}
                    </Td>
                    <Td>
                      {c.status === 'NEW' ? (
                        <span className="text-ink-secondary">New</span>
                      ) : (
                        <CaseStatusBadge status={STATUS_LABEL[c.status] as StatusLabel} />
                      )}
                    </Td>
                    <Td className="text-right text-ink-secondary tnum">
                      {/* Above the row link, so the full date shows on hover. */}
                      <span className="relative z-[1]" title={formatCaseDate(c.receivedAt ?? c.createdAt)}>
                        {formatRelative(c.receivedAt ?? c.createdAt)}
                      </span>
                    </Td>
                  </Tr>
                ))}
                {loading &&
                  items.length === 0 &&
                  Array.from({ length: 6 }, (_, i) => (
                    <tr key={i} className="h-12 border-b border-line-subtle" aria-hidden>
                      <td colSpan={6} className="px-3">
                        <div className="h-3 w-full animate-pulse rounded bg-slate-100" />
                      </td>
                    </tr>
                  ))}
                {!loading && items.length === 0 && (
                  <tr>
                    <td colSpan={6} className="px-6 py-12 text-center">
                      <p className="text-[13px] font-semibold text-ink">
                        {filtered ? 'Nothing matches' : `No ${VIEW_LABEL[view].toLowerCase()} cases`}
                      </p>
                      <p className="mt-1 text-[13px] text-ink-secondary">{filtered ? VIEW_EMPTY.ALL : VIEW_EMPTY[view]}</p>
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
