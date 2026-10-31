import { outreach } from '@/api/outreach';
import { useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom';
import { useIsFetching, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CalendarDays,
  LayoutGrid,
  LogOut,
  Menu,
  Plug,
  RefreshCw,
  Settings,
  ShieldCheck,
  UserRound,
  Users,
  UsersRound,
  X,
  FileLock2,
  Inbox,
  ListChecks,
  Megaphone,
  ShieldOff,
  DatabaseZap,
} from 'lucide-react';
import { API_MODE } from '@/api/http';
import { clientManagement } from '@/api/clientManagement';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser, useSession } from '@/auth/session';
import { initials, roleLabel } from '@/lib/format';
import { Monogram } from '@/components/ui/misc';
import { TopBarTargets } from './TopBarSlot';
import { DebriefButton } from '@/components/memory/DebriefButton';
import { BrandIcon } from './BrandIcon';
import { ComplianceFooter } from './ComplianceFooter';

interface NavItem {
  to: string;
  label: string;
  icon: typeof LayoutGrid;
  count?: number;
  end?: boolean;
  preview?: boolean;
}

function useNavigation(): { core: NavItem[]; admin: NavItem[]; personal: NavItem[] } {
  const user = useCurrentUser();
  const isAgent = user.role === 'AGENT';
  const isAdmin = user.role === 'ADMIN' || user.role === 'ROOT_ADMIN';
  const outreachVisible = useLocation().pathname.startsWith('/app/outreach');

  const outreachQueue = useQuery({
    queryKey: ['outreach', 'queue', ''],
    queryFn: () => outreach.today({ limit: 50 }),
    enabled: isAgent && outreachVisible,
  });
  const clients = useQuery({
    queryKey: ['clients', 'count'],
    queryFn: () => clientManagement.list({ page: 0, size: 1 }),
    enabled: isAgent || isAdmin,
    select: (p) => p.page.totalElements,
  });
  const team = useQuery({
    queryKey: ['users', 'count'],
    queryFn: () => userManagement.listUsers(0, 1),
    enabled: isAdmin,
    select: (p) => p.totalItems,
  });

  const core: NavItem[] = [{ to: '/app', label: 'Overview', icon: LayoutGrid, end: true }];
  if (isAgent) core.push({ to: '/app/calendar', label: 'Calendar', icon: CalendarDays });
  if (isAgent || isAdmin) core.push({ to: '/app/cases/inbox', label: 'Client requests', icon: Inbox });
  if (isAgent || isAdmin) core.push({ to: '/app/clients', label: 'Clients', icon: Users, count: clients.data });
  if (isAgent) {
    core.push({ to: '/app/outreach', label: 'Outreach Today', icon: ListChecks, end: true, count: outreachQueue.data?.items.length });
    // Campaigns are worked from Outreach Today, which lists each running campaign; there is no separate menu item.
    core.push({ to: '/app/outreach/workflows', label: 'Check-in workflows', icon: ListChecks });
  }
  const admin: NavItem[] = [];
  if (isAdmin) {
    admin.push({ to: '/app/outreach/admin/campaigns', label: 'Campaign Admin', icon: Megaphone });
    admin.push({ to: '/app/outreach/admin/workflows', label: 'Check-in workflows', icon: ListChecks });
    admin.push({ to: '/app/outreach/admin/closures', label: 'Outreach Closures', icon: ShieldOff });
    admin.push({ to: '/app/team', label: 'Team', icon: UsersRound, count: team.data });
    admin.push({ to: '/app/audit', label: 'Audit log', icon: FileLock2 });
    admin.push({ to: '/app/lake', label: 'Ask the lake', icon: DatabaseZap });
  }
  const personal: NavItem[] = [
    { to: '/app/profile', label: 'Profile', icon: UserRound, end: true },
    { to: '/app/profile/security', label: 'Security', icon: ShieldCheck },
  ];
  if (isAgent) personal.push({ to: '/app/profile/connected-apps', label: 'Connected apps', icon: Plug });
  return { core, admin, personal };
}

function NavGroup({ title, items, onNavigate }: { title: string; items: NavItem[]; onNavigate: () => void }) {
  return (
    <div>
      <p className="eyebrow mb-2 px-3">{title}</p>
      <ul className="space-y-0.5">
        {items.map((item) => (
          <li key={item.to}>
            <NavLink
              to={item.to}
              end={item.end}
              onClick={onNavigate}
              className={({ isActive }) =>
                `flex items-center gap-3 rounded-lg px-3 py-2 text-sm transition-colors ${
                  isActive ? 'bg-white font-medium text-ink ring-1 ring-line' : 'text-slate-600 hover:bg-slate-50 hover:text-slate-900'
                }`
              }
            >
              <item.icon className="size-4 shrink-0" aria-hidden />
              <span className="flex-1 truncate">{item.label}</span>
              {item.preview && <span className="text-[10px] font-normal text-ink-muted">Preview</span>}
              {item.count !== undefined && (
                <span className="rounded-full bg-slate-100 px-2 py-0.5 font-mono text-xs text-slate-600 tnum">{item.count}</span>
              )}
            </NavLink>
          </li>
        ))}
      </ul>
    </div>
  );
}

function Sidebar({ open, onClose }: { open: boolean; onClose: () => void }) {
  const user = useCurrentUser();
  const { signOut } = useSession();
  const { core, admin, personal } = useNavigation();
  const [signingOut, setSigningOut] = useState(false);
  const [signOutError, setSignOutError] = useState<string | null>(null);

  async function handleSignOut() {
    if (signingOut) return;
    setSigningOut(true);
    setSignOutError(null);
    try {
      await signOut('logout');
    } catch {
      setSignOutError('We could not finish signing out. Try again.');
    } finally {
      setSigningOut(false);
    }
  }

  return (
    <aside
      className={`fixed inset-y-0 left-0 z-40 flex w-64 flex-col border-r border-line bg-[#fafaf9] transition-transform lg:translate-x-0 ${
        open ? 'translate-x-0' : '-translate-x-full'
      }`}
      aria-label="Primary"
    >
      <div className="flex h-14 items-center border-b border-line px-5">
        <Link to="/app" className="flex flex-1 items-center gap-2.5 text-sm font-semibold tracking-tight" aria-label="Scrooge CRM home">
          <BrandIcon size="size-7" />
          <span>
            Scrooge <span className="font-normal text-ink-secondary">CRM</span>
          </span>
        </Link>
        <button type="button" className="lg:hidden" onClick={onClose} aria-label="Close navigation">
          <X className="size-4 text-ink-secondary" />
        </button>
      </div>

      <nav className="flex-1 space-y-6 overflow-y-auto px-3 py-5">
        <NavGroup title="Workspace" items={core} onNavigate={onClose} />
        {admin.length > 0 && <NavGroup title="Admin" items={admin} onNavigate={onClose} />}
        <NavGroup title="Personal" items={personal} onNavigate={onClose} />
      </nav>

      <div className="flex items-center gap-3 border-t border-line px-4 py-4">
        <Monogram text={initials(user.firstName, user.lastName)} tone="dark" />
        <div className="min-w-0 flex-1">
          <p className="truncate text-[13px] font-semibold text-ink">
            {user.firstName} {user.lastName}
          </p>
          <p className="truncate text-[11px] text-ink-secondary">{roleLabel[user.role]} • SG</p>
        </div>
        <NavLink
          to="/app/profile"
          onClick={onClose}
          className="inline-flex size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink"
          aria-label="Profile settings"
        >
          <Settings className="size-4" />
        </NavLink>
        <button
          type="button"
          onClick={() => void handleSignOut()}
          disabled={signingOut}
          aria-busy={signingOut}
          className="inline-flex size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink disabled:opacity-50"
          aria-label="Log out"
          title="Log out"
        >
          <LogOut className="size-4" />
        </button>
      </div>
      {signOutError && (
        <p role="alert" className="px-4 pb-4 text-xs text-rose-700">
          {signOutError}
        </p>
      )}
    </aside>
  );
}

export function CasePageFrame({ breadcrumb, children }: { breadcrumb: ReactNode; children: ReactNode }) {
  return (
    <>
      <TopBarTargets.Consumer>
        {({ crumbs }) => (crumbs ? createPortal(<span className="text-[13px] font-medium text-ink">{breadcrumb}</span>, crumbs) : null)}
      </TopBarTargets.Consumer>
      {children}
    </>
  );
}

export function AppShell() {
  const [navOpen, setNavOpen] = useState(false);
  const [crumbs, setCrumbs] = useState<HTMLElement | null>(null);
  const [actions, setActions] = useState<HTMLElement | null>(null);
  const queryClient = useQueryClient();
  const fetching = useIsFetching();
  const location = useLocation();
  const readOnlyAdmin = useCurrentUser().role !== 'AGENT';
  const isCaseWorkspace =
    location.pathname.startsWith('/app/cases/inbox') ||
    location.pathname.startsWith('/app/cases/CASE-') ||
    location.pathname.startsWith('/app/specialist');
  // A client's own page offers Add to memory for that client instead.
  const onClientPage = /^\/app\/clients\/[0-9a-f-]{36}(\/|$)/i.test(location.pathname);
  const isSpecialist = location.pathname.startsWith('/app/specialist') || new URLSearchParams(location.search).get('view') === 'specialist';

  return (
    <TopBarTargets.Provider value={{ crumbs, actions }}>
      <div className="min-h-screen bg-canvas">
        <a
          href="#main"
          className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:rounded-lg focus:bg-white focus:px-3 focus:py-2"
        >
          Skip to content
        </a>
        <Sidebar open={navOpen} onClose={() => setNavOpen(false)} />
        {navOpen && <div className="fixed inset-0 z-30 bg-slate-900/30 lg:hidden" onClick={() => setNavOpen(false)} aria-hidden />}

        <div className="flex min-h-screen flex-col lg:pl-64">
          <header className="sticky top-0 z-20 flex h-14 items-center gap-3 border-b border-line bg-white px-4 lg:px-8">
            <button
              type="button"
              className="inline-flex size-8 items-center justify-center rounded-lg text-ink-secondary hover:bg-slate-100 lg:hidden"
              onClick={() => setNavOpen(true)}
              aria-label="Open navigation"
            >
              <Menu className="size-4" />
            </button>
            <div ref={setCrumbs} className="flex min-w-0 flex-1 items-center gap-3" />
            {isCaseWorkspace && !readOnlyAdmin && (
              <fieldset aria-label="Workspace view" className="m-0 flex min-w-0 shrink-0 rounded-lg border border-line bg-slate-50 p-0.5">
                <Link
                  to="/app/cases/inbox"
                  aria-current={!isSpecialist ? 'page' : undefined}
                  className={`rounded-md px-2.5 py-1 text-xs font-medium ${!isSpecialist ? 'bg-white text-ink shadow-sm' : 'text-ink-secondary hover:text-ink'}`}
                >
                  Agent
                </Link>
                <Link
                  to="/app/specialist"
                  aria-current={isSpecialist ? 'page' : undefined}
                  className={`rounded-md px-2.5 py-1 text-xs font-medium ${isSpecialist ? 'bg-white text-ink shadow-sm' : 'text-ink-secondary hover:text-ink'}`}
                >
                  Specialist
                </Link>
              </fieldset>
            )}
            <div className="hidden items-center gap-3 md:flex">
              <button
                type="button"
                onClick={() => void queryClient.invalidateQueries()}
                className="inline-flex size-8 items-center justify-center rounded-lg border border-line text-ink-secondary hover:bg-slate-50 hover:text-ink"
                aria-label="Refresh data"
                title="Refresh data"
              >
                <RefreshCw className={`size-3.5 ${fetching ? 'animate-spin' : ''}`} />
              </button>
              <span className="h-5 w-px bg-line" aria-hidden />
            </div>
            {!readOnlyAdmin && !onClientPage && <DebriefButton />}
            <div ref={setActions} className="flex items-center gap-2" />
          </header>

          <main id="main" className="mx-auto w-full max-w-[1440px] flex-1 px-4 py-8 sm:px-6 lg:px-10">
            {API_MODE === 'mock' && (
              <div
                role="note"
                className="mb-6 flex flex-wrap items-center justify-between gap-2 border-b border-line pb-3 text-xs text-ink-secondary"
              >
                <span>Demo workspace · Sample data</span>
                <span>Features configured for live services can still send requests.</span>
              </div>
            )}
            {(location.pathname.startsWith('/app/specialist') || (location.pathname.startsWith('/app/cases/') && isSpecialist)) && (
              <div role="note" className="mb-6 border-l-2 border-line pl-3 text-sm text-ink-secondary">
                Workflow preview. Specialist handover actions use sample data; no messages are sent or real accounts changed.
              </div>
            )}
            {readOnlyAdmin &&
              (location.pathname.startsWith('/app/cases') ||
                (location.pathname.startsWith('/app/outreach') && !location.pathname.startsWith('/app/outreach/admin/'))) && (
                <div role="note" className="mb-6 rounded-lg border border-line bg-slate-50 p-3 text-sm text-ink-secondary">
                  Read-only administrator access. Actions are restricted to Agents.
                </div>
              )}
            <Outlet />
          </main>
          <ComplianceFooter />
        </div>
      </div>
    </TopBarTargets.Provider>
  );
}
