import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { ArrowRight, Ban, Building2, Gavel, IdCard, PencilLine, PiggyBank, Plus, RotateCw, ShieldCheck, Wallet } from 'lucide-react';
import { API_MODE } from '@/api/http';
import { accountManagement } from '@/api/accountManagement';
import { clientManagement } from '@/api/clientManagement';
import type { Account, AccountPage, Client, ClientActivity, VerificationFailureReason, VerificationStatus } from '@/api/types';
import { useCurrentUser } from '@/auth/session';
import { AuditRecordChanges } from '@/components/audit/AuditRecord';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, OutcomePill, Pill } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, DataRow, MetricCard, PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/Field';
import { CopyId, EmptyState, ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { Tabs } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { canWriteClients } from '@/lib/access';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { formatAmount, formatDate, formatDateTime, shortId } from '@/lib/format';
import { isNricFormat, normalizeNric } from '@/lib/nric';
import { TransactionPanel } from '@/pages/transactions/TransactionPanel';
import { genderLabel } from './shared';

type Tab = 'accounts' | 'profile' | 'transactions' | 'activity';

const VERIFICATION_LABEL: Record<VerificationStatus, string> = {
  UNVERIFIED: 'Unverified',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};

function failureText(reason: VerificationFailureReason | null) {
  return reason === 'NRIC_CHECKSUM_INVALID' ? 'has an invalid check letter' : 'does not match the date of birth on file';
}

function age(dob: string) {
  const d = new Date(dob);
  const now = new Date();
  let years = now.getFullYear() - d.getFullYear();
  if (now < new Date(now.getFullYear(), d.getMonth(), d.getDate())) years--;
  return years;
}

export function ClientDetailPage() {
  const { clientId = '' } = useParams();
  const canWrite = canWriteClients(useCurrentUser().role);
  const [tab, setTab] = useState<Tab>('accounts');
  const [verifyOpen, setVerifyOpen] = useState(false);

  const client = useQuery({ queryKey: ['clients', clientId], queryFn: () => clientManagement.get(clientId) });
  const accounts = useQuery({
    queryKey: ['accounts', clientId, 'list', 0],
    queryFn: () => accountManagement.listForClient(clientId, 0, 100),
    enabled: client.isSuccess,
  });

  if (client.isPending) return <PageSkeleton />;
  if (client.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={client.error} onRetry={() => void client.refetch()} />
        <Link to="/app/clients" className="mt-4 inline-block text-[13px] font-medium text-ink-secondary hover:text-ink">
          ← Back to registry
        </Link>
      </>
    );
  }

  const c = client.data;
  const approved = c.verificationStatus === 'APPROVED';
  const rejected = c.verificationStatus === 'REJECTED';
  const eligibleForAccounts = approved && c.lifecycle === 'ACTIVE';
  const accountCount = accounts.data?.totalElements;

  return (
    <>
      <TopBar
        crumbs={[
          { label: 'Clients', to: '/app/clients' },
          {
            label: (
              <span className="flex items-center gap-2">
                {c.firstName} {c.lastName}
                <Chip>{shortId(c.clientId, 'CLI-SG-').toUpperCase()}</Chip>
              </span>
            ),
          },
        ]}
        actions={
          canWrite && (
            <>
              <ButtonLink
                to={`/app/clients/${c.clientId}/edit`}
                icon={<PencilLine className="size-3.5" />}
                className="hidden sm:inline-flex"
              >
                Edit client
              </ButtonLink>
              <ButtonLink to={`/app/cases?client=${c.clientId}`} className="hidden sm:inline-flex">
                Analyse NRIC
              </ButtonLink>
              {approved ? (
                <ButtonLink
                  to={`/app/clients/${c.clientId}/accounts/new`}
                  variant="primary"
                  icon={<Plus className="size-3.5" />}
                  aria-disabled={!eligibleForAccounts}
                  className={eligibleForAccounts ? '' : 'pointer-events-none opacity-50'}
                >
                  Open account
                </ButtonLink>
              ) : (
                <Button variant="primary" icon={<ShieldCheck className="size-3.5" />} onClick={() => setVerifyOpen(true)}>
                  Verify client
                </Button>
              )}
            </>
          )
        }
      />

      <PageHeader
        title={`${c.firstName} ${c.lastName}`}
        badges={
          <Pill tone={c.lifecycle === 'ACTIVE' ? 'emerald' : 'slate'}>
            {c.lifecycle} / {VERIFICATION_LABEL[c.verificationStatus]}
          </Pill>
        }
        description={
          <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
            Individual client · Legal entity {c.legalEntityId}
            <span className="text-ink-muted">·</span>
            <span className="flex items-center gap-1">
              UUID: <CopyId id={c.clientId} chip={false} />
            </span>
          </span>
        }
      />

      {!canWrite && (
        <div className="mb-6">
          <Notice>Read-only administrator access. Client changes are handled by the assigned Agent.</Notice>
        </div>
      )}
      {canWrite && !approved && (
        <div className="mb-6">
          <Notice tone={rejected ? 'rose' : 'amber'} icon={<ShieldCheck className="size-4" />}>
            <p className="font-semibold">{rejected ? 'Identity verification rejected' : 'Onboarding verification outstanding'}</p>
            <p className="mt-0.5">
              {rejected
                ? `The NRIC presented (${c.nricMasked}) ${failureText(c.verificationFailureReason)}. The client has been notified by email. Verify again with the correct NRIC to activate the profile.`
                : 'Review the client’s NRIC and profile before approving onboarding. Accounts can only be opened for active, approved clients.'}
            </p>
            <Button size="sm" variant="warning" className="mt-2" onClick={() => setVerifyOpen(true)}>
              Review and verify
            </Button>
          </Notice>
        </div>
      )}

      <div className="mb-8 grid gap-6 border-y border-line py-6 md:grid-cols-3 md:gap-0 md:divide-x md:divide-line">
        <MetricCard eyebrow="Personal details" icon={<IdCard className="size-4" />}>
          <p className="mb-3 text-[15px] font-semibold text-ink">{genderLabel(c.gender)}</p>
          <dl className="border-t border-line-subtle pt-2">
            <DataRow label="Date of birth">
              <span className="font-mono text-xs tnum">
                {formatDate(c.dateOfBirth)} · {age(c.dateOfBirth)}y
              </span>
            </DataRow>
            <DataRow label="Phone">
              <span className="font-mono text-xs tnum">{c.phoneNumber}</span>
            </DataRow>
          </dl>
        </MetricCard>

        <MetricCard eyebrow="Accounts" icon={<Wallet className="size-4" />}>
          <p className="mb-3 flex items-baseline gap-2">
            <span className="font-mono text-2xl font-semibold text-ink tnum">{accountCount ?? '–'}</span>
            <span className="font-mono text-[13px] text-ink-secondary">records</span>
          </p>
          <dl className="border-t border-line-subtle pt-2">
            <DataRow label="Base currency">
              <Pill tone="sky" dot={false}>
                SGD (S$)
              </Pill>
            </DataRow>
            <DataRow label="Eligibility">{eligibleForAccounts ? 'Eligible to open' : 'Needs verification'}</DataRow>
          </dl>
        </MetricCard>

        <MetricCard eyebrow="Record details" icon={<Building2 className="size-4" />}>
          <p className="mb-3 text-[15px] font-semibold text-ink">{canWrite ? 'Owned by you' : 'Assigned Agent'}</p>
          <dl className="border-t border-line-subtle pt-2">
            {!canWrite && (
              <DataRow label="Agent ID">
                <CopyId id={c.owningAgentId} />
              </DataRow>
            )}
            <DataRow label="Created">
              <span className="font-mono text-xs tnum">{formatDateTime(c.createdAt)}</span>
            </DataRow>
            <DataRow label="Last updated">
              <span className="font-mono text-xs tnum">{formatDateTime(c.updatedAt)}</span>
            </DataRow>
          </dl>
        </MetricCard>
      </div>

      <Tabs
        label="Client sections"
        value={tab}
        onChange={setTab}
        options={[
          { value: 'accounts', label: 'Accounts', count: accountCount },
          { value: 'profile', label: 'Profile' },
          { value: 'transactions', label: 'Transactions' },
          { value: 'activity', label: 'Activity' },
        ]}
      />
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`} className="mt-4">
        {tab === 'accounts' && <AccountsPanel client={c} accounts={accounts} eligible={eligibleForAccounts} canWrite={canWrite} />}
        {tab === 'profile' && <ProfilePanel client={c} canWrite={canWrite} />}
        {tab === 'transactions' && <TransactionPanel scope={{ kind: 'client', id: c.clientId }} />}
        {tab === 'activity' && <ActivityPanel clientId={c.clientId} />}
      </div>

      {canWrite && <GovernanceCard client={c} accountCount={accountCount} />}

      {canWrite && <VerifyDialog client={c} open={verifyOpen} onClose={() => setVerifyOpen(false)} />}
    </>
  );
}

function AccountsPanel({
  client,
  accounts,
  eligible,
  canWrite,
}: {
  client: Client;
  accounts: UseQueryResult<AccountPage>;
  eligible: boolean;
  canWrite: boolean;
}) {
  const icon = (type: string) => {
    const t = type.toLowerCase();
    if (t.includes('saving')) return <PiggyBank className="size-4 text-ink-muted" aria-hidden />;
    if (t.includes('deposit')) return <Wallet className="size-4 text-ink-muted" aria-hidden />;
    return <Building2 className="size-4 text-ink-muted" aria-hidden />;
  };
  const columns: Column<Account>[] = [
    {
      key: 'type',
      header: 'Account Type',
      hideOnCard: true,
      cell: (a) => (
        <span className="flex items-center gap-2.5 font-medium whitespace-nowrap text-ink">
          {icon(a.accountType)}
          {a.accountType}
        </span>
      ),
    },
    {
      key: 'id',
      header: 'Account Ref',
      cell: (a) => <span className="font-mono text-xs tnum">•••• {a.accountId.replace(/-/g, '').slice(-4).toUpperCase()}</span>,
    },
    { key: 'branch', header: 'Branch Code', cell: (a) => <span className="font-mono text-xs">{a.branchId}</span> },
    {
      key: 'status',
      header: 'Status',
      cell: (a) => (
        <Pill tone={a.accountStatus === 'Active' ? 'emerald' : 'slate'} mono={false}>
          {a.accountStatus}
        </Pill>
      ),
    },
    { key: 'currency', header: 'Currency', cell: (a) => <span className="font-mono text-xs font-semibold text-ink">{a.currency}</span> },
    {
      key: 'deposit',
      header: 'Initial Deposit',
      align: 'right',
      cell: (a) => <span className="font-mono text-xs tnum">{formatAmount(a.initialDeposit, a.currency)}</span>,
    },
    { key: 'opened', header: 'Opening Date', cell: (a) => <span className="font-mono text-xs tnum">{formatDate(a.openingDate)}</span> },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      hideOnCard: true,
      cell: (a) => (
        <ButtonLink to={`/app/accounts/${a.accountId}`} size="sm">
          {canWrite ? 'Manage' : 'View'} <ArrowRight className="size-3" aria-hidden />
        </ButtonLink>
      ),
    },
  ];

  if (accounts.isError) return <ErrorPanel error={accounts.error} onRetry={() => void accounts.refetch()} />;
  const rows = accounts.data?.items ?? [];
  return (
    <DataTable
      caption={`Accounts for ${client.firstName} ${client.lastName}`}
      columns={columns}
      rows={rows}
      rowKey={(a) => a.accountId}
      loading={accounts.isPending}
      cardTitle={(a) => (
        <span className="flex items-center gap-2 font-medium text-ink">
          {icon(a.accountType)}
          {a.accountType}
        </span>
      )}
      cardAction={(a) => (
        <ButtonLink to={`/app/accounts/${a.accountId}`} size="sm">
          {canWrite ? 'Manage' : 'View'}
        </ButtonLink>
      )}
      empty={
        <EmptyState
          title="No account records"
          message={
            !canWrite
              ? 'No account records are available for this client.'
              : eligible
                ? 'Open the first account record for this client.'
                : 'Verify this client before opening accounts.'
          }
          action={
            canWrite &&
            eligible && (
              <ButtonLink to={`/app/clients/${client.clientId}/accounts/new`} variant="primary" icon={<Plus className="size-3.5" />}>
                Open account
              </ButtonLink>
            )
          }
        />
      }
      footer={
        rows.length > 0 && (
          <div className="flex flex-wrap justify-between gap-2 border-t border-slate-200 bg-slate-50/50 px-4 py-2.5 font-mono text-[11px] text-ink-legal">
            <span>
              Showing {rows.length} account record{rows.length === 1 ? '' : 's'} • Records only, no balances or transactions
            </span>
            <span>Currency: SGD</span>
          </div>
        )
      }
    />
  );
}

function ProfilePanel({ client: c, canWrite }: { client: Client; canWrite: boolean }) {
  const rows: Array<[string, string, boolean?]> = [
    ['First name', c.firstName],
    ['Last name', c.lastName],
    ['Date of birth', formatDate(c.dateOfBirth), true],
    ['Gender', genderLabel(c.gender)],
    ['Email', c.email, true],
    ['Phone', c.phoneNumber, true],
    ['Address', c.address],
    ['City', c.city],
    ['State', c.state],
    ['Country', c.country],
    ['Postal code', c.postalCode, true],
    ['Verification', VERIFICATION_LABEL[c.verificationStatus]],
    ['NRIC presented', c.nricMasked ?? '–', true],
  ];
  return (
    <Card className="p-5">
      <dl className="grid gap-x-10 gap-y-3 sm:grid-cols-2">
        {rows.map(([label, value, mono]) => (
          <div key={label} className="flex justify-between gap-4 border-b border-line-subtle pb-2 text-[13px]">
            <dt className="text-ink-secondary">{label}</dt>
            <dd className={`text-right font-medium text-ink ${mono ? 'font-mono text-xs tnum' : ''}`}>{value}</dd>
          </div>
        ))}
      </dl>
      {canWrite && (
        <div className="mt-4 flex justify-end">
          <ButtonLink to={`/app/clients/${c.clientId}/edit`} size="sm" icon={<PencilLine className="size-3" />}>
            Edit profile
          </ButtonLink>
        </div>
      )}
    </Card>
  );
}

function ActivityPanel({ clientId }: { clientId: string }) {
  const [page, setPage] = useState(0);
  const user = useCurrentUser();
  const activity = useQuery({
    queryKey: ['clients', clientId, 'activity', page],
    queryFn: () => clientManagement.activity(clientId, page, 10),
  });
  const columns: Column<ClientActivity>[] = [
    {
      key: 'time',
      header: 'Timestamp (SGT)',
      hideOnCard: true,
      cell: (a) => <span className="font-mono text-xs text-ink-muted tnum">{formatDateTime(a.occurredAt)}</span>,
    },
    { key: 'action', header: 'Action', cell: (a) => <span className="font-mono text-xs font-semibold text-ink">{a.action}</span> },
    { key: 'description', header: 'Description', cell: (a) => a.description },
    { key: 'changes', header: 'Changes', cell: (a) => <AuditRecordChanges record={a.auditRecord} /> },
    { key: 'outcome', header: 'Outcome', cell: (a) => <OutcomePill outcome={a.outcome} /> },
    {
      key: 'actor',
      header: 'Actor',
      cell: (a) => (a.actorId === user.id ? <span className="font-medium text-ink">You</span> : <CopyId id={a.actorId} prefix="usr_" />),
    },
    { key: 'correlation', header: 'Correlation', cell: (a) => (a.correlationId ? <CopyId id={a.correlationId} chip={false} /> : '—') },
  ];
  if (activity.isError) return <ErrorPanel error={activity.error} onRetry={() => void activity.refetch()} />;
  const data = activity.data;
  return (
    <DataTable
      caption="Client activity"
      columns={columns}
      rows={data?.items ?? []}
      rowKey={(a) => a.eventId}
      loading={activity.isPending}
      cardTitle={(a) => <span className="font-mono text-xs text-ink-muted">{formatDateTime(a.occurredAt)}</span>}
      empty={<EmptyState title="No activity yet" message="Every create, view, update and verification of this client will appear here." />}
      footer={
        data && data.page.totalElements > 0 ? (
          <Pagination
            noun="events"
            page={data.page.page}
            size={data.page.size}
            totalPages={data.page.totalPages}
            totalItems={data.page.totalElements}
            onPage={setPage}
          />
        ) : null
      }
    />
  );
}

function VerifyDialog({ client, open, onClose }: { client: Client; open: boolean; onClose: () => void }) {
  const [nric, setNric] = useState('');
  const [touched, setTouched] = useState(false);
  const queryClient = useQueryClient();
  const toast = useToast();
  const name = `${client.firstName} ${client.lastName}`;
  const verify = useMutation({
    mutationFn: () => clientManagement.verify(client.clientId, normalizeNric(nric), client.recordVersion),
    onSuccess: (updated) => {
      queryClient.setQueryData(['clients', client.clientId], updated);
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(
        updated.verificationStatus === 'APPROVED'
          ? `${name} verified and activated.`
          : `Verification rejected: the NRIC ${failureText(updated.verificationFailureReason)}. ${client.firstName} has been notified.`,
      );
      close();
    },
  });
  const close = () => {
    setNric('');
    setTouched(false);
    verify.reset();
    onClose();
  };
  const stale = isCode(verify.error, 'stale-version');
  const formatOk = isNricFormat(nric);
  const nricError =
    fieldErrorMap(verify.error).nric ??
    (touched && !formatOk ? 'Enter an NRIC starting with S or T, followed by seven digits and a letter.' : undefined);

  return (
    <Dialog
      open={open}
      onClose={close}
      title={`Verify ${name}`}
      description={
        API_MODE === 'mock'
          ? 'Demo verification checks a sample NRIC against the profile. Use fictional details only.'
          : 'Confirm that you have reviewed the original NRIC and client profile. Approval activates the client and records the verification decision.'
      }
      footer={
        <>
          <Button onClick={close}>Cancel</Button>
          {stale ? (
            <Button
              variant="primary"
              icon={<RotateCw className="size-3.5" />}
              onClick={async () => {
                await queryClient.invalidateQueries({ queryKey: ['clients', client.clientId] });
                verify.reset();
              }}
            >
              Reload latest profile
            </Button>
          ) : (
            <Button
              variant="primary"
              disabled={API_MODE === 'mock' && !formatOk}
              loading={verify.isPending}
              onClick={() => verify.mutate()}
            >
              {API_MODE === 'mock' ? 'Check NRIC' : 'Approve verification'}
            </Button>
          )}
        </>
      }
    >
      <dl className="mb-4 rounded-lg border border-line bg-slate-50 px-4 py-2">
        <DataRow label="Name">
          {client.firstName} {client.lastName}
        </DataRow>
        <DataRow label="Date of birth">
          <span className="font-mono text-xs">{formatDate(client.dateOfBirth)}</span>
        </DataRow>
        <DataRow label="Email">
          <span className="font-mono text-xs">{client.email}</span>
        </DataRow>
        <DataRow label="Phone">
          <span className="font-mono text-xs">{client.phoneNumber}</span>
        </DataRow>
        <DataRow label="Address">
          {client.address}, {client.postalCode}
        </DataRow>
      </dl>
      {verify.error != null && <ErrorPanel error={verify.error} className="mb-4" />}
      {API_MODE === 'mock' && (
        <TextField
          label="NRIC"
          mono
          value={nric}
          onChange={(e) => setNric(e.target.value.toUpperCase())}
          onBlur={() => setTouched(true)}
          maxLength={9}
          autoComplete="off"
          spellCheck={false}
          placeholder="S1234567D"
          error={nricError}
          hint="Use a fictional NRIC for this demo."
        />
      )}
    </Dialog>
  );
}

function GovernanceCard({ client, accountCount }: { client: Client; accountCount?: number }) {
  const [open, setOpen] = useState(false);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const name = `${client.firstName} ${client.lastName}`;
  const remove = useMutation({
    mutationFn: () => clientManagement.remove(client.clientId),
    onSuccess: () => {
      queryClient.removeQueries({ queryKey: ['clients', client.clientId] });
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(`${name} was deleted.`);
      navigate('/app/clients');
    },
  });
  const blockedByAccounts = (accountCount ?? 0) > 0;
  const blockedByLifecycle = client.lifecycle !== 'ACTIVE';

  return (
    <Card className="mt-8 p-5">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="max-w-2xl">
          <h2 className="flex flex-wrap items-center gap-2 text-sm font-semibold text-ink">
            <Gavel className="size-4 text-rose-600" aria-hidden />
            Client Record Governance
            <Pill tone="amber" dot={false} mono>
              Soft delete only
            </Pill>
          </h2>
          <p className="mt-1.5 text-[13px] text-ink-secondary">
            Deleting is a soft delete: the record and its history stay in the database, but the client is removed from every view and cannot
            be edited again. It is allowed only for active clients with no account records, and is refused while an account opening is in
            flight.
          </p>
          <p className="mt-2 font-mono text-[11px] text-ink-legal">
            Client UUID: <span className="text-ink">{shortId(client.clientId, 'cli_')}</span> • Version v{client.recordVersion}
          </p>
        </div>
        <Button
          variant="danger"
          icon={<Ban className="size-3.5" />}
          onClick={() => setOpen(true)}
          disabled={blockedByLifecycle}
          title={blockedByLifecycle ? 'Only active clients can be deleted' : undefined}
        >
          Delete Client Record
        </Button>
      </div>

      <Dialog
        open={open}
        onClose={() => {
          remove.reset();
          setOpen(false);
        }}
        tone="danger"
        title={`Delete ${name}?`}
        description="The client is removed from every view and can no longer be edited. The record is retained in the database for audit."
        footer={
          <>
            <Button onClick={() => setOpen(false)}>Keep client</Button>
            <Button
              variant="danger"
              className="border-rose-600 bg-rose-600 text-white hover:bg-rose-700"
              disabled={blockedByAccounts}
              loading={remove.isPending}
              onClick={() => remove.mutate()}
            >
              Delete client
            </Button>
          </>
        }
      >
        {blockedByAccounts ? (
          <Notice tone="amber">
            {name} still has {accountCount} account record{accountCount === 1 ? '' : 's'}. Delete each account from its Manage page first,
            then return here.
          </Notice>
        ) : (
          <p className="text-[13px] text-ink-secondary">
            The client is emailed a deletion notice and the audit trail is retained. If Account Management is unavailable, deletion is
            refused and nothing changes.
          </p>
        )}
        {remove.error != null && <ErrorPanel error={remove.error} className="mt-4" />}
      </Dialog>
    </Card>
  );
}
