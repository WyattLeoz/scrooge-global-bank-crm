import { AdminCaseInboxPage, AdminCaseDetailPage } from '@/pages/admin/ReadOnlyWorkspaces';
import { lazy, Suspense, type ReactNode } from 'react';
import { Navigate, Route, Routes, useLocation, useSearchParams } from 'react-router-dom';
import { Loader2, Lock, ShieldAlert } from 'lucide-react';
import type { UserRole } from '@/api/types';
import { useSession } from '@/auth/session';
import { AppShell } from '@/components/layout/AppShell';
import { TopBar } from '@/components/layout/TopBarSlot';
import { ButtonLink } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { roleLabel } from '@/lib/format';
const LoginPage = lazy(() => import('@/pages/auth/LoginPage').then((module) => ({ default: module.LoginPage })));
import { ForgotPasswordPage, ResetPasswordPage } from '@/pages/auth/PasswordResetPages';
const OverviewPage = lazy(() => import('@/pages/OverviewPage').then((module) => ({ default: module.OverviewPage })));
const CalendarPage = lazy(() => import('@/pages/CalendarPage').then((module) => ({ default: module.CalendarPage })));
const ClientTransferPage = lazy(() => import('@/pages/clients/ClientHandover').then((module) => ({ default: module.ClientTransferPage })));
const ClientRegistryPage = lazy(() =>
  import('@/pages/clients/ClientRegistryPage').then((module) => ({ default: module.ClientRegistryPage })),
);
const ClientDetailPage = lazy(() => import('@/pages/clients/ClientDetailPage').then((module) => ({ default: module.ClientDetailPage })));
const ClientFormPage = lazy(() => import('@/pages/clients/ClientFormPage').then((module) => ({ default: module.ClientFormPage })));
const OpenAccountPage = lazy(() => import('@/pages/accounts/OpenAccountPage').then((module) => ({ default: module.OpenAccountPage })));
const AccountDetailPage = lazy(() =>
  import('@/pages/accounts/AccountDetailPage').then((module) => ({ default: module.AccountDetailPage })),
);
const TeamDirectoryPage = lazy(() => import('@/pages/team/TeamDirectoryPage').then((module) => ({ default: module.TeamDirectoryPage })));
const InviteUserPage = lazy(() => import('@/pages/team/InviteUserPage').then((module) => ({ default: module.InviteUserPage })));
const UserDetailPage = lazy(() => import('@/pages/team/UserDetailPage').then((module) => ({ default: module.UserDetailPage })));
const AuditLogPage = lazy(() => import('@/pages/audit/AuditLogPage').then((module) => ({ default: module.AuditLogPage })));
const AuditEventPage = lazy(() => import('@/pages/audit/AuditEventPage').then((module) => ({ default: module.AuditEventPage })));
const ProfilePage = lazy(() => import('@/pages/profile/ProfilePage').then((module) => ({ default: module.ProfilePage })));
const SecurityPage = lazy(() => import('@/pages/profile/SecurityPage').then((module) => ({ default: module.SecurityPage })));
const ConnectedAppsPage = lazy(() => import('@/pages/profile/ConnectedAppsPage').then((module) => ({ default: module.ConnectedAppsPage })));
import { StoreProvider, ToastProvider as CaseToastProvider } from './api';
const CaseInboxPage = lazy(() => import('@/pages/CaseInboxPage').then((module) => ({ default: module.CaseInboxPage })));
const CaseWorkPage = lazy(() => import('@/pages/CaseWorkPage').then((module) => ({ default: module.CaseWorkPage })));
const NewCasePage = lazy(() => import('@/pages/NewCasePage').then((module) => ({ default: module.NewCasePage })));
const PriorityRulesPage = lazy(() => import('@/pages/PriorityRulesPage').then((module) => ({ default: module.PriorityRulesPage })));
const CaseDetailPage = lazy(() => import('@/pages/CaseDetailPage').then((module) => ({ default: module.CaseDetailPage })));
const SpecialistReviewPage = lazy(() =>
  import('@/pages/SpecialistReviewPage').then((module) => ({ default: module.SpecialistReviewPage })),
);
const WorkflowPage = lazy(() => import('@/pages/outreach/WorkflowPage').then((module) => ({ default: module.WorkflowPage })));
const TodayPage = lazy(() => import('@/pages/outreach/AgentPages').then((module) => ({ default: module.TodayPage })));
const CampaignsPage = lazy(() => import('@/pages/outreach/AgentPages').then((module) => ({ default: module.CampaignsPage })));
const CampaignDashboardPage = lazy(() =>
  import('@/pages/outreach/AgentPages').then((module) => ({ default: module.CampaignDashboardPage })),
);
const ClientOutreachPage = lazy(() =>
  import('@/pages/outreach/ClientOutreachPage').then((module) => ({ default: module.ClientOutreachPage })),
);
const CampaignAdminListPage = lazy(() =>
  import('@/pages/outreach/admin/CampaignPages').then((module) => ({ default: module.CampaignAdminListPage })),
);
const CampaignEditorPage = lazy(() =>
  import('@/pages/outreach/admin/CampaignPages').then((module) => ({ default: module.CampaignEditorPage })),
);
const CampaignStatsPage = lazy(() =>
  import('@/pages/outreach/admin/CampaignPages').then((module) => ({ default: module.CampaignStatsPage })),
);
const ClosuresPage = lazy(() => import('@/pages/outreach/admin/ToolsPages').then((module) => ({ default: module.ClosuresPage })));

// Additional provider-backed flows; main's login and workspace components stay available.
const SignInPage = lazy(() => import('@/pages/auth/SignInPage').then((module) => ({ default: module.SignInPage })));
const SignInCallbackPage = lazy(() => import('@/pages/auth/SignInCallbackPage').then((module) => ({ default: module.SignInCallbackPage })));
const SignedOutPage = lazy(() => import('@/pages/auth/SignedOutPage').then((module) => ({ default: module.SignedOutPage })));
const EmailChangePage = lazy(() => import('@/pages/auth/EmailChangePage').then((module) => ({ default: module.EmailChangePage })));
const MfaRecoveryPage = lazy(() => import('@/pages/auth/MfaRecoveryPage').then((module) => ({ default: module.MfaRecoveryPage })));
const CredentialTransitionPage = lazy(() =>
  import('@/pages/auth/CredentialTransitionPage').then((module) => ({ default: module.CredentialTransitionPage })),
);
const OnboardingPage = lazy(() => import('@/pages/auth/OnboardingPage').then((module) => ({ default: module.OnboardingPage })));
const ProviderForgotPasswordPage = lazy(() =>
  import('@/pages/auth/ForgotPasswordPage').then((module) => ({ default: module.ForgotPasswordPage })),
);
const ProviderResetPasswordPage = lazy(() =>
  import('@/pages/auth/ResetPasswordPage').then((module) => ({ default: module.ResetPasswordPage })),
);
const ProviderSecurityPage = lazy(() => import('@/pages/security/SecurityPage').then((module) => ({ default: module.SecurityPage })));
const AskLakePage = lazy(() => import('@/pages/lake/AskLakePage').then((module) => ({ default: module.AskLakePage })));
const LakeReviewsPage = lazy(() => import('@/pages/lake/LakeReviewsPage').then((module) => ({ default: module.LakeReviewsPage })));
const TransactionDetailPage = lazy(() =>
  import('@/pages/transactions/TransactionDetailPage').then((module) => ({ default: module.TransactionDetailPage })),
);
const ClientDocumentUploadPage = lazy(() =>
  import('@/pages/onboarding/ClientDocumentUploadPage').then((module) => ({ default: module.ClientDocumentUploadPage })),
);

// Routing accepts either session interface while the provider/session merge is reconciled.
interface RouteSession {
  authFlow?: 'password' | 'hosted';
  state?: { status: string; reason?: string };
  user?: { role: UserRole } | null;
  status?: string;
  currentUser?: { role: UserRole } | null;
  error?: string | null;
  retrySession?: () => void;
  beginSignIn?: (returnTo: string, options?: { reauthenticate?: boolean }) => Promise<void>;
}

function usesProviderSession(session: RouteSession): boolean {
  return session.authFlow === 'hosted';
}

/** Preserve main's screens unless the active session supports the provider-backed flow. */
function AuthFlowRoute({ provider, legacy }: { provider: ReactNode; legacy: ReactNode }) {
  const session: RouteSession = useSession();
  return <>{usesProviderSession(session) ? provider : legacy}</>;
}

function ProviderStartupState({ session }: { session: RouteSession }) {
  if (session.status === 'loading' || session.status === 'authenticating') {
    return (
      <div className="flex min-h-screen items-center justify-center text-ink-secondary">
        <Loader2 className="size-5 animate-spin" aria-label="Checking your session" />
      </div>
    );
  }
  const copy: Record<string, { title: string; body: string }> = {
    disabled: { title: 'Your account is not active', body: 'Your access has been withdrawn or your account is no longer permitted.' },
    'dependency-error': {
      title: 'A required service is unavailable',
      body: session.error ?? 'We could not confirm your session. Nothing was changed.',
    },
    error: { title: 'We could not load your session', body: session.error ?? 'A required service did not respond.' },
  };
  const message = copy[session.status ?? 'error'] ?? copy.error;
  return (
    <div className="flex min-h-screen items-center justify-center bg-canvas px-4">
      <Card className="max-w-lg p-8 text-center">
        <span className="mx-auto mb-4 inline-flex size-10 items-center justify-center rounded-xl bg-rose-50 text-rose-600">
          <ShieldAlert className="size-5" aria-hidden />
        </span>
        <h1 className="text-base font-semibold text-ink">{message.title}</h1>
        <p className="mt-2 text-[13px] text-ink-secondary">{message.body}</p>
        {session.status === 'dependency-error' && session.retrySession && (
          <button
            type="button"
            onClick={session.retrySession}
            className="mt-4 inline-flex h-8 items-center rounded-lg bg-brand px-3 text-[13px] font-medium text-white"
          >
            Retry
          </button>
        )}
      </Card>
    </div>
  );
}

function RequireSession({ children }: { children: ReactNode }) {
  const session: RouteSession = useSession();
  const location = useLocation();
  if (usesProviderSession(session)) {
    if (session.status === 'authenticated') return <>{children}</>;
    if (session.status === 'anonymous') {
      return <Navigate to="/sign-in" state={{ returnTo: `${location.pathname}${location.search}` }} replace />;
    }
    if (session.status === 'expired') {
      return <Navigate to="/sign-in" state={{ reauthenticate: true, sessionEnded: true }} replace />;
    }
    if (session.status === 'mfa-recovery') return <Navigate to="/mfa-recovery" replace />;
    if (session.status === 'credential-transition') return <Navigate to="/credential-transition" replace />;
    if (session.status === 'onboarding' || session.status === 'setup-check') return <Navigate to="/onboarding" replace />;
    return <ProviderStartupState session={session} />;
  }
  const state = session.state;
  if (!state) return <ProviderStartupState session={session} />;
  if (state.status === 'loading') {
    return (
      <div className="flex min-h-screen items-center justify-center text-ink-secondary">
        <Loader2 className="size-5 animate-spin" aria-label="Loading session" />
      </div>
    );
  }
  if (state.status === 'signedOut') {
    return <Navigate to="/login" replace state={{ from: location.pathname, reason: state.reason }} />;
  }
  return <>{children}</>;
}

/** Explains an unavailable capability instead of exposing a dead control. */
function RequireRole({ roles, children }: { roles: UserRole[]; children: ReactNode }) {
  const session: RouteSession = useSession();
  const user = usesProviderSession(session) ? session.currentUser : session.user;
  if (user && roles.includes(user.role)) return <>{children}</>;
  return (
    <>
      <TopBar crumbs={[{ label: 'Access restricted' }]} />
      <div className="mx-auto mt-16 max-w-md rounded-2xl border border-line bg-white p-8 text-center">
        <span className="mx-auto mb-4 inline-flex size-10 items-center justify-center rounded-xl bg-slate-100 text-ink-secondary">
          <Lock className="size-5" aria-hidden />
        </span>
        <h1 className="text-base font-semibold text-ink">This area is not available to your role</h1>
        <p className="mt-2 text-[13px] text-ink-secondary">
          {user ? roleLabel[user.role] : 'Your'} accounts cannot open this workspace. It is limited to{' '}
          {roles.map((r) => roleLabel[r]).join(' and ')} users.
        </p>
        <ButtonLink to="/app" variant="secondary" className="mt-6">
          Back to overview
        </ButtonLink>
      </div>
    </>
  );
}

function StaffWorkspace({ agentPage, adminPage }: { agentPage: ReactNode; adminPage: ReactNode }) {
  return useSession().user?.role === 'AGENT' ? agentPage : adminPage;
}

const agent: UserRole[] = ['AGENT'];
const clientReaders: UserRole[] = ['AGENT', 'ADMIN', 'ROOT_ADMIN'];
const admin: UserRole[] = ['ADMIN', 'ROOT_ADMIN'];

/** Real cases open in the live case page; the specialist handover view still uses the sample-data page. */
function CaseRoute() {
  const [params] = useSearchParams();
  return params.get('view') === 'specialist' ? <CaseDetailPage /> : <CaseWorkPage />;
}

export function App() {
  return (
    <StoreProvider>
      <CaseToastProvider>
        <Suspense
          fallback={
            <div className="flex min-h-64 items-center justify-center text-ink-secondary">
              <Loader2 className="size-5 animate-spin" aria-label="Loading page" />
            </div>
          }
        >
          <Routes>
            <Route path="/login" element={<AuthFlowRoute provider={<Navigate to="/sign-in" replace />} legacy={<LoginPage />} />} />
            <Route path="/sign-in" element={<AuthFlowRoute provider={<SignInPage />} legacy={<Navigate to="/login" replace />} />} />
            <Route path="/sign-in/callback" element={<SignInCallbackPage />} />
            <Route path="/signed-out" element={<SignedOutPage />} />
            <Route path="/email-change" element={<EmailChangePage />} />
            <Route path="/mfa-recovery" element={<MfaRecoveryPage />} />
            <Route path="/credential-transition" element={<CredentialTransitionPage />} />
            <Route path="/onboarding" element={<AuthFlowRoute provider={<OnboardingPage />} legacy={<Navigate to="/login" replace />} />} />
            <Route
              path="/forgot-password"
              element={<AuthFlowRoute provider={<ProviderForgotPasswordPage />} legacy={<ForgotPasswordPage />} />}
            />
            <Route
              path="/reset-password"
              element={<AuthFlowRoute provider={<ProviderResetPasswordPage />} legacy={<ResetPasswordPage />} />}
            />
            <Route path="/onboard/verify" element={<ClientDocumentUploadPage />} />
            <Route path="/onboard/verify/:token" element={<ClientDocumentUploadPage />} />
            <Route
              path="/app"
              element={
                <RequireSession>
                  <AppShell />
                </RequireSession>
              }
            >
              <Route index element={<OverviewPage />} />
              <Route
                path="calendar"
                element={
                  <RequireRole roles={agent}>
                    <CalendarPage />
                  </RequireRole>
                }
              />
              <Route
                path="cases/inbox"
                element={
                  <RequireRole roles={clientReaders}>
                    <StaffWorkspace agentPage={<CaseInboxPage />} adminPage={<AdminCaseInboxPage />} />
                  </RequireRole>
                }
              />
              <Route
                path="cases/new"
                element={
                  <RequireRole roles={agent}>
                    <NewCasePage />
                  </RequireRole>
                }
              />
              <Route
                path="cases/priority-rules"
                element={
                  <RequireRole roles={agent}>
                    <PriorityRulesPage />
                  </RequireRole>
                }
              />
              <Route
                path="cases/:caseId"
                element={
                  <RequireRole roles={clientReaders}>
                    <StaffWorkspace agentPage={<CaseRoute />} adminPage={<AdminCaseDetailPage />} />
                  </RequireRole>
                }
              />
              <Route
                path="specialist"
                element={
                  <RequireRole roles={agent}>
                    <SpecialistReviewPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients"
                element={
                  <RequireRole roles={clientReaders}>
                    <ClientRegistryPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients/transfers"
                element={
                  <RequireRole roles={admin}>
                    <ClientTransferPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients/new"
                element={
                  <RequireRole roles={agent}>
                    <ClientFormPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients/:clientId"
                element={
                  <RequireRole roles={clientReaders}>
                    <ClientDetailPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients/:clientId/edit"
                element={
                  <RequireRole roles={agent}>
                    <ClientFormPage />
                  </RequireRole>
                }
              />
              <Route
                path="clients/:clientId/accounts/new"
                element={
                  <RequireRole roles={agent}>
                    <OpenAccountPage />
                  </RequireRole>
                }
              />

              <Route
                path="accounts/:accountId"
                element={
                  <RequireRole roles={clientReaders}>
                    <AccountDetailPage />
                  </RequireRole>
                }
              />
              <Route
                path="team"
                element={
                  <RequireRole roles={admin}>
                    <TeamDirectoryPage />
                  </RequireRole>
                }
              />
              <Route
                path="lake"
                element={
                  <RequireRole roles={admin}>
                    <AskLakePage />
                  </RequireRole>
                }
              />
              <Route
                path="lake/reviews"
                element={
                  <RequireRole roles={admin}>
                    <LakeReviewsPage />
                  </RequireRole>
                }
              />
              <Route
                path="team/invite"
                element={
                  <RequireRole roles={admin}>
                    <InviteUserPage />
                  </RequireRole>
                }
              />
              <Route
                path="team/:userId"
                element={
                  <RequireRole roles={admin}>
                    <UserDetailPage />
                  </RequireRole>
                }
              />
              <Route
                path="audit"
                element={
                  <RequireRole roles={admin}>
                    <AuditLogPage />
                  </RequireRole>
                }
              />
              <Route
                path="audit/:eventId"
                element={
                  <RequireRole roles={admin}>
                    <AuditEventPage />
                  </RequireRole>
                }
              />
              <Route
                path="transactions/:transactionId"
                element={
                  <RequireRole roles={clientReaders}>
                    <TransactionDetailPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/workflows"
                element={
                  <RequireRole roles={agent}>
                    <WorkflowPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/workflows"
                element={
                  <RequireRole roles={admin}>
                    <WorkflowPage admin />
                  </RequireRole>
                }
              />
              <Route
                path="outreach"
                element={
                  <RequireRole roles={agent}>
                    <TodayPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/clients"
                element={
                  <RequireRole roles={agent}>
                    <Navigate to="/app/outreach" replace />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/clients/:clientId"
                element={
                  <RequireRole roles={agent}>
                    <ClientOutreachPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/campaigns"
                element={
                  <RequireRole roles={agent}>
                    <CampaignsPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/campaigns/:campaignId"
                element={
                  <RequireRole roles={agent}>
                    <CampaignDashboardPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/campaigns"
                element={
                  <RequireRole roles={admin}>
                    <CampaignAdminListPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/campaigns/new"
                element={
                  <RequireRole roles={admin}>
                    <CampaignEditorPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/campaigns/:campaignId"
                element={
                  <RequireRole roles={admin}>
                    <CampaignEditorPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/campaigns/:campaignId/stats"
                element={
                  <RequireRole roles={admin}>
                    <CampaignStatsPage />
                  </RequireRole>
                }
              />
              <Route
                path="outreach/admin/closures"
                element={
                  <RequireRole roles={admin}>
                    <ClosuresPage />
                  </RequireRole>
                }
              />
              <Route path="security" element={<AuthFlowRoute provider={<ProviderSecurityPage />} legacy={<SecurityPage />} />} />
              <Route path="profile" element={<ProfilePage />} />
              <Route
                path="profile/connected-apps"
                element={
                  <RequireRole roles={agent}>
                    <ConnectedAppsPage />
                  </RequireRole>
                }
              />
              <Route path="profile/security" element={<AuthFlowRoute provider={<ProviderSecurityPage />} legacy={<SecurityPage />} />} />
            </Route>
            <Route path="*" element={<Navigate to="/app" replace />} />
          </Routes>
        </Suspense>
      </CaseToastProvider>
    </StoreProvider>
  );
}
