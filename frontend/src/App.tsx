import { lazy, Suspense, type ReactNode } from 'react';
import { Navigate, Route, Routes, useLocation, useSearchParams } from 'react-router-dom';
import { Loader2, Lock } from 'lucide-react';
import type { UserRole } from '@/api/types';
import { useSession } from '@/auth/session';
import { AppShell } from '@/components/layout/AppShell';
import { TopBar } from '@/components/layout/TopBarSlot';
import { ButtonLink } from '@/components/ui/Button';
import { roleLabel } from '@/lib/format';
const LoginPage = lazy(() => import('@/pages/auth/LoginPage').then((module) => ({ default: module.LoginPage })));
import { ForgotPasswordPage, ResetPasswordPage } from '@/pages/auth/PasswordResetPages';
const MeetingListPage = lazy(() => import('@/pages/meetings/MeetingListPage').then((module) => ({ default: module.MeetingListPage })));
const MeetingChatPage = lazy(() => import('@/pages/meetings/MeetingChatPage').then((module) => ({ default: module.MeetingChatPage })));
const MeetingDocumentPage = lazy(() =>
  import('@/pages/meetings/MeetingDocumentPage').then((module) => ({ default: module.MeetingDocumentPage })),
);
const MeetingConnectorsPage = lazy(() =>
  import('@/pages/meetings/MeetingConnectorsPage').then((module) => ({ default: module.MeetingConnectorsPage })),
);
const OverviewPage = lazy(() => import('@/pages/OverviewPage').then((module) => ({ default: module.OverviewPage })));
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
import { StoreProvider, ToastProvider as CaseToastProvider } from './api';
const NricAnalysisPage = lazy(() => import('@/pages/requests/NricAnalysisPage').then((module) => ({ default: module.NricAnalysisPage })));
const CaseInboxPage = lazy(() => import('@/pages/CaseInboxPage').then((module) => ({ default: module.CaseInboxPage })));
const CaseWorkPage = lazy(() => import('@/pages/CaseWorkPage').then((module) => ({ default: module.CaseWorkPage })));
const NewCasePage = lazy(() => import('@/pages/NewCasePage').then((module) => ({ default: module.NewCasePage })));
const CaseDetailPage = lazy(() => import('@/pages/CaseDetailPage').then((module) => ({ default: module.CaseDetailPage })));
const SpecialistReviewPage = lazy(() =>
  import('@/pages/SpecialistReviewPage').then((module) => ({ default: module.SpecialistReviewPage })),
);
const QueuePage = lazy(() => import('@/pages/QueuePage').then((module) => ({ default: module.QueuePage })));
const OutreachClientsPage = lazy(() => import('@/pages/ClientsPage').then((module) => ({ default: module.ClientsPage })));
const OutreachClientPage = lazy(() => import('@/pages/ClientPage').then((module) => ({ default: module.ClientPage })));
const CampaignsPage = lazy(() => import('@/pages/CampaignsPage').then((module) => ({ default: module.CampaignsPage })));
const CampaignDashboard = lazy(() => import('@/pages/CampaignDashboard').then((module) => ({ default: module.CampaignDashboard })));
import { StoreProvider as LifecycleStoreProvider, ToastProvider as LifecycleToastProvider } from '@/api/lifecycle';

function RequireSession({ children }: { children: ReactNode }) {
  const { state } = useSession();
  const location = useLocation();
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
  const { user } = useSession();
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

const agent: UserRole[] = ['AGENT'];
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
        <LifecycleStoreProvider>
          <LifecycleToastProvider>
            <Suspense
              fallback={
                <div className="flex min-h-64 items-center justify-center text-ink-secondary">
                  <Loader2 className="size-5 animate-spin" aria-label="Loading page" />
                </div>
              }
            >
              <Routes>
                <Route path="/login" element={<LoginPage />} />
                <Route path="/onboarding" element={<Navigate to="/login" replace />} />
                <Route path="/forgot-password" element={<ForgotPasswordPage />} />
                <Route path="/reset-password" element={<ResetPasswordPage />} />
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
                    path="meetings"
                    element={
                      <RequireRole roles={agent}>
                        <MeetingListPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="meetings/connectors"
                    element={
                      <RequireRole roles={agent}>
                        <MeetingConnectorsPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="meetings/:meetingId"
                    element={
                      <RequireRole roles={agent}>
                        <MeetingChatPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="meetings/:meetingId/documents/:documentId"
                    element={
                      <RequireRole roles={agent}>
                        <MeetingDocumentPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="cases"
                    element={
                      <RequireRole roles={agent}>
                        <NricAnalysisPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="cases/inbox"
                    element={
                      <RequireRole roles={agent}>
                        <CaseInboxPage />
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
                    path="cases/:caseId"
                    element={
                      <RequireRole roles={agent}>
                        <CaseRoute />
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
                      <RequireRole roles={agent}>
                        <ClientRegistryPage />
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
                      <RequireRole roles={agent}>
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
                    path="outreach"
                    element={
                      <RequireRole roles={agent}>
                        <QueuePage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="outreach/clients"
                    element={
                      <RequireRole roles={agent}>
                        <OutreachClientsPage />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="outreach/clients/:clientId"
                    element={
                      <RequireRole roles={agent}>
                        <OutreachClientPage />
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
                        <CampaignDashboard />
                      </RequireRole>
                    }
                  />
                  <Route
                    path="accounts/:accountId"
                    element={
                      <RequireRole roles={agent}>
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
                  <Route path="profile" element={<ProfilePage />} />
                  <Route path="profile/security" element={<SecurityPage />} />
                </Route>
                <Route path="*" element={<Navigate to="/app" replace />} />
              </Routes>
            </Suspense>
          </LifecycleToastProvider>
        </LifecycleStoreProvider>
      </CaseToastProvider>
    </StoreProvider>
  );
}
