import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Ban, Landmark } from 'lucide-react';
import { useCurrentUser } from '@/auth/session';
import { canWriteClients } from '@/lib/access';
import { accountManagement } from '@/api/accountManagement';
import { ApiError } from '@/api/http';
import { clientManagement } from '@/api/clientManagement';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, Pill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { CopyId, ErrorPanel, PageSkeleton } from '@/components/ui/misc';
import { Tabs } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { formatAmount, formatDate, formatDateTime } from '@/lib/format';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import { TransactionPanel } from '@/pages/transactions/TransactionPanel';

type Tab = 'details' | 'transactions';

export function AccountDetailPage() {
  const canWrite = canWriteClients(useCurrentUser().role);
  const { accountId = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const idempotency = useIdempotencyKey();
  const [confirming, setConfirming] = useState(false);
  const [tab, setTab] = useState<Tab>('details');

  const account = useQuery({ queryKey: ['account', accountId], queryFn: () => accountManagement.get(accountId) });
  const clientId = account.data?.clientId;
  const client = useQuery({
    queryKey: ['clients', clientId],
    queryFn: () => clientManagement.get(clientId!),
    enabled: Boolean(clientId),
  });

  const remove = useMutation({
    mutationFn: () => accountManagement.remove(accountId, idempotency.current()),
    onSuccess: () => {
      idempotency.settle();
      queryClient.removeQueries({ queryKey: ['account', accountId] });
      void queryClient.invalidateQueries({ queryKey: ['accounts', clientId] });
      toast('Account record deleted.');
      navigate(`/app/clients/${clientId}`);
    },
    onError: (error) => idempotency.settle(error),
  });

  if (account.isPending) return <PageSkeleton />;
  if (account.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Account unavailable' }]} />
        <ErrorPanel error={account.error} onRetry={() => void account.refetch()} />
      </>
    );
  }

  const a = account.data;
  const clientName = client.data ? `${client.data.firstName} ${client.data.lastName}` : 'Client';

  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Clients', to: '/app/clients' },
          { label: clientName, to: `/app/clients/${a.clientId}` },
          { label: a.accountType },
        ]}
      />
      <PageHeader
        title={a.accountType}
        badges={
          <>
            <Pill tone={a.accountStatus === 'Active' ? 'emerald' : 'slate'}>{a.accountStatus}</Pill>
            <Chip>{a.branchId}</Chip>
          </>
        }
        description={
          <span className="flex items-center gap-1">
            Account ID <CopyId id={a.accountId} chip={false} />
          </span>
        }
      />

      <Tabs
        label="Account sections"
        value={tab}
        onChange={setTab}
        options={[
          { value: 'details', label: 'Details' },
          { value: 'transactions', label: 'Transactions' },
        ]}
      />
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`} className="mt-4">
        {tab === 'details' ? (
          <>
            <div className="grid max-w-4xl gap-4 md:grid-cols-2">
              <Card className="p-5">
                <h2 className="eyebrow mb-3 flex items-center justify-between">
                  Opening record <Landmark className="size-4" aria-hidden />
                </h2>
                <dl>
                  <DataRow label="Opening date">
                    <span className="font-mono text-xs tnum">{formatDate(a.openingDate)}</span>
                  </DataRow>
                  <DataRow label="Initial deposit">
                    <span className="font-mono text-xs font-semibold tnum">{formatAmount(a.initialDeposit, a.currency)}</span>
                  </DataRow>
                  <DataRow label="Currency">
                    <span className="font-mono text-xs font-semibold">{a.currency}</span>
                  </DataRow>
                  <DataRow label="Branch">
                    <span className="font-mono text-xs">{a.branchId}</span>
                  </DataRow>
                </dl>
                <p className="mt-3 text-[11px] text-ink-legal">
                  The initial deposit is opening reference data, not a current balance. No running balance is available.
                </p>
              </Card>
              <Card className="p-5">
                <h2 className="eyebrow mb-3">Account details</h2>
                <dl>
                  <DataRow label="Client">
                    <Link to={`/app/clients/${a.clientId}`} className="hover:underline">
                      {clientName}
                    </Link>
                  </DataRow>
                  <DataRow label="Created">
                    <span className="font-mono text-xs tnum">{formatDateTime(a.createdAt)}</span>
                  </DataRow>
                  <DataRow label="Record version">
                    <span className="font-mono text-xs">v{a.recordVersion}</span>
                  </DataRow>
                  <DataRow label="Editable">No, records are immutable after opening</DataRow>
                </dl>
              </Card>
            </div>

            {canWrite && (
              <Card className="mt-8 max-w-4xl p-5">
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div className="max-w-xl">
                    <h2 className="text-sm font-semibold text-ink">Delete account record</h2>
                    <p className="mt-1 text-[13px] text-ink-secondary">
                      Accounts with linked transactions cannot be deleted. Deleted accounts are removed from your account list.
                    </p>
                  </div>
                  <Button variant="danger" icon={<Ban className="size-3.5" />} onClick={() => setConfirming(true)}>
                    Delete account
                  </Button>
                </div>
              </Card>
            )}
          </>
        ) : (
          <TransactionPanel scope={{ kind: 'account', id: a.accountId }} />
        )}
      </div>

      <Dialog
        open={canWrite && confirming}
        onClose={() => {
          remove.reset();
          setConfirming(false);
        }}
        tone="danger"
        title={`Delete ${a.accountType} for ${clientName}?`}
        description="The record will be hidden from every view and cannot be restored through the CRM."
        footer={
          <>
            <Button onClick={() => setConfirming(false)}>Keep account</Button>
            <Button
              variant="danger"
              className="border-rose-600 bg-rose-600 text-white hover:bg-rose-700 transition-colors"
              loading={remove.isPending}
              onClick={() => remove.mutate()}
            >
              {remove.error instanceof ApiError && remove.error.isUncertain ? 'Retry deletion' : 'Delete account'}
            </Button>
          </>
        }
      >
        <p className="text-[13px] text-ink-secondary">
          Branch <span className="font-mono">{a.branchId}</span>, opened {formatDate(a.openingDate)}.
        </p>
        {remove.error != null && <ErrorPanel error={remove.error} className="mt-4" />}
      </Dialog>
    </>
  );
}
