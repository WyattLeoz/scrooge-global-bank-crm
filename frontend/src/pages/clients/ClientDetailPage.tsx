import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import {
  ArrowRight,
  Ban,
  Brain,
  Building2,
  ExternalLink,
  FileText,
  IdCard,
  PencilLine,
  PiggyBank,
  Plus,
  RotateCw,
  ShieldCheck,
  Wallet,
} from 'lucide-react';
import { API_MODE } from '@/api/http';
import { accountManagement } from '@/api/accountManagement';
import { clientManagement } from '@/api/clientManagement';
import type {
  Account,
  AccountPage,
  Client,
  ClientActivity,
  ClientDocumentResponse,
  OnboardingCheckItem,
  VerificationStatus,
} from '@/api/types';
import { useCurrentUser } from '@/auth/session';
import { AuditRecordChanges } from '@/components/audit/AuditRecord';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, OutcomePill, Pill, statusLabel } from '@/components/ui/Badge';
import { arrowNudge, Button, ButtonLink } from '@/components/ui/Button';
import { Card, DataRow, MetricCard, PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { Dialog } from '@/components/ui/Dialog';
import { CopyId, EmptyState, ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { Tabs } from '@/components/ui/Tabs';
import { useToast } from '@/components/ui/Toast';
import { canWriteClients, isAdministrator } from '@/lib/access';
import { isCode } from '@/lib/errors';
import { formatAmount, formatDate, formatDateTime, shortId } from '@/lib/format';
import { TransactionPanel } from '@/pages/transactions/TransactionPanel';
import { NotesPanel, PinnedFacts, useClientNotes } from './ClientNotes';
import { ClientMemoryDialog } from '@/components/memory/ClientMemoryDialog';
import { NextMeetingBrief } from '@/components/memory/MeetingBrief';
import { genderLabel } from './shared';
import { ContactHistory } from './ContactHistory';

const TABS = ['accounts', 'notes', 'contacts', 'profile', 'documents', 'transactions', 'activity'] as const;
type Tab = (typeof TABS)[number];

const VERIFICATION_LABEL: Record<VerificationStatus, string> = {
  UNVERIFIED: 'Unverified',
  PENDING_SUBMISSION: 'Link sent (pending upload)',
  PROCESSING: 'Processing documents',
  MANUAL_REVIEW_REQUIRED: 'Manual review required',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
};

function age(dob: string) {
  const d = new Date(dob);
  const now = new Date();
  let years = now.getFullYear() - d.getFullYear();
  if (now < new Date(now.getFullYear(), d.getMonth(), d.getDate())) years--;
  return years;
}

export function ClientDetailPage() {
  const { clientId = '' } = useParams();
  const role = useCurrentUser().role;
  const canWrite = canWriteClients(role);
  // ?tab=contacts and the like open a section directly, as Client Memory's "Contact history" link does.
  const [params] = useSearchParams();
  const linked = TABS.find((t) => t === params.get('tab') && (t !== 'contacts' || canWrite));
  const [tab, setTab] = useState<Tab>(linked ?? 'accounts');
  const [verifyOpen, setVerifyOpen] = useState(false);
  const [memoryOpen, setMemoryOpen] = useState(false);
  const queryClient = useQueryClient();
  const toast = useToast();

  const [generatedToken, setGeneratedToken] = useState<string | null>(null);
  const resendLinkMutation = useMutation({
    mutationFn: () => clientManagement.resendVerificationLink(clientId),
    onSuccess: (data) => {
      if (data?.token) {
        setGeneratedToken(data.token);
      }
      toast('Verification link sent to client.');
      void queryClient.invalidateQueries({ queryKey: ['clients', clientId] });
      void queryClient.invalidateQueries({ queryKey: ['client-documents', clientId] });
    },
    onError: (err) => {
      toast(err instanceof Error ? err.message : 'Failed to send verification link.');
    },
  });

  const client = useQuery({ queryKey: ['clients', clientId], queryFn: () => clientManagement.get(clientId) });
  const accounts = useQuery({
    queryKey: ['accounts', clientId, 'list', 0],
    queryFn: () => accountManagement.listForClient(clientId, 0, 100),
    enabled: client.isSuccess,
  });
  const documentsQuery = useQuery({
    queryKey: ['client-documents', clientId],
    queryFn: () => clientManagement.getDocuments(clientId),
    enabled: client.isSuccess,
  });
  const notes = useClientNotes(clientId);

  if (client.isPending) return <PageSkeleton />;
  if (client.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={client.error} onRetry={() => void client.refetch()} />
        <Link to="/app/clients" className="mt-4 inline-block text-[13px] font-medium text-ink-secondary hover:text-ink transition-colors">
          ← Back to registry
        </Link>
      </>
    );
  }

  const c = client.data;
  const approved = c.verificationStatus === 'APPROVED';
  const eligibleForAccounts = approved && c.lifecycle === 'ACTIVE';
  const accountCount = accounts.data?.totalElements;
  const documents = documentsQuery.data ?? [];
  const activeDocuments = documents.filter((d) => d.status !== 'REJECTED');
  const documentsCount = activeDocuments.length > 0 ? activeDocuments.length : documents.length > 0 ? documents.length : undefined;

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
              <Button icon={<Brain className="size-3.5" />} onClick={() => setMemoryOpen(true)}>
                Add to memory
              </Button>
              <ButtonLink
                to={`/app/clients/${c.clientId}/edit`}
                icon={<PencilLine className="size-3.5" />}
                className="hidden sm:inline-flex"
              >
                Edit client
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
            {statusLabel(c.lifecycle)} · {VERIFICATION_LABEL[c.verificationStatus]}
          </Pill>
        }
        description={
          <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
            Individual client · Legal entity {c.legalEntityId}
            <span className="text-ink-muted">·</span>
            <span className="flex items-center gap-1">
              Client ID <CopyId id={c.clientId} chip={false} />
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
          {c.verificationStatus === 'PENDING_SUBMISSION' && (
            <Notice tone="slate" icon={<ShieldCheck className="size-4" />}>
              <p className="font-semibold">Verification link sent</p>
              <p className="mt-0.5">Verification link sent to client. Waiting for document submission.</p>
              {generatedToken && (
                // The link the agent just sent, so it rises in under the notice that now says it went.
                <div className="mt-2 flex animate-[rise-in_220ms_var(--ease-out)] flex-wrap items-center gap-2">
                  <a
                    href={`/onboard/verify?token=${generatedToken}`}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex items-center gap-1 text-xs font-semibold text-brand hover:underline"
                  >
                    Open client upload page <ExternalLink className="size-3" aria-hidden />
                  </a>
                  <Button
                    size="sm"
                    variant="ghost"
                    onClick={() => {
                      void navigator.clipboard.writeText(`${window.location.origin}/onboard/verify?token=${generatedToken}`);
                      toast('Verification link copied to clipboard.');
                    }}
                  >
                    Copy link
                  </Button>
                </div>
              )}
              <Button size="sm" className="mt-2" loading={resendLinkMutation.isPending} onClick={() => resendLinkMutation.mutate()}>
                Resend verification link
              </Button>
            </Notice>
          )}

          {c.verificationStatus === 'PROCESSING' && (
            <Notice tone="sky" icon={<ShieldCheck className="size-4" />}>
              <p className="font-semibold">Processing documents</p>
              <p className="mt-0.5">Documents received. Automated verification in progress…</p>
            </Notice>
          )}

          {c.verificationStatus === 'MANUAL_REVIEW_REQUIRED' && (
            <Notice tone="amber" icon={<ShieldCheck className="size-4" />}>
              <p className="font-semibold">Onboarding verification outstanding</p>
              <p className="mt-0.5">
                Automated verification could not complete or checks were uncertain. Review the client’s documents and profile before
                approving onboarding.
              </p>
              <div className="mt-2 flex flex-wrap items-center gap-2">
                <Button size="sm" variant="warning" onClick={() => setVerifyOpen(true)}>
                  Review and verify
                </Button>
                <Button size="sm" loading={resendLinkMutation.isPending} onClick={() => resendLinkMutation.mutate()}>
                  Resend upload link
                </Button>
              </div>
            </Notice>
          )}

          {c.verificationStatus === 'UNVERIFIED' && (
            <Notice tone="amber" icon={<ShieldCheck className="size-4" />}>
              <p className="font-semibold">Onboarding verification outstanding</p>
              <p className="mt-0.5">
                Review the client’s identity document and profile before approving onboarding. Accounts can only be opened for active,
                approved clients.
              </p>
              <div className="mt-2 flex flex-wrap items-center gap-2">
                <Button size="sm" variant="warning" onClick={() => setVerifyOpen(true)}>
                  Review and verify
                </Button>
                <Button size="sm" loading={resendLinkMutation.isPending} onClick={() => resendLinkMutation.mutate()}>
                  Send verification link
                </Button>
              </div>
            </Notice>
          )}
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

      {canWrite && <NextMeetingBrief clientId={c.clientId} firstName={c.firstName} />}
      <PinnedFacts clientId={c.clientId} firstName={c.firstName} canWrite={canWrite} />

      <Tabs
        label="Client sections"
        value={tab}
        onChange={setTab}
        options={[
          { value: 'accounts', label: 'Accounts', count: accountCount },
          { value: 'notes', label: 'Notes', count: notes.data?.items.length },
          ...(canWrite ? [{ value: 'contacts' as const, label: 'Contact history' }] : []),
          { value: 'profile', label: 'Profile' },
          { value: 'documents', label: 'Documents', count: documentsCount },
          { value: 'transactions', label: 'Transactions' },
          { value: 'activity', label: 'Activity' },
        ]}
      />
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`} className="mt-4">
        {tab === 'accounts' && <AccountsPanel client={c} accounts={accounts} eligible={eligibleForAccounts} canWrite={canWrite} />}
        {tab === 'notes' && <NotesPanel clientId={c.clientId} canWrite={canWrite} />}
        {tab === 'contacts' && <ContactHistory clientId={c.clientId} clientName={`${c.firstName} ${c.lastName}`} />}
        {tab === 'profile' && <ProfilePanel client={c} canWrite={canWrite} />}
        {tab === 'documents' && (
          <DocumentsPanel client={c} documentsQuery={documentsQuery} canWrite={canWrite} onOpenVerify={() => setVerifyOpen(true)} />
        )}
        {tab === 'transactions' && <TransactionPanel scope={{ kind: 'client', id: c.clientId }} />}
        {tab === 'activity' && <ActivityPanel clientId={c.clientId} />}
      </div>

      {canWrite && <GovernanceCard client={c} accountCount={accountCount} />}
      {isAdministrator(role) && <ErasureCard client={c} accountCount={accountCount} />}

      {canWrite && <VerifyDialog client={c} open={verifyOpen} onClose={() => setVerifyOpen(false)} />}
      {canWrite && (
        <ClientMemoryDialog
          open={memoryOpen}
          onClose={() => setMemoryOpen(false)}
          client={{ clientId: c.clientId, firstName: c.firstName, lastName: c.lastName }}
        />
      )}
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
        <ButtonLink to={`/app/accounts/${a.accountId}`} size="sm" className="group/arrow">
          {canWrite ? 'Manage' : 'View'} <ArrowRight className={`size-3 ${arrowNudge}`} aria-hidden />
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
    ['NRIC/FIN', c.nricMasked ?? 'Not recorded', c.nricMasked != null],
    ['Email', c.email, true],
    ['Phone', c.phoneNumber, true],
    ['Address', c.address],
    ['City', c.city],
    ['State', c.state],
    ['Country', c.country],
    ['Postal code', c.postalCode, true],
    ['Verification', VERIFICATION_LABEL[c.verificationStatus]],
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

function DocumentCard({ doc, isRejected = false }: { doc: ClientDocumentResponse; isRejected?: boolean }) {
  const checks: OnboardingCheckItem[] = Array.isArray(doc.checkResults)
    ? doc.checkResults
    : typeof doc.checkResultsJson === 'string'
      ? JSON.parse(doc.checkResultsJson)
      : [];
  const docLabel =
    doc.documentType === 'IDENTITY_DOCUMENT'
      ? 'Identity document (NRIC or passport)'
      : doc.documentType === 'PROOF_OF_ADDRESS'
        ? 'Proof of address'
        : doc.documentType;
  const viewUrl = doc.presignedUrl || doc.downloadUrl;

  return (
    <div
      key={doc.id}
      className={`rounded-lg border p-3 ${
        isRejected ? 'border-dashed border-line bg-slate-100/60 opacity-80' : 'border-line bg-slate-50/70'
      }`}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 min-w-0">
          <FileText className="size-4 shrink-0 text-ink-secondary" />
          <span className="truncate text-xs font-semibold text-ink">{doc.filename}</span>
          <span className="text-[11px] text-ink-secondary">· {docLabel}</span>
          {isRejected ? (
            <Pill tone="rose" dot={false}>
              Rejected
            </Pill>
          ) : (
            <Pill
              tone={doc.status === 'PROCESSED' ? 'emerald' : doc.status === 'FAILED' ? 'rose' : doc.status === 'READ' ? 'sky' : 'slate'}
              dot={false}
            >
              {statusLabel(doc.status)}
            </Pill>
          )}
          {doc.sizeBytes > 0 && (
            <span className="font-mono text-[11px] text-ink-secondary">
              ·{' '}
              {doc.sizeBytes < 1024 * 1024 ? `${(doc.sizeBytes / 1024).toFixed(1)} KB` : `${(doc.sizeBytes / (1024 * 1024)).toFixed(2)} MB`}
            </span>
          )}
        </div>
        <div className="flex items-center gap-2">
          {doc.uploadedAt && <span className="text-[11px] text-ink-secondary">{formatDateTime(doc.uploadedAt)}</span>}
          {viewUrl && (
            <a
              href={viewUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1 text-xs font-medium text-sky-600 hover:text-sky-800 hover:underline transition-colors"
            >
              <ExternalLink className="size-3" />
              View document
            </a>
          )}
        </div>
      </div>

      {!isRejected && checks.length > 0 && (
        <div className="mt-2.5 space-y-1.5 border-t border-line-subtle pt-2">
          <span className="text-[11px] font-medium text-ink-secondary">Automated verification checks</span>
          <div className="space-y-1">
            {checks.map((chk, i) => (
              <div key={i} className="flex items-start gap-2 text-xs">
                <Pill tone={chk.outcome === 'PASS' ? 'emerald' : chk.outcome === 'FAIL' ? 'rose' : 'amber'} dot={false}>
                  {statusLabel(chk.outcome)}
                </Pill>
                <div className="min-w-0 pt-0.5">
                  <span className="font-medium text-ink">{chk.label}</span>
                  {chk.evidence && <span className="text-ink-secondary"> — {chk.evidence}</span>}
                </div>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

function DocumentsPanel({
  client,
  documentsQuery,
  canWrite,
  onOpenVerify,
}: {
  client: Client;
  documentsQuery: UseQueryResult<ClientDocumentResponse[], Error>;
  canWrite: boolean;
  onOpenVerify: () => void;
}) {
  const documents = documentsQuery.data ?? [];
  const activeDocuments = documents.filter((d) => d.status !== 'REJECTED');
  const rejectedDocuments = documents.filter((d) => d.status === 'REJECTED');
  const needsReview = client.verificationStatus === 'MANUAL_REVIEW_REQUIRED' || client.verificationStatus === 'UNVERIFIED';

  if (documentsQuery.isPending) {
    return (
      <Card className="p-8">
        <div className="flex items-center justify-center gap-2 text-sm text-ink-secondary">
          <RotateCw className="size-4 animate-spin text-brand" />
          <span>Loading client documents…</span>
        </div>
      </Card>
    );
  }

  if (documentsQuery.isError) {
    return (
      <Card className="p-6">
        <ErrorPanel error={documentsQuery.error} onRetry={() => void documentsQuery.refetch()} />
      </Card>
    );
  }

  return (
    <div className="space-y-6">
      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line-subtle pb-4">
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-base font-semibold text-ink">Onboarding documents</h2>
              <Pill
                tone={client.verificationStatus === 'APPROVED' ? 'emerald' : client.verificationStatus === 'REJECTED' ? 'rose' : 'amber'}
              >
                {VERIFICATION_LABEL[client.verificationStatus]}
              </Pill>
            </div>
            <p className="mt-1 text-xs text-ink-secondary">
              Identity and proof of address files submitted by the client for account verification.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <Button
              size="sm"
              variant="ghost"
              icon={<RotateCw className="size-3.5" />}
              loading={documentsQuery.isFetching}
              onClick={() => void documentsQuery.refetch()}
            >
              Refresh
            </Button>
            {canWrite && needsReview && (
              <Button size="sm" variant="warning" onClick={onOpenVerify}>
                Review & verify
              </Button>
            )}
          </div>
        </div>

        {documents.length === 0 ? (
          <div className="py-8">
            <EmptyState
              title="No documents uploaded"
              message={
                client.verificationStatus === 'PENDING_SUBMISSION'
                  ? 'A verification link has been sent to the client. Waiting for document submission.'
                  : 'This client has not uploaded onboarding documents yet.'
              }
            />
          </div>
        ) : (
          <div className="mt-4 space-y-4">
            {activeDocuments.length > 0 && (
              <div className="space-y-3">
                <h3 className="eyebrow">Active documents ({activeDocuments.length})</h3>
                <div className="space-y-3">
                  {activeDocuments.map((doc) => (
                    <DocumentCard key={doc.id} doc={doc} isRejected={false} />
                  ))}
                </div>
              </div>
            )}

            {activeDocuments.length === 0 && rejectedDocuments.length > 0 && (
              <Notice tone="amber" icon={<ShieldCheck className="size-4" />}>
                <p className="font-semibold">All previous documents rejected</p>
                <p className="mt-0.5">The client was sent a replacement upload link. Waiting for replacement documents.</p>
              </Notice>
            )}

            {rejectedDocuments.length > 0 && (
              <details className="rounded-lg border border-line bg-slate-50/50 p-3 text-xs" open={activeDocuments.length === 0}>
                <summary className="cursor-pointer font-semibold text-ink-secondary hover:text-ink transition-colors">
                  Previous submissions ({rejectedDocuments.length} rejected)
                </summary>
                <div className="mt-3 space-y-2">
                  {rejectedDocuments.map((doc) => (
                    <DocumentCard key={doc.id} doc={doc} isRejected={true} />
                  ))}
                </div>
              </details>
            )}
          </div>
        )}
      </Card>
    </div>
  );
}

function VerifyDialog({ client, open, onClose }: { client: Client; open: boolean; onClose: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const name = `${client.firstName} ${client.lastName}`;

  const documentsQuery = useQuery({
    queryKey: ['client-documents', client.clientId],
    queryFn: () => clientManagement.getDocuments(client.clientId),
    enabled: open,
  });

  const verify = useMutation({
    mutationFn: () => clientManagement.verify(client.clientId, client.recordVersion),
    onSuccess: (updated) => {
      queryClient.setQueryData(['clients', client.clientId], updated);
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(`${name} verified and activated.`);
      close();
    },
  });

  const rejectLinkMutation = useMutation({
    mutationFn: () => clientManagement.resendVerificationLink(client.clientId),
    onSuccess: () => {
      toast('Verification rejected. New upload link sent to client.');
      void queryClient.invalidateQueries({ queryKey: ['clients', client.clientId] });
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      void queryClient.invalidateQueries({ queryKey: ['client-documents', client.clientId] });
      close();
    },
    onError: (err) => {
      toast(err instanceof Error ? err.message : 'Failed to reject and resend link.');
    },
  });

  const close = () => {
    verify.reset();
    rejectLinkMutation.reset();
    onClose();
  };

  const stale = isCode(verify.error, 'stale-version');

  const documents: ClientDocumentResponse[] = documentsQuery.data ?? [];
  const activeDocuments = documents.filter((d) => d.status !== 'REJECTED');
  const rejectedDocuments = documents.filter((d) => d.status === 'REJECTED');
  const hasActiveDocuments = activeDocuments.length > 0;
  // The mock has no document pipeline, so a demo can approve without uploads.
  const canApprove = hasActiveDocuments || API_MODE === 'mock';

  return (
    <Dialog
      open={open}
      onClose={close}
      title={`Verify ${name}`}
      description={
        hasActiveDocuments
          ? 'Review the uploaded identity and proof of address documents below. Approving activates the client profile.'
          : rejectedDocuments.length > 0
            ? 'All previous documents were rejected. Review history or wait for replacement documents.'
            : 'Confirm that you have reviewed the original identity document and client profile. Approval activates the client and records the verification decision.'
      }
      footer={
        <>
          <Button onClick={close} disabled={verify.isPending || rejectLinkMutation.isPending}>
            Cancel
          </Button>
          {stale ? (
            <Button
              variant="primary"
              icon={<RotateCw className="size-3.5" />}
              onClick={async () => {
                await queryClient.invalidateQueries({ queryKey: ['clients', client.clientId] });
                verify.reset();
                rejectLinkMutation.reset();
              }}
            >
              Reload latest profile
            </Button>
          ) : (
            <>
              <Button
                variant="danger"
                disabled={verify.isPending || rejectLinkMutation.isPending}
                loading={rejectLinkMutation.isPending}
                onClick={() => rejectLinkMutation.mutate()}
              >
                Reject & resend link
              </Button>
              <Button
                variant="primary"
                disabled={!canApprove || rejectLinkMutation.isPending}
                loading={verify.isPending}
                onClick={() => verify.mutate()}
              >
                Approve verification
              </Button>
            </>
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
        <DataRow label="NRIC/FIN">
          <span className="font-mono text-xs">{client.nricMasked ?? 'Not recorded'}</span>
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

      {documentsQuery.isPending && (
        <div className="mb-4 flex items-center gap-2 text-xs text-ink-secondary">
          <RotateCw className="size-3 animate-spin" />
          <span>Loading client documents…</span>
        </div>
      )}

      {hasActiveDocuments && (
        <div className="mb-4 space-y-3">
          <h3 className="eyebrow">Uploaded verification documents</h3>
          <div className="space-y-2">
            {activeDocuments.map((doc) => (
              <DocumentCard key={doc.id} doc={doc} isRejected={false} />
            ))}
          </div>
        </div>
      )}

      {!hasActiveDocuments && rejectedDocuments.length > 0 && (
        <Notice tone="amber" icon={<ShieldCheck className="size-4" />}>
          <p className="font-semibold">Documents Rejected</p>
          <p className="mt-0.5">
            Previous documents were rejected. Waiting for client to upload replacement documents via the resent link.
          </p>
        </Notice>
      )}

      {rejectedDocuments.length > 0 && (
        <details className="mb-4 rounded-lg border border-line bg-slate-50/50 p-3 text-xs">
          <summary className="cursor-pointer font-semibold text-ink-secondary hover:text-ink transition-colors">
            Previous submissions ({rejectedDocuments.length} rejected)
          </summary>
          <div className="mt-3 space-y-2">
            {rejectedDocuments.map((doc) => (
              <DocumentCard key={doc.id} doc={doc} isRejected={true} />
            ))}
          </div>
        </details>
      )}

      {verify.error != null && <ErrorPanel error={verify.error} className="mb-4" />}
    </Dialog>
  );
}

/** Admin only: GDPR erasure. The backend refuses anyone else and a client with open accounts. */
function ErasureCard({ client, accountCount }: { client: Client; accountCount?: number }) {
  const [open, setOpen] = useState(false);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const name = `${client.firstName} ${client.lastName}`;
  const erase = useMutation({
    mutationFn: () => clientManagement.erase(client.clientId),
    onSuccess: () => {
      queryClient.removeQueries({ queryKey: ['clients', client.clientId] });
      void queryClient.invalidateQueries({ queryKey: ['clients'] });
      toast(`${shortId(client.clientId)}'s personal data was erased.`);
      navigate('/app/clients');
    },
  });
  const blockedByAccounts = (accountCount ?? 0) > 0;

  return (
    <Card className="mt-8 p-5">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="max-w-2xl">
          <h2 className="text-sm font-semibold text-ink">Erase personal data</h2>
          <p className="mt-1 text-[13px] text-ink-secondary">
            For a client's right-to-erasure request. Their name, contact details, address, NRIC/FIN, notes and documents are removed
            everywhere in the CRM. Only the client ID stays, in the audit trail. This can't be undone.
          </p>
        </div>
        <Button variant="danger" icon={<Ban className="size-3.5" />} onClick={() => setOpen(true)}>
          Erase personal data
        </Button>
      </div>

      <Dialog
        open={open}
        onClose={() => {
          erase.reset();
          setOpen(false);
        }}
        tone="danger"
        title={`Erase ${name}?`}
        description="Personal data is removed from client records, cases, outreach and the data lake. The audit trail keeps the client ID only."
        footer={
          <>
            <Button onClick={() => setOpen(false)}>Keep client</Button>
            <Button
              variant="danger"
              className="border-rose-600 bg-rose-600 text-white hover:bg-rose-700 transition-colors"
              disabled={blockedByAccounts}
              loading={erase.isPending}
              onClick={() => erase.mutate()}
            >
              Erase personal data
            </Button>
          </>
        }
      >
        {blockedByAccounts ? (
          <Notice tone="amber">
            {name} still has {accountCount} open account{accountCount === 1 ? '' : 's'}. Account records are kept by law, so the accounts
            must be closed before the client can be erased.
          </Notice>
        ) : (
          <p className="text-[13px] text-ink-secondary">
            Cases keep their history with the client's details blanked, and attached files are deleted. If a service can't be reached,
            nothing is erased and you can try again.
          </p>
        )}
        {erase.error != null && <ErrorPanel error={erase.error} className="mt-4" />}
      </Dialog>
    </Card>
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
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="max-w-2xl">
          <h2 className="text-sm font-semibold text-ink">Delete client</h2>
          <p className="mt-1 text-[13px] text-ink-secondary">
            Removes {name} from every view. Their history stays on record for audit. Only active clients with no accounts can be deleted.
          </p>
        </div>
        <Button
          variant="danger"
          icon={<Ban className="size-3.5" />}
          onClick={() => setOpen(true)}
          disabled={blockedByLifecycle}
          title={blockedByLifecycle ? 'Only active clients can be deleted' : undefined}
        >
          Delete client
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
              className="border-rose-600 bg-rose-600 text-white hover:bg-rose-700 transition-colors"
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
