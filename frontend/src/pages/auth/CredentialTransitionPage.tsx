import { useRef, useState } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { useSession } from '@/auth/session';
import { userManagement } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { ErrorPanel } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';

/**
 * A session blocked by a credential transition: a password change the service could not confirm
 * left a marker on the account. Settling it is the only way back in, and the completion endpoint
 * is reachable even while that marker refuses every other protected call.
 */
export function CredentialTransitionPage() {
  const { status, beginSignIn, clearSession, signOut } = useSession();
  const navigate = useNavigate();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const finishing = useRef(false);
  const canFinish = status === 'credential-transition';

  if (!canFinish && !finishing.current) return <Navigate to="/app" replace />;

  async function finish() {
    setBusy(true);
    setError(null);
    try {
      await userManagement.me.completeCredentialTransition();
      finishing.current = true;
      await clearSession();
      navigate('/sign-in', { replace: true, state: { reauthenticate: true, sessionEnded: true } });
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  async function signInAgain() {
    setBusy(true);
    setError(null);
    try {
      await beginSignIn('/credential-transition', { reauthenticate: true });
    } catch (err) {
      setError(err);
      setBusy(false);
    }
  }

  return (
    <AuthLayout
      title="Finish your password change"
      description="A password change was started but the service could not confirm it. Finishing the credential transition restores access; you will sign in again afterwards."
    >
      <div className="space-y-4">
        {error != null && <ErrorPanel error={error} />}
        <Button variant="primary" className="w-full" loading={busy} onClick={() => void finish()}>
          Finish credential transition
        </Button>
        <Button className="w-full" disabled={busy} onClick={() => void signInAgain()}>
          Sign in again first
        </Button>
        <Button variant="ghost" className="w-full" disabled={busy} onClick={() => void signOut()}>
          Sign out
        </Button>
        <p className="text-[12px] text-ink-legal">
          Settling the transition needs a sign-in newer than the password change. If it is refused, sign in again and return to this page.
        </p>
      </div>
    </AuthLayout>
  );
}
