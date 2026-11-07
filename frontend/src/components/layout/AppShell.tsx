import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useIsFetching, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  CalendarDays,
  LayoutGrid,
  LogOut,
  Menu,
  PanelLeftClose,
  PanelLeftOpen,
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
  DatabaseZap,
  Import,
  Keyboard,
  Search,
  Mic,
  Brain,
  SquarePen,
} from 'lucide-react';
import { API_MODE } from '@/api/http';
import { clientManagement } from '@/api/clientManagement';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser, useSession } from '@/auth/session';
import { initials, roleLabel } from '@/lib/format';
import { IconSwap } from '@/components/ui/Button';
import { Monogram } from '@/components/ui/misc';
import { useSpinToRest } from '@/components/ui/useSpinToRest';
import { TopBar, TopBarTargets } from './TopBarSlot';
import { type NavGroupSpec, type NavItem, railOnly, SidebarNav } from './SidebarNav';
import { DebriefButton, HeaderHint } from '@/components/memory/DebriefButton';
import { applyOrder, readOrders, SHORTCUT_SLOTS } from '@/lib/navOrder';
import { DEBRIEF_EVENT, isMac, matchShortcut, SHORTCUTS, type ShortcutAction, withShortcut } from '@/lib/shortcuts';
import { type Command, CommandPalette } from './CommandPalette';
import { ShortcutSheet } from './ShortcutSheet';
import { BrandIcon } from './BrandIcon';
import { ComplianceFooter } from './ComplianceFooter';

function useNavigation(): { core: NavItem[]; admin: NavItem[]; personal: NavItem[] } {
  const user = useCurrentUser();
  const isAgent = user.role === 'AGENT';
  const isAdmin = user.role === 'ADMIN' || user.role === 'ROOT_ADMIN';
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
  if (isAgent || isAdmin) core.push({ to: '/app/cases/inbox', label: 'Smart Case Desk', icon: Inbox });
  if (isAgent || isAdmin) core.push({ to: '/app/clients', label: 'Clients', icon: Users, count: clients.data });
  if (isAgent) {
    // Client Memory (the follow-ups board) took over from Outreach Today: memory items and callbacks. Campaigns and check-in workflows are not in the app.
    core.push({ to: '/app/follow-ups', label: 'Client Memory', icon: ListChecks, end: true });
  }
  const admin: NavItem[] = [];
  if (isAdmin) {
    admin.push({ to: '/app/team', label: 'Team', icon: UsersRound, count: team.data });
    admin.push({ to: '/app/audit', label: 'Audit log', icon: FileLock2 });
    admin.push({ to: '/app/import-runs', label: 'Import runs', icon: Import });
    admin.push({ to: '/app/lake', label: 'Ask the Lake', icon: DatabaseZap });
  }
  const personal: NavItem[] = [
    { to: '/app/profile', label: 'Profile', icon: UserRound, end: true },
    { to: '/app/profile/security', label: 'Security', icon: ShieldCheck },
  ];
  if (isAgent) personal.push({ to: '/app/profile/connected-apps', label: 'Connected apps', icon: Plug });
  return { core, admin, personal };
}

function navGroups({ core, admin, personal }: ReturnType<typeof useNavigation>): NavGroupSpec[] {
  return [
    { title: 'Workspace', items: core },
    ...(admin.length > 0 ? [{ title: 'Admin', items: admin }] : []),
    { title: 'Personal', items: personal },
  ];
}

/** Holding ⌥ this long shows the header's letters, matching the sidebar's numbers. */
const HINT_DELAY_MS = 120;
const isMacShell = isMac();

function useAltHeld(): boolean {
  const [held, setHeld] = useState(false);
  useEffect(() => {
    let timer: number | undefined;
    const hide = () => {
      window.clearTimeout(timer);
      setHeld(false);
    };
    const down = (e: KeyboardEvent) => {
      if (e.key === 'Alt' && !e.ctrlKey && !e.metaKey && !e.repeat) {
        window.clearTimeout(timer);
        timer = window.setTimeout(() => setHeld(true), HINT_DELAY_MS);
      } else if (e.key !== 'Alt') hide();
    };
    const up = (e: KeyboardEvent) => {
      if (e.key === 'Alt') hide();
    };
    window.addEventListener('keydown', down);
    window.addEventListener('keyup', up);
    window.addEventListener('blur', hide);
    return () => {
      hide();
      window.removeEventListener('keydown', down);
      window.removeEventListener('keyup', up);
      window.removeEventListener('blur', hide);
    };
  }, []);
  return held;
}

function Sidebar({ open, collapsed, onClose, onToggle }: { open: boolean; collapsed: boolean; onClose: () => void; onToggle: () => void }) {
  const user = useCurrentUser();
  const { signOut } = useSession();
  const groups = navGroups(useNavigation());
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
      className={`fixed inset-y-0 left-0 z-40 flex w-64 flex-col border-r border-line bg-subtle transition-[translate,width] duration-250 ease-(--ease-panel) lg:translate-x-0 ${railOnly(
        collapsed,
        'lg:w-16',
      )} ${open ? 'translate-x-0' : '-translate-x-full'}`}
      aria-label="Primary"
    >
      <div className={`flex h-14 items-center gap-2 border-b border-line px-4 ${railOnly(collapsed, 'lg:justify-center lg:px-0')}`}>
        <Link
          to="/app"
          className={`flex flex-1 items-center gap-2.5 text-sm font-semibold tracking-tight ${railOnly(collapsed, 'lg:hidden')}`}
          aria-label="Scrooge CRM home"
        >
          <BrandIcon size="size-6" />
          <span>
            Scrooge <span className="font-normal text-ink-secondary">CRM</span>
          </span>
        </Link>
        <button
          type="button"
          onClick={onToggle}
          aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          aria-expanded={!collapsed}
          title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
          className="hidden size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink lg:inline-flex transition-colors"
        >
          <IconSwap swapped={collapsed} from={PanelLeftClose} to={PanelLeftOpen} className="size-4" />
        </button>
        <button
          type="button"
          className="-mr-2 inline-flex size-8 items-center justify-center rounded-lg text-ink-secondary hover:bg-slate-100 hover:text-ink lg:hidden transition-colors"
          onClick={onClose}
          aria-label="Close navigation"
        >
          <X className="size-4" />
        </button>
      </div>

      <nav className={`flex-1 space-y-5 overflow-y-auto px-2.5 py-4 ${railOnly(collapsed, 'lg:px-2')}`}>
        <SidebarNav groups={groups} collapsed={collapsed} onNavigate={onClose} />
      </nav>

      <div className={`flex items-center gap-3 border-t border-line px-4 py-4 ${railOnly(collapsed, 'lg:flex-col lg:gap-2 lg:px-0')}`}>
        <Monogram text={initials(user.firstName, user.lastName)} tone="dark" />
        <div className={`min-w-0 flex-1 ${railOnly(collapsed, 'lg:hidden')}`}>
          <p className="truncate text-[13px] font-semibold text-ink">
            {user.firstName} {user.lastName}
          </p>
          <p className="truncate text-[11px] text-ink-secondary">{roleLabel[user.role]} • SG</p>
        </div>
        <NavLink
          to="/app/profile"
          onClick={onClose}
          className="inline-flex size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink transition-colors"
          aria-label="Profile settings"
        >
          <Settings className="size-4" />
        </NavLink>
        <button
          type="button"
          onClick={() => void handleSignOut()}
          disabled={signingOut}
          aria-busy={signingOut}
          className="inline-flex size-8 items-center justify-center rounded-lg text-ink-muted hover:bg-slate-100 hover:text-ink disabled:opacity-50 transition-colors"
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

/** A Smart Case Desk page. Below the inbox, the breadcrumb leads back to it, as on the Admin's read-only desk. */
export function CasePageFrame({ page, children }: { page?: ReactNode; children: ReactNode }) {
  return (
    <>
      <TopBar crumbs={page ? [{ label: 'Smart Case Desk', to: '/app/cases/inbox' }, { label: page }] : [{ label: 'Smart Case Desk' }]} />
      {children}
    </>
  );
}

const COLLAPSED_KEY = 'scrooge.sidebar.collapsed';

/** Whether the wide-screen sidebar is collapsed to icons, remembered in this browser when storage allows. */
function useCollapsedSidebar(): [boolean, () => void] {
  const [collapsed, setCollapsed] = useState(() => {
    try {
      return localStorage.getItem(COLLAPSED_KEY) === 'true';
    } catch {
      return false;
    }
  });
  useEffect(() => {
    try {
      localStorage.setItem(COLLAPSED_KEY, String(collapsed));
    } catch {
      // Private browsing or blocked storage: the choice lasts for this visit.
    }
  }, [collapsed]);
  return [collapsed, () => setCollapsed((c) => !c)];
}

export function AppShell() {
  const [navOpen, setNavOpen] = useState(false);
  const [collapsed, toggleCollapsed] = useCollapsedSidebar();
  const [crumbs, setCrumbs] = useState<HTMLElement | null>(null);
  const [actions, setActions] = useState<HTMLElement | null>(null);
  const queryClient = useQueryClient();
  const refreshSpin = useSpinToRest(useIsFetching() > 0);
  const location = useLocation();
  const readOnlyAdmin = useCurrentUser().role !== 'AGENT';
  // A client's own page offers Add to memory for that client instead.
  const onClientPage = /^\/app\/clients\/[0-9a-f-]{36}(\/|$)/i.test(location.pathname);
  const showDebrief = !readOnlyAdmin && !onClientPage;
  const navigate = useNavigate();
  const groups = navGroups(useNavigation());
  const altHeld = useAltHeld();
  const [debriefOpen, setDebriefOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [sheetOpen, setSheetOpen] = useState(false);

  const refresh = useCallback(() => void queryClient.invalidateQueries(), [queryClient]);
  // On a client's page the page owns Add to memory for that client; anywhere else the header's Debrief opens.
  const debrief = useCallback(() => {
    if (onClientPage) window.dispatchEvent(new CustomEvent(DEBRIEF_EVENT));
    else setDebriefOpen(true);
  }, [onClientPage]);

  const available = useMemo<ShortcutAction[]>(
    () => (readOnlyAdmin ? ['palette', 'refresh', 'help'] : ['palette', 'debrief', 'refresh', 'new-case', 'help']),
    [readOnlyAdmin],
  );
  const runRef = useRef<(action: ShortcutAction) => void>(() => {});
  runRef.current = (action) => {
    if (!available.includes(action)) return;
    if (action === 'palette') setPaletteOpen((o) => !o);
    else if (action === 'debrief') debrief();
    else if (action === 'refresh') refresh();
    else if (action === 'new-case') navigate('/app/cases/new');
    else setSheetOpen(true);
  };
  useEffect(() => {
    const down = (e: KeyboardEvent) => {
      const action = matchShortcut(e);
      if (!action || e.defaultPrevented) return;
      // Another dialog is open: leave its keys alone, except ⌘K closing the palette itself.
      const modal = document.querySelector('dialog[open]');
      if (modal && !(action === 'palette' && modal.getAttribute('aria-label') === 'Command palette')) return;
      e.preventDefault();
      runRef.current(action);
    };
    window.addEventListener('keydown', down);
    return () => window.removeEventListener('keydown', down);
  }, []);

  // biome-ignore lint/correctness/useExhaustiveDependencies: rebuilt as the palette opens, so a reordered sidebar shows up
  const commands = useMemo<Command[]>(() => {
    const list: Command[] = [];
    if (!readOnlyAdmin) {
      list.push({
        id: 'debrief',
        group: 'Actions',
        label: onClientPage ? 'Add to memory for this client' : 'Debrief',
        icon: onClientPage ? Brain : Mic,
        shortcut: 'debrief',
        run: debrief,
      });
      list.push({
        id: 'new-case',
        group: 'Actions',
        label: 'New case',
        icon: SquarePen,
        shortcut: 'new-case',
        run: () => navigate('/app/cases/new'),
      });
    }
    list.push({ id: 'refresh', group: 'Actions', label: 'Refresh data', icon: RefreshCw, shortcut: 'refresh', run: refresh });
    list.push({
      id: 'help',
      group: 'Actions',
      label: 'Keyboard shortcuts',
      icon: Keyboard,
      shortcut: 'help',
      run: () => setSheetOpen(true),
    });
    // Pages in the sidebar's saved order, so the ⌥ numbers shown here are the ones that work.
    const saved = readOrders();
    const pages = groups.flatMap((g) => applyOrder(g.items, saved[g.title]));
    pages.forEach((item, i) =>
      list.push({
        id: item.to,
        group: 'Go to',
        label: item.label,
        icon: item.icon,
        shortcut: i < SHORTCUT_SLOTS ? i + 1 : undefined,
        run: () => navigate(item.to),
      }),
    );
    return list;
  }, [readOnlyAdmin, onClientPage, debrief, refresh, navigate, paletteOpen]);

  return (
    <TopBarTargets.Provider value={{ crumbs, actions }}>
      <div className="min-h-screen bg-canvas">
        <a
          href="#main"
          className="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-50 focus:rounded-lg focus:bg-white focus:px-3 focus:py-2"
        >
          Skip to content
        </a>
        <Sidebar open={navOpen} collapsed={collapsed} onClose={() => setNavOpen(false)} onToggle={toggleCollapsed} />
        {navOpen && (
          <div
            className="fixed inset-0 z-30 animate-[fade-in_250ms_var(--ease-panel)] bg-slate-900/30 lg:hidden"
            onClick={() => setNavOpen(false)}
            aria-hidden
          />
        )}

        <div
          className={`flex min-h-screen flex-col transition-[padding] duration-250 ease-(--ease-panel) ${collapsed ? 'lg:pl-16' : 'lg:pl-64'}`}
        >
          <header className="sticky top-0 z-20 flex h-14 items-center gap-3 border-b border-line bg-white px-4 lg:px-8">
            <button
              type="button"
              className="inline-flex size-8 items-center justify-center rounded-lg text-ink-secondary hover:bg-slate-100 lg:hidden transition-colors"
              onClick={() => setNavOpen(true)}
              aria-label="Open navigation"
            >
              <Menu className="size-4" />
            </button>
            <div ref={setCrumbs} className="flex min-w-0 flex-1 items-center gap-3" />
            <div className="hidden items-center gap-3 md:flex">
              <button
                type="button"
                onClick={() => setPaletteOpen(true)}
                className="inline-flex h-8 items-center gap-2 rounded-lg border border-line pr-1.5 pl-2.5 text-[13px] text-ink-muted hover:bg-slate-50 hover:text-ink transition-colors"
                aria-label="Open the command palette"
                aria-keyshortcuts={SHORTCUTS.palette.aria(true)}
              >
                <Search className="size-3.5" aria-hidden />
                <span className="hidden lg:inline">Search or jump to…</span>
                <span className="ml-2 inline-flex gap-0.5" aria-hidden>
                  <kbd className="grid h-5 min-w-5 place-items-center rounded border border-line bg-white px-1 font-sans text-[11px] font-medium text-ink-secondary">
                    {SHORTCUTS.palette.keys(isMacShell)[0]}
                  </kbd>
                  <kbd className="grid h-5 min-w-5 place-items-center rounded border border-line bg-white px-1 font-sans text-[11px] font-medium text-ink-secondary">
                    K
                  </kbd>
                </span>
              </button>
              <button
                type="button"
                onClick={refresh}
                className="relative inline-flex size-8 items-center justify-center rounded-lg border border-line text-ink-secondary hover:bg-slate-50 hover:text-ink transition-colors"
                aria-label="Refresh data"
                title={withShortcut('Refresh data', 'refresh')}
                aria-keyshortcuts={SHORTCUTS.refresh.aria(true)}
              >
                <RefreshCw {...refreshSpin} className={`size-3.5 ${refreshSpin.className}`} />
                <HeaderHint shown={altHeld} letter="R" />
              </button>
              {/* Separates refresh from Debrief and the page's own actions; with neither, it would dangle. */}
              <span className={`h-5 w-px bg-line ${showDebrief ? '' : '[header:has([data-top-actions]:empty)_&]:hidden'}`} aria-hidden />
            </div>
            {showDebrief && <DebriefButton open={debriefOpen} onOpenChange={setDebriefOpen} hint={altHeld} />}
            <div ref={setActions} data-top-actions className="flex items-center gap-2" />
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
            {readOnlyAdmin && location.pathname.startsWith('/app/cases') && (
              <div role="note" className="mb-6 rounded-lg border border-line bg-slate-50 p-3 text-sm text-ink-secondary">
                Read-only administrator access. Actions are restricted to Agents.
              </div>
            )}
            <Outlet />
          </main>
          <ComplianceFooter />
        </div>
      </div>
      <CommandPalette open={paletteOpen} onClose={() => setPaletteOpen(false)} commands={commands} />
      <ShortcutSheet open={sheetOpen} onClose={() => setSheetOpen(false)} actions={available} />
    </TopBarTargets.Provider>
  );
}
