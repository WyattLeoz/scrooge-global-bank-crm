import { type MouseEvent, type ReactNode, useCallback, useEffect, useState } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom';
import { Flag, Plus, TriangleAlert } from 'lucide-react';
import gmailLogo from '@/assets/connectors/gmail.svg';
import { IconChip } from '@/components/ui/IconChip';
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
import { type DeadlineTone, deadlineLabel } from '../lib/caseDeadline';
import { formatCaseDate, useCasesApi, useMailboxApi, useMeetingSourcesApi } from '../api/useCasesApi';
import type { CaseStatus as StatusLabel } from '../types';

const PAGE_SIZE = 20;

/** Status views as tabs; the backend filters by one status, so the first tab is every case rather than only open ones. */
type View = 'ALL' | 'DUE_SOON' | 'ESCALATED' | 'FLAGGED' | 'COMPLETED';
const VIEW_LABEL: Record<View, string> = {
  ALL: 'All',
  DUE_SOON: 'Due soon',
  ESCALATED: 'Escalated',
  FLAGGED: 'Flagged by me',
  COMPLETED: 'Completed',
};
const VIEW_EMPTY: Record<View, string> = {
  ALL: 'No cases match these filters.',
  DUE_SOON: 'Open cases due within a day, or already overdue, show up here.',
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
    <div className="flex min-w-0 items-center gap-2" title={because}>
      <Pill tone={priorityTone(c.priority.rank)}>
        <span className="tnum">P{c.priority.rank}</span>
      </Pill>
      <span className="truncate text-ink">{c.priority.rule}</span>
      <span className="sr-only">, because {because}</span>
    </div>
  );
}

const DUE_TEXT: Record<DeadlineTone, string> = {
  rose: 'font-medium text-rose-700',
  amber: 'font-medium text-amber-800',
  slate: 'text-ink-secondary',
};

/** How the case stands against its deadline; a closed case shows when it came in instead. */
function DueCell({ c }: { c: CaseSummary }) {
  const due = deadlineLabel(c);
  const received = c.receivedAt ?? c.createdAt;
  if (!due) {
    return (
      <span className="text-ink-muted" title={`Received ${formatCaseDate(received)}`}>
        {formatRelative(received)}
      </span>
    );
  }
  return (
    <span className={DUE_TEXT[due.tone]} title={`${due.title}. Received ${formatCaseDate(received)}`}>
      {due.text}
    </span>
  );
}

/** The case's subject, with where it came from and whether you flagged it. */
function CaseSubject({ c }: { c: CaseSummary }) {
  return (
    <>
      {c.source === 'GMAIL' && <img src={gmailLogo} alt="From email" width={16} height={16} className="size-4 shrink-0" />}
      <span className="truncate">{c.subject || c.details}</span>
      {c.flaggedByMe && <Flag className="size-3 shrink-0 text-rose-600" aria-label="Flagged by you" />}
    </>
  );
}

function StatusCell({ c }: { c: CaseSummary }) {
  return c.status === 'NEW' ? (
    <span className="text-ink-secondary">New</span>
  ) : (
    <CaseStatusBadge status={STATUS_LABEL[c.status] as StatusLabel} />
  );
}

/**
 * Below `md` the inbox table would scroll sideways and cut off each request, so every case is a record card instead,
 * as `DataTable` does: the rule and deadline, the request, then its status and documents.
 */
function CaseCards({ items, loading, caption, empty }: { items: CaseSummary[]; loading: boolean; caption: string; empty: ReactNode }) {
  return (
    <ul className="divide-y divide-line-subtle border-y border-line md:hidden" aria-label={caption} aria-busy={loading || undefined}>
      {items.map((c) => (
        <li key={c.caseNumber}>
          <Link
            to={`/app/cases/${c.caseNumber}`}
            className="block space-y-1 px-1 py-3 text-[13px] transition-colors hover:bg-slate-50 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-slate-900"
          >
            <span className="flex items-center justify-between gap-3">
              <PriorityCell c={c} />
              <span className="shrink-0 tnum">
                <DueCell c={c} />
              </span>
            </span>
            <span className="flex min-w-0 items-center gap-1.5 font-medium text-ink">
              <CaseSubject c={c} />
            </span>
            <span className="block truncate text-xs text-ink-muted">
              {c.clientName} · <span className="font-mono">{c.caseNumber}</span>
            </span>
            <span className="flex flex-wrap items-center gap-1.5 pt-1">
              <StatusCell c={c} />
              {c.category !== 'GENERAL_ENQUIRY' && (
                <Pill tone={c.requirementsOutstanding ? 'amber' : 'emerald'}>
                  {c.requirementsOutstanding ? 'Documents outstanding' : 'Documents complete'}
                </Pill>
              )}
            </span>
          </Link>
        </li>
      ))}
      {loading &&
        items.length === 0 &&
        Array.from({ length: 4 }, (_, i) => (
          <li key={i} className="space-y-2 px-1 py-3" aria-hidden>
            <div className="h-3 w-1/3 animate-pulse rounded bg-slate-100" />
            <div className="h-3 w-3/4 animate-pulse rounded bg-slate-100" />
          </li>
        ))}
      {!loading && items.length === 0 && <li className="px-6 py-12 text-center">{empty}</li>}
    </ul>
  );
}

/** A compact, label-less filter for the toolbar; the accessible name says what it filters. */
export function FilterSelect({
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

/**
 * A click anywhere on a row opens its case. The row handles it rather than a link stretched over it with
 * `::after { position: absolute; inset: 0 }`: older Safari ignores `position: relative` on a table row, so that overlay
 * grew to cover the page and caught clicks meant for the tabs and filters above.
 */
function useOpenFromRow() {
  const navigate = useNavigate();
  return (event: MouseEvent<HTMLTableRowElement>, caseNumber: string) => {
    // The case link and any control in the row do their own thing, and selecting text is not a click to open.
    if ((event.target as Element).closest('a, button, input, select, textarea, label, summary')) return;
    if (window.getSelection()?.toString()) return;
    const path = `/app/cases/${caseNumber}`;
    if (event.metaKey || event.ctrlKey) window.open(path, '_blank', 'noopener');
    else navigate(path);
  };
}

function CaseInbox() {
  const api = useCasesApi();
  const openFromRow = useOpenFromRow();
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
      .list({
        status: statusFilter,
        category,
        flagged: view === 'FLAGGED',
        dueSoon: view === 'DUE_SOON',
        priority,
        sort,
        page: pageIndex,
        size: PAGE_SIZE,
      })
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
    Promise.all([
      total({}),
      total({ dueSoon: true }),
      total({ status: 'ESCALATED' }),
      total({ flagged: true }),
      total({ status: 'COMPLETED' }),
    ])
      .then(([ALL, DUE_SOON, ESCALATED, FLAGGED, COMPLETED]) => setCounts({ ALL, DUE_SOON, ESCALATED, FLAGGED, COMPLETED }))
      .catch(() => undefined);
  }, [api, data]);

  const items = data?.items ?? [];
  const filtered = Boolean(category || priority !== undefined || (status && !['ESCALATED', 'COMPLETED'].includes(view)));
  const empty = (
    <>
      <p className="text-[13px] font-semibold text-ink">{filtered ? 'Nothing matches' : `No ${VIEW_LABEL[view].toLowerCase()} cases`}</p>
      <p className="mt-1 text-[13px] text-ink-secondary">{filtered ? VIEW_EMPTY.ALL : VIEW_EMPTY[view]}</p>
    </>
  );
  const reset =
    <T,>(set: (value: T) => void) =>
    (value: T) => {
      set(value);
      setPageIndex(0);
    };

  return (
    <CasePageFrame>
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

      {/* On a phone the filters share an even two-column grid rather than stacking at four different widths. */}
      <div className="grid grid-cols-2 items-center gap-2 py-3 sm:flex sm:flex-wrap">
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
        {(view === 'ALL' || view === 'FLAGGED' || view === 'DUE_SOON') && (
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
        {/* Always drawn, so on a phone its row is there before the count arrives and the list below doesn't drop. */}
        <span className="col-span-2 text-right text-xs text-ink-muted tnum sm:ml-auto">
          {data ? `${data.page.totalElements} case${data.page.totalElements === 1 ? '' : 's'}` : '\u00a0'}
        </span>
      </div>

      <div id={`panel-${view}`} role="tabpanel" aria-labelledby={`tab-${view}`}>
        {error ? (
          <ErrorPanel error={error} onRetry={load} />
        ) : (
          <>
            <CaseCards items={items} loading={loading} caption={`${VIEW_LABEL[view]} cases`} empty={empty} />
            <TableContainer className="max-md:hidden">
              <table className="w-full min-w-[720px] table-fixed border-collapse text-[13px]">
                <caption className="sr-only">{VIEW_LABEL[view]} cases</caption>
                <colgroup>
                  <col className="w-[22%]" />
                  <col />
                  <col className="hidden w-[17%] xl:table-column" />
                  <col className="w-[12%]" />
                  <col className="w-[12%]" />
                  <col className="w-[11%]" />
                </colgroup>
                <THead>
                  <tr>
                    <Th>Priority</Th>
                    <Th>Request</Th>
                    <Th className="hidden xl:table-cell">Category</Th>
                    <Th>Documents</Th>
                    <Th>Status</Th>
                    <Th className="text-right">Due</Th>
                  </tr>
                </THead>
                <tbody>
                  {items.map((c) => (
                    <Tr
                      key={c.caseNumber}
                      className="h-12 cursor-pointer [&>td]:whitespace-nowrap"
                      onClick={(e) => openFromRow(e, c.caseNumber)}
                    >
                      <Td>
                        <PriorityCell c={c} />
                      </Td>
                      <Td className="max-w-0">
                        {/* The row opens the case on click; this link is the keyboard and screen-reader way in. */}
                        <Link
                          to={`/app/cases/${c.caseNumber}`}
                          className="flex min-w-0 items-center gap-1.5 rounded-sm font-medium text-ink hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-slate-900"
                        >
                          <CaseSubject c={c} />
                        </Link>
                        <div className="truncate text-xs text-ink-muted">
                          {c.clientName} · <span className="font-mono">{c.caseNumber}</span>
                        </div>
                      </Td>
                      <Td className="hidden max-w-0 xl:table-cell">
                        <div className="flex items-center gap-1.5 truncate text-ink-secondary">
                          {c.category === 'TRANSACTION_DISPUTE' && <IconChip icon={TriangleAlert} tone="orange" size="sm" />}
                          <span className="truncate">{CATEGORY_LABEL[c.category]}</span>
                        </div>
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
                        <StatusCell c={c} />
                      </Td>
                      <Td className="text-right tnum">
                        <DueCell c={c} />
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
                        {empty}
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </TableContainer>
          </>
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
