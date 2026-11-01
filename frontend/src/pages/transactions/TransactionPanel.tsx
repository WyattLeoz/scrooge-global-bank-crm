import { useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { ArrowDownLeft, ArrowUpRight, Search } from 'lucide-react';
import { transactionManagement, type TransactionQuery } from '@/api/transaction-management';
import type { TransactionResponse, TransactionStatus, TransactionType } from '@/api/schema';
import { Chip, Pill, statusLabel, transactionStatusTone } from '@/components/ui/Badge';
import { ButtonLink } from '@/components/ui/Button';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { SelectField, TextField } from '@/components/ui/Field';
import { CopyId, EmptyState, ErrorPanel } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatAmount, formatDateTime } from '@/lib/format';

export type TransactionScope = { kind: 'client' | 'account'; id: string };

const STATUS_OPTIONS = [
  { value: '', label: 'All statuses' },
  { value: 'COMPLETED', label: 'Completed' },
  { value: 'PENDING', label: 'Pending' },
  { value: 'FAILED', label: 'Failed' },
];

const TYPE_OPTIONS = [
  { value: '', label: 'All types' },
  { value: 'DEPOSIT', label: 'Deposit' },
  { value: 'WITHDRAWAL', label: 'Withdrawal' },
];

const SIZE_OPTIONS = [20, 50, 100].map((n) => ({ value: String(n), label: `${n} rows` }));

/** Read-only transaction history with exactly the filters the contract supports. */
export function TransactionPanel({ scope }: { scope: TransactionScope }) {
  const [status, setStatus] = useState('');
  const [type, setType] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [transactionId, setTransactionId] = useState('');
  const [sortDesc, setSortDesc] = useState(true);
  const [size, setSize] = useState(50);
  const [page, setPage] = useState(0);

  const query: TransactionQuery = {
    page,
    size,
    sort: `occurredAt,${sortDesc ? 'desc' : 'asc'}`,
    status: (status || undefined) as TransactionStatus | undefined,
    type: (type || undefined) as TransactionType | undefined,
    from: from ? new Date(from).toISOString() : undefined,
    to: to ? new Date(to).toISOString() : undefined,
    transactionId: transactionId.trim() || undefined,
  };

  const list = useQuery({
    queryKey: ['transactions', scope.kind, scope.id, query],
    queryFn: () =>
      scope.kind === 'client'
        ? transactionManagement.listForClient(scope.id, query)
        : transactionManagement.listForAccount(scope.id, query),
    placeholderData: keepPreviousData,
  });

  const reset = (fn: () => void) => {
    fn();
    setPage(0);
  };

  const columns: Column<TransactionResponse>[] = [
    {
      key: 'id',
      header: 'Transaction',
      hideOnCard: true,
      cell: (t) => (
        <Link to={`/app/transactions/${t.transactionId}`} className="group flex min-w-0 items-center gap-2.5">
          <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-lg border border-line bg-slate-50 text-ink-secondary">
            {t.type === 'DEPOSIT' ? <ArrowDownLeft className="size-3.5" aria-hidden /> : <ArrowUpRight className="size-3.5" aria-hidden />}
          </span>
          <span className="min-w-0">
            <span className="block font-mono text-xs font-semibold text-ink group-hover:underline">{t.transactionId.slice(0, 8)}…</span>
            <span className="block text-[11px] text-ink-muted">{statusLabel(t.type)}</span>
          </span>
        </Link>
      ),
    },
    {
      key: 'amount',
      header: 'Amount',
      align: 'right',
      cell: (t) => (
        <span className="font-mono text-xs font-semibold text-ink tnum">
          {t.type === 'DEPOSIT' ? '+ ' : '− '}
          {formatAmount(t.amount, t.currency)}
        </span>
      ),
    },
    { key: 'status', header: 'Status', cell: (t) => <Pill tone={transactionStatusTone(t.status)}>{statusLabel(t.status)}</Pill> },
    { key: 'occurred', header: 'Occurred', cell: (t) => <span className="font-mono text-xs tnum">{formatDateTime(t.occurredAt)}</span> },
    {
      key: 'source',
      header: 'Source',
      hideBelow: 'xl',
      cell: (t) => (
        <span className="flex items-center gap-1.5">
          <Chip>{t.sourceSystem}</Chip>
        </span>
      ),
    },
    {
      key: 'actions',
      header: '',
      align: 'right',
      hideOnCard: true,
      cell: (t) => (
        <ButtonLink to={`/app/transactions/${t.transactionId}`} size="sm">
          View
        </ButtonLink>
      ),
    },
  ];

  const data = list.data;
  return (
    <div className="space-y-4">
      <div className="grid gap-3 rounded-lg border border-line bg-white p-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6">
        <SelectField label="Status" value={status} onChange={(e) => reset(() => setStatus(e.target.value))} options={STATUS_OPTIONS} />
        <SelectField label="Type" value={type} onChange={(e) => reset(() => setType(e.target.value))} options={TYPE_OPTIONS} />
        <TextField label="From" type="date" value={from} mono onChange={(e) => reset(() => setFrom(e.target.value))} />
        <TextField label="To" type="date" value={to} mono onChange={(e) => reset(() => setTo(e.target.value))} />
        <TextField
          label="Transaction ID"
          value={transactionId}
          mono
          placeholder="UUID"
          onChange={(e) => reset(() => setTransactionId(e.target.value))}
        />
        <div className="flex items-end gap-3">
          <SelectField
            label="Page size"
            value={String(size)}
            onChange={(e) => reset(() => setSize(Number(e.target.value)))}
            options={SIZE_OPTIONS}
          />
          <button
            type="button"
            onClick={() => reset(() => setSortDesc((v) => !v))}
            className="mb-0.5 inline-flex h-9 shrink-0 items-center gap-1.5 rounded-md border border-line bg-white px-3 text-xs font-medium text-ink shadow-[0_1px_2px_rgb(0_0_0/0.04)] transition-colors hover:bg-slate-50"
            title="Toggle occurred-at sort order"
          >
            <Search className="size-3.5" aria-hidden />
            {sortDesc ? 'Newest' : 'Oldest'}
          </button>
        </div>
      </div>

      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="Transactions"
          columns={columns}
          rows={data?.items ?? []}
          rowKey={(t) => t.transactionId}
          loading={list.isPending}
          cardTitle={(t) => (
            <span className="font-mono text-xs font-semibold text-ink">
              {t.type === 'DEPOSIT' ? '+ ' : '− '}
              {formatAmount(t.amount, t.currency)}
            </span>
          )}
          cardAction={(t) => (
            <ButtonLink to={`/app/transactions/${t.transactionId}`} size="sm">
              View
            </ButtonLink>
          )}
          empty={<EmptyState title="No transactions" message="No imported transactions match the selected filters." />}
          footer={
            data && data.page.totalElements > 0 ? (
              <Pagination
                noun="transactions"
                page={data.page.page}
                size={data.page.size}
                totalPages={data.page.totalPages}
                totalItems={data.page.totalElements}
                onPage={setPage}
              />
            ) : null
          }
        />
      )}
      {transactionId && (
        <p className="text-[11px] text-ink-legal">
          Filtering by transaction ID within this scope. Full UUID: <CopyId id={transactionId} chip={false} />
        </p>
      )}
    </div>
  );
}
