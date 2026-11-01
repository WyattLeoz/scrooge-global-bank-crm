import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowDownLeft, ArrowUpRight } from 'lucide-react';
import { transactionManagement } from '@/api/transaction-management';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, Pill, statusLabel, transactionStatusTone } from '@/components/ui/Badge';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { CopyId, ErrorPanel, PageSkeleton } from '@/components/ui/misc';
import { formatAmount, formatDateTime } from '@/lib/format';

export function TransactionDetailPage() {
  const { transactionId = '' } = useParams();
  const transaction = useQuery({ queryKey: ['transaction', transactionId], queryFn: () => transactionManagement.get(transactionId) });

  if (transaction.isPending) return <PageSkeleton />;
  if (transaction.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Transaction unavailable' }]} />
        <ErrorPanel error={transaction.error} onRetry={() => void transaction.refetch()} />
      </>
    );
  }

  const t = transaction.data;
  const incoming = t.type === 'DEPOSIT';

  return (
    <>
      <TopBar crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Transaction' }]} />
      <PageHeader
        title={
          <span className="flex items-center gap-2">
            {incoming ? (
              <ArrowDownLeft className="size-5 text-emerald-600" aria-hidden />
            ) : (
              <ArrowUpRight className="size-5 text-rose-600" aria-hidden />
            )}
            {statusLabel(t.type)}
          </span>
        }
        badges={
          <>
            <Pill tone={transactionStatusTone(t.status)}>{statusLabel(t.status)}</Pill>
            <Chip>{t.sourceSystem}</Chip>
          </>
        }
        description={
          <span className="flex items-center gap-1">
            Transaction ID <CopyId id={t.transactionId} chip={false} />
          </span>
        }
      />

      <div className="grid max-w-4xl grid-cols-1 gap-4 md:grid-cols-2">
        <Card className="p-5">
          <h2 className="eyebrow mb-3">Amount</h2>
          <p className="font-mono text-2xl font-semibold text-ink tnum">
            {incoming ? '+ ' : '− '}
            {formatAmount(t.amount, t.currency)}
          </p>
          <dl className="mt-3 border-t border-line-subtle pt-2">
            <DataRow label="Currency">
              <span className="font-mono text-xs font-semibold">{t.currency}</span>
            </DataRow>
            <DataRow label="Direction">{incoming ? 'Deposit (credit)' : 'Withdrawal (debit)'}</DataRow>
          </dl>
          <p className="mt-3 text-[11px] text-ink-legal">
            The stored amount is always positive; direction comes from the transaction type.
          </p>
        </Card>

        <Card className="p-5">
          <h2 className="eyebrow mb-3">Timestamps</h2>
          <dl>
            <DataRow label="Occurred at">
              <span className="font-mono text-xs tnum">{formatDateTime(t.occurredAt)}</span>
            </DataRow>
            <DataRow label="Source updated">
              <span className="font-mono text-xs tnum">{t.sourceUpdatedAt ? formatDateTime(t.sourceUpdatedAt) : '—'}</span>
            </DataRow>
            <DataRow label="Imported at">
              <span className="font-mono text-xs tnum">{formatDateTime(t.importedAt)}</span>
            </DataRow>
          </dl>
        </Card>

        <Card className="p-5">
          <h2 className="eyebrow mb-3">Source identifiers</h2>
          <dl>
            <DataRow label="Bank transaction ID">
              <span className="font-mono text-xs">{t.bankTransactionId}</span>
            </DataRow>
            <DataRow label="Source system">
              <span className="font-mono text-xs">{t.sourceSystem}</span>
            </DataRow>
          </dl>
        </Card>

        <Card className="p-5">
          <h2 className="eyebrow mb-3">Links</h2>
          <dl>
            <DataRow label="Client">
              <Link to={`/app/clients/${t.clientId}`} className="hover:underline">
                <CopyId id={t.clientId} prefix="cli_" />
              </Link>
            </DataRow>
            <DataRow label="Account">
              <Link to={`/app/accounts/${t.accountId}`} className="hover:underline">
                <CopyId id={t.accountId} prefix="acct_" />
              </Link>
            </DataRow>
          </dl>
        </Card>
      </div>
    </>
  );
}
