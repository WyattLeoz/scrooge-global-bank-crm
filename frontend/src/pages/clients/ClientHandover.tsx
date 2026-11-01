import { useDeferredValue, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, ArrowRight, ArrowRightLeft, Users } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import type { Client } from '@/api/types';
import { useCasesApi } from '@/api/useCasesApi';
import { TopBar } from '@/components/layout/TopBarSlot';
import { LifecycleStatus } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { SearchInput, SelectField } from '@/components/ui/Field';
import { EmptyState, ErrorPanel, Monogram, Notice } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { useToast } from '@/components/ui/Toast';
import { initials } from '@/lib/format';
import { CommandDialog } from '../team/CommandDialog';
import { useAgentDirectory } from '../team/useAgentDirectory';

const PAGE_SIZE = 20;
type StatusFilter = 'all' | 'ACTIVE' | 'INACTIVE';
type ClientOrder = 'name-asc' | 'name-desc' | 'id-asc' | 'id-desc' | 'active-first' | 'inactive-first';

function orderClients(rows: Client[], order: ClientOrder) {
  const byName = (a: Client, b: Client) =>
    `${a.firstName} ${a.lastName}`.localeCompare(`${b.firstName} ${b.lastName}`, undefined, { sensitivity: 'base' }) ||
    a.clientId.localeCompare(b.clientId);
  return [...rows].sort((a, b) => {
    switch (order) {
      case 'name-desc':
        return -byName(a, b);
      case 'id-asc':
        return a.clientId.localeCompare(b.clientId);
      case 'id-desc':
        return b.clientId.localeCompare(a.clientId);
      case 'active-first':
        return a.lifecycle.localeCompare(b.lifecycle) || byName(a, b);
      case 'inactive-first':
        return b.lifecycle.localeCompare(a.lifecycle) || byName(a, b);
      default:
        return byName(a, b);
    }
  });
}

export function ClientTransferPage() {
  const [params, setParams] = useSearchParams();
  const owner = params.get('owner') ?? '';
  return <ClientTransferWorkspace key={owner} owner={owner} onOwnerChange={(value) => setParams(value ? { owner: value } : {})} />;
}

function ClientTransferWorkspace({ owner, onOwnerChange }: { owner: string; onOwnerChange: (value: string) => void }) {
  const cache = useQueryClient();
  const toast = useToast();
  const casesApi = useCasesApi();
  const directory = useAgentDirectory();
  const owners = useQuery({ queryKey: ['clients', 'owners'], queryFn: clientManagement.owners });
  const [search, setSearch] = useState('');
  const deferredSearch = useDeferredValue(search.trim());
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<StatusFilter>('all');
  const [order, setOrder] = useState<ClientOrder>('name-asc');
  const [selected, setSelected] = useState<string[]>([]);
  const [receiver, setReceiver] = useState('');
  const [mode, setMode] = useState<'selected' | 'all'>('selected');
  const [reviewing, setReviewing] = useState(false);
  const total = useQuery({
    queryKey: ['clients', 'handover-count', owner],
    queryFn: () => clientManagement.list({ owningAgentId: owner, page: 0, size: 1 }),
    enabled: !!owner,
  });
  const list = useQuery({
    queryKey: ['clients', 'transfer-list', owner, deferredSearch, status, page],
    queryFn: () =>
      clientManagement.list({
        owningAgentId: owner,
        search: deferredSearch || undefined,
        lifecycle: status === 'all' ? undefined : status,
        page,
        size: PAGE_SIZE,
      }),
    enabled: !!owner,
  });
  const label = (id: string) => {
    const user = directory.data?.find((u) => u.id === id);
    return user ? `${user.firstName} ${user.lastName}` : `Agent ${id}`;
  };
  // The clients' open cases follow them to their new agent, read back from Client Management by the case service.
  const moveCases = useMutation({
    mutationFn: (from: string) => casesApi.handOver(from),
    onSuccess: (handover) => {
      if (handover.moved.length > 0) {
        toast(`${handover.moved.length} open ${handover.moved.length === 1 ? 'case' : 'cases'} moved with them.`);
        void cache.invalidateQueries({ queryKey: ['cases'] });
      }
    },
  });
  const source = directory.data?.find((u) => u.id === owner);
  const sourceIds = Array.from(new Set([...(owners.data ?? []), ...(owner ? [owner] : [])]));
  const receivers = (directory.data ?? []).filter((u) => u.role === 'AGENT' && u.status === 'ACTIVE' && u.id !== owner);
  const count = mode === 'all' ? (total.data?.page.totalElements ?? 0) : selected.length;
  const ready =
    !!owner &&
    receivers.some((u) => u.id === receiver) &&
    count > 0 &&
    !directory.isError &&
    !owners.isError &&
    !total.isError &&
    (mode !== 'all' || total.isSuccess);
  const body = { sourceAgentId: owner, targetAgentId: receiver, clientIds: mode === 'all' ? [] : selected, allClients: mode === 'all' };
  const checkbox = (client: Client) => (
    <input
      type="checkbox"
      aria-label={`${client.firstName} ${client.lastName}`}
      className="size-4 cursor-pointer accent-slate-900"
      checked={mode === 'all' || selected.includes(client.clientId)}
      disabled={mode === 'all' || (!selected.includes(client.clientId) && selected.length >= 100)}
      onChange={(event) =>
        setSelected((ids) => (event.target.checked ? [...ids, client.clientId] : ids.filter((id) => id !== client.clientId)))
      }
    />
  );
  const identity = (client: Client) => (
    <div className="flex min-w-0 items-center gap-3">
      <Monogram text={initials(client.firstName, client.lastName)} tone="slate" />
      <div className="min-w-0">
        <p className="truncate text-sm font-medium text-ink">
          {client.firstName} {client.lastName}
        </p>
        <p className="truncate text-xs text-ink-secondary">{client.email}</p>
      </div>
    </div>
  );
  const columns: Column<Client>[] = [
    { key: 'select', header: 'Select', cell: checkbox, hideOnCard: true, className: 'w-12' },
    { key: 'client', header: 'Client', cell: identity, hideOnCard: true },
    {
      key: 'id',
      header: 'Client ID',
      cell: (c) => (
        <span className="font-mono text-xs" title={c.clientId}>
          {c.clientId.slice(0, 8)}
        </span>
      ),
    },
    { key: 'status', header: 'Lifecycle', cell: (c) => <LifecycleStatus lifecycle={c.lifecycle} /> },
  ];
  return (
    <>
      <TopBar
        crumbs={[{ label: 'Clients', to: '/app/clients' }, { label: 'Transfers' }]}
        actions={
          <ButtonLink to="/app/clients" icon={<ArrowLeft className="size-3.5" />}>
            Back to clients
          </ButtonLink>
        }
      />
      <PageHeader title="Client transfers" description="Move client relationships between agents, with everything in one place." />
      <Card className="mb-6 p-5 sm:p-6">
        <div className="grid gap-6 md:grid-cols-[1fr_auto_1fr] md:items-center">
          <div>
            <p className="mb-3 text-xs font-semibold tracking-wide text-ink-muted uppercase">Transfer from</p>
            <SelectField
              label="Current agent"
              placeholder="Choose an agent"
              value={owner}
              disabled={owners.isPending || directory.isPending}
              onChange={(e) => onOwnerChange(e.target.value)}
              options={sourceIds.map((id) => ({
                value: id,
                label: `${label(id)}${directory.data?.find((u) => u.id === id)?.status !== 'ACTIVE' ? ' (unavailable)' : ''}`,
              }))}
            />
            <p className="mt-2 text-xs text-ink-muted">
              {owner
                ? `${total.data?.page.totalElements ?? '…'} clients · ${source?.status.toLowerCase() ?? 'former agent'}`
                : 'Disabled and former agents can also hand over their clients.'}
            </p>
          </div>
          <div className="hidden size-10 items-center justify-center rounded-full bg-slate-50 text-ink-muted md:flex">
            <ArrowRight className="size-4" aria-hidden />
          </div>
          <div>
            <p className="mb-3 text-xs font-semibold tracking-wide text-ink-muted uppercase">Transfer to</p>
            <SelectField
              label="Receiving agent"
              placeholder="Choose an active agent"
              value={receiver}
              disabled={!owner || directory.isPending || directory.isError}
              onChange={(e) => setReceiver(e.target.value)}
              options={receivers.map((u) => ({ value: u.id, label: `${u.firstName} ${u.lastName}` }))}
            />
            <p className="mt-2 text-xs text-ink-muted">The receiving agent becomes the sole owner of these clients.</p>
          </div>
        </div>
      </Card>
      {moveCases.isError && moveCases.variables && (
        <div className="mb-6">
          <Notice tone="amber">
            <span className="flex flex-wrap items-center justify-between gap-3">
              <span>
                The clients moved, but their open cases are still with {label(moveCases.variables)}. Their new agent can't see them yet.
              </span>
              <Button size="sm" onClick={() => moveCases.mutate(moveCases.variables)}>
                Move open cases
              </Button>
            </span>
          </Notice>
        </div>
      )}
      {owners.isError && <ErrorPanel error={owners.error} onRetry={() => void owners.refetch()} />}
      {directory.isError && <ErrorPanel error={directory.error} onRetry={() => void directory.refetch()} />}
      {total.isError && <ErrorPanel error={total.error} onRetry={() => void total.refetch()} />}
      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_300px]">
        <Card className="min-w-0 overflow-hidden">
          <div className="space-y-4 p-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-sm font-semibold text-ink">Choose clients</h2>
                <p className="mt-1 text-xs text-ink-muted">
                  {mode === 'selected'
                    ? 'Select up to 100 clients across pages.'
                    : 'Every client of this agent will be transferred, across all pages.'}
                </p>
              </div>
            </div>
            {owner && (
              <div className="grid gap-3 sm:grid-cols-2">
                <SelectField
                  label="Client status"
                  value={status}
                  onChange={(event) => {
                    setStatus(event.target.value as StatusFilter);
                    setPage(0);
                  }}
                  options={[
                    { value: 'all', label: 'All statuses' },
                    { value: 'ACTIVE', label: 'Active' },
                    { value: 'INACTIVE', label: 'Inactive' },
                  ]}
                />
                <SelectField
                  label="Sort this page"
                  value={order}
                  onChange={(event) => setOrder(event.target.value as ClientOrder)}
                  options={[
                    { value: 'name-asc', label: 'Name: A–Z' },
                    { value: 'name-desc', label: 'Name: Z–A' },
                    { value: 'id-asc', label: 'Client ID: ascending' },
                    { value: 'id-desc', label: 'Client ID: descending' },
                    { value: 'active-first', label: 'Active first' },
                    { value: 'inactive-first', label: 'Inactive first' },
                  ]}
                />
              </div>
            )}
            {owner && (
              <div className="flex flex-wrap items-center justify-between gap-3">
                <SearchInput
                  label="Search clients to transfer"
                  placeholder="Search name, email or phone…"
                  value={search}
                  onChange={(value) => {
                    setSearch(value);
                    setPage(0);
                  }}
                />
                <span className="text-xs font-medium text-ink-secondary" aria-live="polite">
                  {count} {mode === 'all' ? 'in transfer' : 'selected'}
                </span>
              </div>
            )}
          </div>
          {owner && (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line bg-slate-50 px-4 py-3">
              <label className="flex items-center gap-3 text-xs font-medium text-ink">
                <input
                  type="checkbox"
                  className="size-4 cursor-pointer accent-slate-900"
                  checked={mode === 'all'}
                  disabled={!total.isSuccess || !total.data.page.totalElements}
                  onChange={(event) => {
                    setMode(event.target.checked ? 'all' : 'selected');
                    setSelected([]);
                  }}
                />
                Select all clients{total.isSuccess ? ` (${total.data.page.totalElements})` : ''}
              </label>
              <span className="text-xs text-ink-muted">
                {mode === 'all' ? 'All pages included, regardless of filters' : 'Includes all pages and statuses'}
              </span>
            </div>
          )}
          {!owner ? (
            <div className="px-5 py-16 text-center">
              <Users className="mx-auto mb-4 size-8 text-slate-300" aria-hidden />
              <h3 className="text-sm font-semibold text-ink">Start with the current agent</h3>
              <p className="mt-2 text-xs text-ink-muted">Their clients will appear here for you to select.</p>
            </div>
          ) : list.isError ? (
            <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
          ) : (
            <DataTable
              caption="Clients available for transfer"
              columns={columns}
              rows={orderClients(list.data?.items ?? [], order)}
              rowKey={(c) => c.clientId}
              cardTitle={identity}
              cardAction={checkbox}
              loading={list.isPending}
              empty={
                <EmptyState
                  title="No clients found"
                  message={
                    search || status !== 'all' ? 'Try another search or choose All statuses.' : 'This agent has no clients to transfer.'
                  }
                />
              }
              footer={
                list.data && list.data.page.totalElements > 0 ? (
                  <Pagination
                    noun="clients"
                    page={page}
                    size={PAGE_SIZE}
                    totalPages={list.data.page.totalPages}
                    totalItems={list.data.page.totalElements}
                    onPage={setPage}
                  />
                ) : null
              }
            />
          )}
        </Card>
        <Card className="p-5 xl:sticky xl:top-6">
          <div className="mb-5 flex items-center gap-2">
            <ArrowRightLeft className="size-4 text-ink-muted" aria-hidden />
            <h2 className="text-sm font-semibold text-ink">Transfer summary</h2>
          </div>
          <div className="rounded-md bg-slate-50 p-4">
            <p className="text-3xl font-semibold tracking-tight text-ink" aria-live="polite">
              {count}
            </p>
            <p className="mt-1 text-xs text-ink-secondary">{count === 1 ? 'client' : 'clients'} to transfer</p>
          </div>
          <dl className="my-5 space-y-4 text-xs">
            <div>
              <dt className="text-ink-muted">From</dt>
              <dd className="mt-1 break-words font-medium text-ink">{owner ? label(owner) : 'Choose current agent'}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">To</dt>
              <dd className="mt-1 break-words font-medium text-ink">{receiver ? label(receiver) : 'Choose receiving agent'}</dd>
            </div>
            <div className="flex justify-between gap-3 border-t border-line pt-4">
              <dt className="text-ink-muted">Scope</dt>
              <dd className="font-medium text-ink">{mode === 'all' ? 'Entire client list' : 'Selected clients'}</dd>
            </div>
          </dl>
          <Button variant="primary" className="w-full justify-center" disabled={!ready} onClick={() => setReviewing(true)}>
            Review transfer
            <ArrowRight className="size-3.5" aria-hidden />
          </Button>
          <p className="mt-3 text-center text-[11px] text-ink-muted">You’ll confirm the details before any clients move.</p>
          {count > 0 && (
            <Button
              variant="ghost"
              className="mt-2 w-full justify-center"
              onClick={() => {
                setSelected([]);
                setMode('selected');
              }}
            >
              Clear selection
            </Button>
          )}
        </Card>
      </div>
      <CommandDialog
        open={reviewing}
        onClose={() => setReviewing(false)}
        title="Confirm client transfer"
        description={`Transfer ${mode === 'all' ? `all ${count} clients, across every page and regardless of search or status filters` : `${count} selected clients`} from ${label(owner)} to ${receiver ? label(receiver) : 'the receiving agent'}.`}
        confirmLabel="Confirm transfer"
        input={body}
        canSubmit={ready}
        run={(key) => clientManagement.reassign(body, key)}
        onDone={(result) => {
          setSelected([]);
          setReviewing(false);
          setMode('selected');
          setPage(0);
          toast(`${result.transferredCount} clients reassigned.`);
          void cache.invalidateQueries({ queryKey: ['clients'] });
          moveCases.mutate(owner);
        }}
      />
    </>
  );
}
