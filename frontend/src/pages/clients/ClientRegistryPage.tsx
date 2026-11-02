import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { ArrowRight, ArrowRightLeft, Download, Plus } from 'lucide-react';
import { useCurrentUser } from '@/auth/session';
import { canWriteClients } from '@/lib/access';
import { clientManagement, type ClientQuery } from '@/api/clientManagement';
import type { Client } from '@/api/types';
import { TopBar } from '@/components/layout/TopBarSlot';
import { LifecycleStatus, VerificationPill } from '@/components/ui/Badge';
import { arrowNudge, Button, ButtonLink } from '@/components/ui/Button';
import { PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { SearchInput } from '@/components/ui/Field';
import { CopyId, EmptyState, ErrorPanel, Monogram } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { Segmented } from '@/components/ui/Tabs';
import { formatDate, formatRelative, initials } from '@/lib/format';
import { AccountCount } from './shared';

type Segment = 'all' | 'active' | 'inactive';
const PAGE_SIZE = 20;

const segmentFilter: Record<Segment, Pick<ClientQuery, 'lifecycle'>> = {
  all: {},
  active: { lifecycle: 'ACTIVE' },
  inactive: { lifecycle: 'INACTIVE' },
};

function useDebounced<T>(value: T, ms = 300) {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(value), ms);
    return () => clearTimeout(t);
  }, [value, ms]);
  return debounced;
}

function useSegmentCount(segment: Segment, search: string, owningAgentId?: string) {
  return useQuery({
    queryKey: ['clients', 'segment-count', segment, search, owningAgentId],
    queryFn: () => clientManagement.list({ owningAgentId, search: search || undefined, ...segmentFilter[segment], page: 0, size: 1 }),
    select: (p) => p.page.totalElements,
  }).data;
}

function exportCsv(rows: Client[]) {
  const header = ['Client ID', 'First name', 'Last name', 'Email', 'Phone', 'Lifecycle', 'Verification', 'Created'];
  const quote = (v: string) => `"${v.replace(/"/g, '""')}"`;
  const lines = rows.map((c) =>
    [c.clientId, c.firstName, c.lastName, c.email, c.phoneNumber, c.lifecycle, c.verificationStatus, c.createdAt].map(quote).join(','),
  );
  const blob = new Blob([[header.join(','), ...lines].join('\n')], { type: 'text/csv' });
  const url = URL.createObjectURL(blob);
  const a = Object.assign(document.createElement('a'), {
    href: url,
    download: `client-registry-${new Date().toISOString().slice(0, 10)}.csv`,
  });
  a.click();
  URL.revokeObjectURL(url);
}

export function ClientRegistryPage() {
  const canWrite = canWriteClients(useCurrentUser().role);
  // Filters live in the URL so returning from a detail page restores the view.
  const [params, setParams] = useSearchParams();
  const owner = canWrite ? undefined : params.get('owner') || undefined;
  const segment = (params.get('status') as Segment) || 'all';
  const page = Number(params.get('page') ?? 0);
  const [search, setSearch] = useState(params.get('q') ?? '');
  const debouncedSearch = useDebounced(search.trim());

  const update = (next: Record<string, string | null>) => {
    const merged = new URLSearchParams(params);
    for (const [k, v] of Object.entries(next)) {
      if (v === null || v === '' || (k === 'page' && v === '0') || (k === 'status' && v === 'all')) merged.delete(k);
      else merged.set(k, v);
    }
    setParams(merged, { replace: true });
  };

  // biome-ignore lint/correctness/useExhaustiveDependencies: sync the URL only when the debounced search settles, not on every param change
  useEffect(() => {
    if (debouncedSearch !== (params.get('q') ?? '')) update({ q: debouncedSearch, page: '0' });
  }, [debouncedSearch]);

  const query: ClientQuery = {
    owningAgentId: owner,
    search: debouncedSearch || undefined,
    ...segmentFilter[segment],
    page,
    size: PAGE_SIZE,
  };
  const list = useQuery({
    queryKey: ['clients', 'list', query],
    queryFn: () => clientManagement.list(query),
    placeholderData: keepPreviousData,
  });

  const counts = {
    all: useSegmentCount('all', debouncedSearch, owner),
    active: useSegmentCount('active', debouncedSearch, owner),
    inactive: useSegmentCount('inactive', debouncedSearch, owner),
  };
  const fmt = (n?: number) => (n === undefined ? '' : ` (${n})`);

  const columns: Column<Client>[] = [
    {
      key: 'client',
      header: 'Client',
      hideOnCard: true,
      cell: (c) => <ClientIdentity client={c} />,
    },
    { key: 'id', header: 'Client ID', cell: (c) => <CopyId id={c.clientId} prefix="cli_" /> },
    {
      key: 'nric',
      header: 'NRIC/FIN',
      cell: (c) => <span className="font-mono text-xs text-ink-secondary">{c.nricMasked ?? 'Not recorded'}</span>,
    },
    { key: 'verification', header: 'Verification', cell: (c) => <VerificationPill status={c.verificationStatus} /> },
    { key: 'lifecycle', header: 'Lifecycle', cell: (c) => <LifecycleStatus lifecycle={c.lifecycle} /> },
    { key: 'accounts', header: 'Accounts', cell: (c) => <AccountCount clientId={c.clientId} /> },
    {
      key: 'updated',
      header: 'Updated',
      hideBelow: 'xl',
      cell: (c) => (
        <span className="font-mono text-xs tnum" title={formatDate(c.updatedAt)}>
          {formatRelative(c.updatedAt)}
        </span>
      ),
    },
    { key: 'actions', header: 'Actions', align: 'right', hideOnCard: true, cell: (c) => <RowAction client={c} /> },
  ];

  const data = list.data;
  return (
    <>
      <TopBar
        crumbs={[{ label: 'Clients' }]}
        actions={
          <>
            <Button
              icon={<Download className="size-3.5" />}
              onClick={() => data && exportCsv(data.items)}
              disabled={!data?.items.length}
              className="hidden sm:inline-flex"
              title="Download the rows on this page as CSV"
            >
              Export CSV
            </Button>
            {!canWrite && (
              <ButtonLink to="/app/clients/transfers" variant="primary" icon={<ArrowRightLeft className="size-3.5" />}>
                Transfer clients
              </ButtonLink>
            )}
            {canWrite && (
              <ButtonLink to="/app/clients/new" variant="primary" icon={<Plus className="size-3.5" />}>
                New client
              </ButtonLink>
            )}
          </>
        }
      />

      <PageHeader
        title="Clients"
        description={
          canWrite
            ? 'Manage your client profiles and accounts.'
            : 'Read-only view of clients and accounts across agents in your legal entity.'
        }
      />
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <SearchInput value={search} onChange={setSearch} label="Search clients" placeholder="Search client name, email, or phone…" />
        <Segmented
          label="Lifecycle filter"
          value={segment}
          onChange={(s) => update({ status: s, page: '0' })}
          options={[
            { value: 'all', label: `All${fmt(counts.all)}` },
            { value: 'active', label: `Active${fmt(counts.active)}` },
            { value: 'inactive', label: `Inactive${fmt(counts.inactive)}` },
          ]}
        />
      </div>

      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption={canWrite ? 'Clients owned by you' : 'Clients in your legal entity'}
          columns={columns}
          rows={data?.items ?? []}
          rowKey={(c) => c.clientId}
          loading={list.isPending}
          cardTitle={(c) => <ClientIdentity client={c} />}
          cardAction={(c) => <RowAction client={c} />}
          empty={
            <EmptyState
              title={debouncedSearch ? 'No matching clients' : 'No clients yet'}
              message={
                debouncedSearch
                  ? 'Search covers client name, email and phone.'
                  : canWrite
                    ? 'Clients you create are assigned to you and appear here.'
                    : 'Clients created by agents in your legal entity appear here.'
              }
              action={
                canWrite &&
                !debouncedSearch && (
                  <ButtonLink to="/app/clients/new" variant="primary" icon={<Plus className="size-3.5" />}>
                    New client
                  </ButtonLink>
                )
              }
            />
          }
          footer={
            data && data.page.totalElements > 0 ? (
              <Pagination
                noun="clients"
                page={data.page.page}
                size={data.page.size}
                totalPages={data.page.totalPages}
                totalItems={data.page.totalElements}
                onPage={(p) => update({ page: String(p) })}
              />
            ) : null
          }
        />
      )}
    </>
  );
}

function ClientIdentity({ client }: { client: Client }) {
  const pending = client.verificationStatus !== 'APPROVED';
  return (
    <Link to={`/app/clients/${client.clientId}`} className="group flex min-w-0 items-center gap-3">
      <Monogram text={initials(client.firstName, client.lastName)} tone={pending ? 'amber' : 'slate'} />
      <span className="min-w-0">
        <span className="block truncate text-sm font-semibold text-ink group-hover:underline">
          {client.firstName} {client.lastName}
        </span>
        <span className="block truncate text-xs text-ink-secondary">{client.email}</span>
      </span>
    </Link>
  );
}

function RowAction({ client }: { client: Client }) {
  return (
    <ButtonLink to={`/app/clients/${client.clientId}`} size="sm" variant="ghost" className="group/arrow">
      View
      <ArrowRight className={`size-3 ${arrowNudge}`} aria-hidden />
    </ButtonLink>
  );
}
