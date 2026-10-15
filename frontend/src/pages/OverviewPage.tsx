import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, FileLock2, Plus, ShieldAlert, UserPlus, Users, UsersRound } from 'lucide-react';
import { clientManagement } from '@/api/clientManagement';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { OutcomePill, UserStatusPill, VerificationPill } from '@/components/ui/Badge';
import { ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { EmptyState, ErrorPanel, Monogram } from '@/components/ui/misc';
import { formatDateTime, formatRelative, initials, roleLabel } from '@/lib/format';
import { ServiceChip } from './audit/shared';

export function OverviewPage() {
  const me = useCurrentUser();
  const greeting = new Date().getHours() < 12 ? 'Good morning' : new Date().getHours() < 18 ? 'Good afternoon' : 'Good evening';
  return (
    <>
      <TopBar crumbs={[{ label: 'Overview' }]} />
      <PageHeader title={`${greeting}, ${me.firstName}`} description={`${roleLabel[me.role]} workspace · Singapore legal entity`} />
      {me.role === 'AGENT' && (
        <div className="mb-7 flex flex-wrap gap-2">
          <ButtonLink to="/app/clients/new" variant="primary" icon={<Plus className="size-3.5" />}>
            New client
          </ButtonLink>
          <ButtonLink to="/app/cases">Analyse NRIC</ButtonLink>
          <ButtonLink to="/app/meetings">Meeting prep</ButtonLink>
        </div>
      )}
      {me.role === 'AGENT' ? <AgentOverview /> : <AdminOverview />}
    </>
  );
}

function Stat({ label, value, to, icon }: { label: string; value?: number; to: string; icon: ReactNode }) {
  return (
    <Link to={to} className="group border-b border-line bg-white py-5 transition-colors hover:border-slate-400">
      <div className="flex items-center justify-between">
        <p className="eyebrow">{label}</p>
        <span className="text-ink-muted" aria-hidden>
          {icon}
        </span>
      </div>
      <p className="mt-3 text-3xl font-medium tracking-tight text-ink tnum">{value ?? '–'}</p>
      <p className="mt-1 flex items-center gap-1 text-xs text-ink-secondary group-hover:text-ink">
        Open <ArrowRight className="size-3" aria-hidden />
      </p>
    </Link>
  );
}

function AgentOverview() {
  const total = useQuery({
    queryKey: ['clients', 'segment-count', 'all', ''],
    queryFn: () => clientManagement.list({ page: 0, size: 1 }),
    select: (p) => p.page.totalElements,
  });
  const pending = useQuery({
    queryKey: ['clients', 'list', { verificationStatus: 'UNVERIFIED', page: 0, size: 5 }],
    queryFn: () => clientManagement.list({ verificationStatus: 'UNVERIFIED', page: 0, size: 5 }),
  });
  const recent = useQuery({
    queryKey: ['clients', 'list', { page: 0, size: 5 }],
    queryFn: () => clientManagement.list({ page: 0, size: 5 }),
  });
  const active = useQuery({
    queryKey: ['clients', 'segment-count', 'active', ''],
    queryFn: () => clientManagement.list({ lifecycle: 'ACTIVE', page: 0, size: 1 }),
    select: (p) => p.page.totalElements,
  });

  return (
    <div className="space-y-6">
      <div className="grid gap-4 sm:grid-cols-3">
        <Stat label="My clients" value={total.data} to="/app/clients" icon={<Users className="size-4" />} />
        <Stat label="Active clients" value={active.data} to="/app/clients?status=active" icon={<Users className="size-4" />} />
        <Stat
          label="Awaiting verification"
          value={pending.data?.page.totalElements}
          to="/app/clients?status=inactive"
          icon={<ShieldAlert className="size-4" />}
        />
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card>
          <div className="flex items-center justify-between border-b border-line px-5 py-4">
            <h2 className="text-sm font-semibold text-ink">Needs verification</h2>
            <ButtonLink to="/app/clients?status=inactive" size="sm">
              View all
            </ButtonLink>
          </div>
          {pending.isError ? (
            <ErrorPanel error={pending.error} className="m-4" />
          ) : pending.data?.items.length === 0 ? (
            <EmptyState title="All caught up" message="Every client you own is verified." />
          ) : (
            <ul className="divide-y divide-line-subtle">
              {pending.data?.items.map((c) => (
                <li key={c.clientId}>
                  <Link to={`/app/clients/${c.clientId}`} className="flex items-center gap-3 px-5 py-3 hover:bg-slate-50/70">
                    <Monogram text={initials(c.firstName, c.lastName)} tone="amber" />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-semibold text-ink">
                        {c.firstName} {c.lastName}
                      </span>
                      <span className="block font-mono text-[11px] text-ink-muted">Created {formatRelative(c.createdAt)}</span>
                    </span>
                    <VerificationPill status={c.verificationStatus} />
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>

        <Card>
          <div className="flex items-center justify-between border-b border-line px-5 py-4">
            <h2 className="text-sm font-semibold text-ink">Recently created</h2>
            <ButtonLink to="/app/clients/new" size="sm" variant="primary" icon={<Plus className="size-3" />}>
              Create Client
            </ButtonLink>
          </div>
          {recent.isError ? (
            <ErrorPanel error={recent.error} className="m-4" />
          ) : recent.data?.items.length === 0 ? (
            <EmptyState title="No clients yet" message="Create your first client to begin onboarding." />
          ) : (
            <ul className="divide-y divide-line-subtle">
              {recent.data?.items.map((c) => (
                <li key={c.clientId}>
                  <Link to={`/app/clients/${c.clientId}`} className="flex items-center gap-3 px-5 py-3 hover:bg-slate-50/70">
                    <Monogram text={initials(c.firstName, c.lastName)} />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-semibold text-ink">
                        {c.firstName} {c.lastName}
                      </span>
                      <span className="block truncate font-mono text-[11px] text-ink-muted">{c.email}</span>
                    </span>
                    <span className="font-mono text-[11px] text-ink-muted">{formatRelative(c.createdAt)}</span>
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </div>
  );
}

function AdminOverview() {
  const users = useQuery({ queryKey: ['users', 'list', 'overview'], queryFn: () => userManagement.listUsers(0, 100) });
  const audit = useQuery({ queryKey: ['audit', 'recent'], queryFn: () => userManagement.listAuditEvents(0, 6) });
  const items = users.data?.items ?? [];
  const pendingUsers = items.filter((u) => u.status === 'PENDING');
  const partial = (users.data?.totalItems ?? 0) > items.length;

  return (
    <div className="space-y-6">
      <div className="grid gap-4 sm:grid-cols-3">
        <Stat label="Team members" value={users.data?.totalItems} to="/app/team" icon={<UsersRound className="size-4" />} />
        <Stat
          label={partial ? 'Pending (first 100)' : 'Pending invitations'}
          value={users.data ? pendingUsers.length : undefined}
          to="/app/team"
          icon={<UserPlus className="size-4" />}
        />
        <Stat label="Audit events" value={audit.data?.totalItems} to="/app/audit" icon={<FileLock2 className="size-4" />} />
      </div>

      <div className="grid gap-4 lg:grid-cols-[1fr_1.4fr]">
        <Card>
          <div className="flex items-center justify-between border-b border-line px-5 py-4">
            <h2 className="text-sm font-semibold text-ink">Pending onboarding</h2>
            <ButtonLink to="/app/team/invite" size="sm" variant="primary" icon={<UserPlus className="size-3" />}>
              Invite User
            </ButtonLink>
          </div>
          {users.isError ? (
            <ErrorPanel error={users.error} className="m-4" />
          ) : pendingUsers.length === 0 ? (
            <EmptyState title="No pending invitations" message="Everyone invited has completed onboarding." />
          ) : (
            <ul className="divide-y divide-line-subtle">
              {pendingUsers.slice(0, 6).map((u) => (
                <li key={u.id}>
                  <Link to={`/app/team/${u.id}`} className="flex items-center gap-3 px-5 py-3 hover:bg-slate-50/70">
                    <Monogram text={initials(u.firstName, u.lastName)} tone="amber" />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-[13px] font-semibold text-ink">
                        {u.firstName} {u.lastName}
                      </span>
                      <span className="block truncate font-mono text-[11px] text-ink-muted">Invited {formatRelative(u.createdAt)}</span>
                    </span>
                    <UserStatusPill status={u.status} />
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>

        <Card>
          <div className="flex items-center justify-between border-b border-line px-5 py-4">
            <h2 className="text-sm font-semibold text-ink">Latest audit events</h2>
            <ButtonLink to="/app/audit" size="sm">
              Open log
            </ButtonLink>
          </div>
          {audit.isError ? (
            <ErrorPanel error={audit.error} className="m-4" />
          ) : (
            <ul className="divide-y divide-line-subtle">
              {audit.data?.items.map((e) => (
                <li key={e.eventId}>
                  <Link to={`/app/audit/${e.eventId}`} className="flex flex-wrap items-center gap-3 px-5 py-3 hover:bg-slate-50/70">
                    <span className="w-36 font-mono text-[11px] text-ink-muted tnum">{formatDateTime(e.occurredAt)}</span>
                    <ServiceChip service={e.sourceService} />
                    <span className="min-w-0 flex-1 truncate font-mono text-xs font-semibold text-ink">{e.action}</span>
                    <OutcomePill outcome={e.outcome} />
                  </Link>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </div>
  );
}
