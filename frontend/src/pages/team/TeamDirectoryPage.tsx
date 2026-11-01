import { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { ArrowRight, UserPlus } from 'lucide-react';
import type { CrmUser } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, UserStatusPill } from '@/components/ui/Badge';
import { arrowNudge, ButtonLink } from '@/components/ui/Button';
import { PageHeader } from '@/components/ui/Card';
import { DataTable, type Column } from '@/components/ui/DataTable';
import { SearchInput } from '@/components/ui/Field';
import { CopyId, EmptyState, ErrorPanel, Monogram } from '@/components/ui/misc';
import { Pagination } from '@/components/ui/Pagination';
import { formatDate, initials, roleLabel } from '@/lib/format';

const PAGE_SIZE = 20;

export function TeamDirectoryPage() {
  const me = useCurrentUser();
  const [params, setParams] = useSearchParams();
  const page = Number(params.get('page') ?? 0);
  const [filter, setFilter] = useState('');

  const list = useQuery({
    queryKey: ['users', 'list', page],
    queryFn: () => userManagement.listUsers(page, PAGE_SIZE),
    placeholderData: keepPreviousData,
  });

  // The directory API has no search parameter, so this only narrows the loaded page.
  const rows = useMemo(() => {
    const q = filter.trim().toLowerCase();
    const items = list.data?.items ?? [];
    if (!q) return items;
    return items.filter((u) => `${u.firstName} ${u.lastName} ${u.email} ${u.role} ${u.status}`.toLowerCase().includes(q));
  }, [filter, list.data]);

  const columns: Column<CrmUser>[] = [
    { key: 'name', header: 'Team member', hideOnCard: true, cell: (u) => <UserIdentity user={u} self={u.id === me.id} /> },
    { key: 'id', header: 'ID', cell: (u) => <CopyId id={u.id} prefix="usr_" /> },
    { key: 'role', header: 'Role', cell: (u) => <span className="text-[13px] text-ink-secondary">{roleLabel[u.role]}</span> },
    { key: 'status', header: 'Status', cell: (u) => <UserStatusPill status={u.status} /> },
    {
      key: 'onboarding',
      header: 'Onboarding',
      cell: (u) =>
        u.onboardingCompletedAt ? (
          <span className="font-mono text-xs tnum">{formatDate(u.onboardingCompletedAt)}</span>
        ) : (
          <span className="text-xs text-amber-700">Awaiting setup</span>
        ),
    },
    { key: 'created', header: 'Created', cell: (u) => <span className="font-mono text-xs tnum">{formatDate(u.createdAt)}</span> },
    {
      key: 'actions',
      header: 'Actions',
      align: 'right',
      hideOnCard: true,
      cell: (u) => (
        <ButtonLink to={`/app/team/${u.id}`} size="sm" className="group/arrow">
          {u.id === me.id ? 'View' : 'Manage'} <ArrowRight className={`size-3 ${arrowNudge}`} aria-hidden />
        </ButtonLink>
      ),
    },
  ];

  const data = list.data;
  return (
    <>
      <TopBar
        crumbs={[{ label: 'Team' }]}
        actions={
          <ButtonLink to="/app/team/invite" variant="primary" icon={<UserPlus className="size-3.5" />}>
            Invite user
          </ButtonLink>
        }
      />
      <PageHeader
        title="Team directory"
        description="Manage your team’s profiles, invitations and access."
        badges={data && <Chip>{data.totalItems} users</Chip>}
      />

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <SearchInput value={filter} onChange={setFilter} label="Filter loaded page" placeholder="Filter this page by name, email, role…" />
        <p className="text-[11px] text-ink-legal">Ordered by last name. Deleted users are not listed; disabled users remain visible.</p>
      </div>

      {list.isError ? (
        <ErrorPanel error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        <DataTable
          caption="CRM team members"
          columns={columns}
          rows={rows}
          rowKey={(u) => u.id}
          loading={list.isPending}
          cardTitle={(u) => <UserIdentity user={u} self={u.id === me.id} />}
          cardAction={(u) => (
            <ButtonLink to={`/app/team/${u.id}`} size="sm">
              Manage
            </ButtonLink>
          )}
          empty={<EmptyState title="No members match" message="The filter only applies to the page currently loaded." />}
          footer={
            data && data.totalItems > 0 ? (
              <Pagination
                noun="users"
                page={data.page}
                size={data.size}
                totalItems={data.totalItems}
                totalPages={Math.ceil(data.totalItems / data.size)}
                onPage={(p) => setParams(p ? { page: String(p) } : {}, { replace: true })}
              />
            ) : null
          }
        />
      )}
    </>
  );
}

function UserIdentity({ user, self }: { user: CrmUser; self: boolean }) {
  return (
    <Link to={`/app/team/${user.id}`} className="group flex min-w-0 items-center gap-3">
      <Monogram text={initials(user.firstName, user.lastName)} tone={user.status === 'PENDING' ? 'amber' : 'slate'} />
      <span className="min-w-0">
        <span className="flex items-center gap-2 truncate text-sm font-semibold text-ink group-hover:underline">
          {user.firstName} {user.lastName}
          {self && <span className="rounded-md bg-slate-100 px-1.5 text-[11px] font-medium text-ink-secondary">You</span>}
        </span>
        <span className="block truncate font-mono text-[11px] text-ink-muted">{user.email}</span>
      </span>
    </Link>
  );
}
