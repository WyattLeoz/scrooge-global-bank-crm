import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, FileLock2, Plus, UserPlus, UsersRound } from 'lucide-react';
import { allMyClients, clientManagement } from '@/api/clientManagement';
import { outreach } from '@/api/outreach';
import type { Client, VerificationStatus } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { FollowUpsCard } from '@/components/followUps/FollowUpsCard';
import { MeetingBriefsCard } from '@/components/memory/MeetingBrief';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { LifecycleStatus, OutcomePill, Pill, UserStatusPill, VerificationPill } from '@/components/ui/Badge';
import { arrowNudge, ButtonLink } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { type Column, DataTable } from '@/components/ui/DataTable';
import { EmptyState, ErrorPanel, Monogram } from '@/components/ui/misc';
import { formatDateTime, formatRelative, initials, roleLabel } from '@/lib/format';
import { ServiceChip } from './audit/shared';

export function OverviewPage() {
  const me = useCurrentUser();
  const greeting = new Date().getHours() < 12 ? 'Good morning' : new Date().getHours() < 18 ? 'Good afternoon' : 'Good evening';
  return (
    <>
      <TopBar crumbs={[{ label: 'Overview' }]} />
      <PageHeader
        title={`${greeting}, ${me.firstName}`}
        description={`${roleLabel[me.role]} workspace · Singapore legal entity`}
        actions={
          me.role === 'AGENT' && (
            <ButtonLink to="/app/clients/new" variant="primary" icon={<Plus className="size-3.5" />}>
              New client
            </ButtonLink>
          )
        }
      />
      {me.role === 'AGENT' ? <AgentOverview /> : <AdminOverview />}
    </>
  );
}

function Stat({ label, value, to, icon }: { label: string; value?: number; to: string; icon: ReactNode }) {
  return (
    <Link to={to} className="group group/arrow border-b border-line bg-white py-5 transition-colors hover:border-slate-400">
      <div className="flex items-center justify-between">
        <p className="eyebrow">{label}</p>
        <span className="text-ink-muted" aria-hidden>
          {icon}
        </span>
      </div>
      <p className="mt-3 text-3xl font-medium tracking-tight text-ink tnum">{value ?? '–'}</p>
      <p className="mt-1 flex items-center gap-1 text-xs text-ink-secondary transition-colors group-hover:text-ink">
        Open <ArrowRight className={`size-3 ${arrowNudge}`} aria-hidden />
      </p>
    </Link>
  );
}

/** A stat card for the Agent overview: the figure, a one-line note, and a trend only when there is real history. */
function StatCard({ label, value, note, trend, to }: { label: string; value?: number; note?: ReactNode; trend?: number[]; to: string }) {
  return (
    <Link
      to={to}
      className="flex flex-col gap-1 rounded-lg border border-line bg-white p-4 transition-colors hover:border-slate-300 hover:bg-slate-50/50"
    >
      <h3 className="text-[13px] text-ink-secondary">{label}</h3>
      <div className="flex items-end justify-between gap-3">
        <p className="text-[26px] leading-tight font-semibold tracking-tight text-ink tnum">{value ?? '–'}</p>
        {trend && <Sparkline values={trend} />}
      </div>
      <p className="flex min-h-[22px] items-center gap-1.5 text-xs text-ink-secondary">{note}</p>
    </Link>
  );
}

function Sparkline({ values }: { values: number[] }) {
  const w = 96;
  const h = 32;
  const min = Math.min(...values);
  const span = Math.max(...values) - min || 1;
  const points = values.map((v, i) => `${((i / (values.length - 1)) * w).toFixed(1)} ${(2 + (1 - (v - min) / span) * (h - 4)).toFixed(1)}`);
  const line = `M${points.join(' L')}`;
  return (
    <svg viewBox={`0 0 ${w} ${h}`} className="h-8 w-24 shrink-0 overflow-visible text-accent" aria-hidden>
      <path d={`${line} L${w} ${h} L0 ${h} Z`} fill="currentColor" fillOpacity={0.1} />
      <path d={line} fill="none" stroke="currentColor" strokeWidth={1.5} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

const TREND_WEEKS = 12;
const DAY = 86_400_000;

/** How many of these clients existed at the end of each of the last weeks: real history from when each was created. */
function clientsByWeek(clients: Client[], now = Date.now()) {
  return Array.from({ length: TREND_WEEKS }, (_, i) => {
    const end = now - (TREND_WEEKS - 1 - i) * 7 * DAY;
    return clients.filter((c) => Date.parse(c.createdAt) <= end).length;
  });
}

/** Verification problems first, then the most recently changed. */
const ATTENTION: Partial<Record<VerificationStatus, number>> = {
  REJECTED: 0,
  MANUAL_REVIEW_REQUIRED: 1,
  UNVERIFIED: 2,
  PENDING_SUBMISSION: 3,
  PROCESSING: 4,
};
const TABLE_ROWS = 8;

function AgentOverview() {
  const total = useQuery({
    queryKey: ['clients', 'segment-count', 'all', ''],
    queryFn: () => clientManagement.list({ page: 0, size: 1 }),
    select: (p) => p.page.totalElements,
  });
  const pending = useQuery({
    queryKey: ['clients', 'segment-count', 'unverified', ''],
    queryFn: () => clientManagement.list({ verificationStatus: 'UNVERIFIED', page: 0, size: 1 }),
    select: (p) => p.page.totalElements,
  });
  // Shared with Follow-ups and the calendar, so Overview adds no extra client requests.
  const clients = useQuery({ queryKey: ['calendar', 'clients'], queryFn: allMyClients });
  const summary = useQuery({ queryKey: ['outreach', 'summary'], queryFn: outreach.summary });

  const all = clients.data ?? [];
  // Only draw history when every client is loaded; a capped list would understate it.
  const complete = clients.data !== undefined && total.data !== undefined && all.length === total.data;
  const monthAgo = Date.now() - 30 * DAY;
  const newThisMonth = all.filter((c) => Date.parse(c.createdAt) >= monthAgo).length;
  const manualReview = all.filter((c) => c.verificationStatus === 'MANUAL_REVIEW_REQUIRED').length;
  const callbacks = summary.data?.totals.callbacksDueToday;
  // A record missing its update time sorts last rather than breaking the page.
  const attention = [...all]
    .sort(
      (a, b) =>
        (ATTENTION[a.verificationStatus] ?? 9) - (ATTENTION[b.verificationStatus] ?? 9) ||
        (b.updatedAt ?? '').localeCompare(a.updatedAt ?? ''),
    )
    .slice(0, TABLE_ROWS);

  const columns: Column<Client>[] = [
    {
      key: 'client',
      header: 'Client',
      hideOnCard: true,
      cell: (c) => (
        <Link to={`/app/clients/${c.clientId}`} className="flex min-w-0 items-center gap-2.5 hover:underline">
          <Monogram text={initials(c.firstName, c.lastName)} />
          <span className="min-w-0">
            <span className="block truncate font-semibold text-ink">
              {c.firstName} {c.lastName}
            </span>
            <span className="block truncate text-xs text-ink-muted">{c.email}</span>
          </span>
        </Link>
      ),
    },
    { key: 'verification', header: 'Verification', cell: (c) => <VerificationPill status={c.verificationStatus} /> },
    { key: 'lifecycle', header: 'Lifecycle', cell: (c) => <LifecycleStatus lifecycle={c.lifecycle} /> },
    { key: 'updated', header: 'Updated', align: 'right', cell: (c) => <span className="tnum">{formatRelative(c.updatedAt)}</span> },
  ];

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1.7fr)_minmax(0,1fr)]">
        <FollowUpsCard />
        <div className="grid gap-4 sm:grid-cols-3 lg:grid-cols-1">
          <StatCard
            label="My clients"
            value={total.data}
            to="/app/clients"
            trend={complete && all.length > 1 ? clientsByWeek(all) : undefined}
            note={
              clients.data && (
                <>
                  <Pill tone="emerald">+{newThisMonth}</Pill> in the last 30 days
                </>
              )
            }
          />
          <StatCard
            label="Contacted this week"
            value={summary.data?.totals.contactedThisWeek}
            to="/app/follow-ups"
            note={
              callbacks !== undefined && (
                <>
                  <Pill tone={callbacks > 0 ? 'amber' : 'slate'}>{callbacks}</Pill> callback{callbacks === 1 ? '' : 's'} due today
                </>
              )
            }
          />
          <StatCard
            label="Awaiting verification"
            value={pending.data}
            to="/app/clients?status=inactive"
            note={
              clients.data && (
                <>
                  <Pill tone={manualReview > 0 ? 'amber' : 'slate'}>{manualReview}</Pill> need{manualReview === 1 ? 's' : ''} manual review
                </>
              )
            }
          />
        </div>
      </div>

      <MeetingBriefsCard />

      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-start justify-between gap-3 px-4 pt-4 pb-3">
          <div>
            <h2 className="text-sm font-semibold text-ink">Your clients</h2>
            <p className="text-[13px] text-ink-muted">Verification problems first, then the most recently updated</p>
          </div>
          <ButtonLink to="/app/clients" size="sm" variant="ghost" className="group/arrow">
            {total.data !== undefined ? `All ${total.data} clients` : 'All clients'}
            <ArrowRight className={`size-3.5 ${arrowNudge}`} aria-hidden />
          </ButtonLink>
        </div>
        {clients.isError ? (
          <ErrorPanel error={clients.error} className="m-4" />
        ) : (
          // The card edge closes the table, so its own bottom rule tucks under it.
          <div className="-mb-px">
            <DataTable
              caption="Your clients, verification problems first"
              columns={columns}
              rows={attention}
              rowKey={(c) => c.clientId}
              loading={clients.isPending}
              cardTitle={(c) => (
                <Link to={`/app/clients/${c.clientId}`} className="text-[13px] font-semibold text-ink">
                  {c.firstName} {c.lastName}
                </Link>
              )}
              empty={<EmptyState title="No clients yet" message="Create your first client to begin onboarding." />}
            />
          </div>
        )}
      </Card>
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

      <div className="grid gap-4 lg:grid-cols-2">
        <Card>
          <div className="flex items-center justify-between border-b border-line px-5 py-4">
            <h2 className="text-sm font-semibold text-ink">Pending onboarding</h2>
            <ButtonLink to="/app/team/invite" size="sm" variant="primary" icon={<UserPlus className="size-3" />}>
              Invite user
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
                  <Link to={`/app/team/${u.id}`} className="flex items-center gap-3 px-5 py-3 hover:bg-slate-50/70 transition-colors">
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
                  <Link
                    to={`/app/audit/${e.eventId}`}
                    className="flex flex-wrap items-center gap-3 px-5 py-3 hover:bg-slate-50/70 transition-colors"
                  >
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
