import { useCallback, useEffect, useRef, useState } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { useSession } from '@/auth/session';
import { ApiError } from '@/api/http';
import { userManagement } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { Notice } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';

type RecoveryCheck = 'checking' | 'pending' | 'reauthenticate' | 'setup' | 'unavailable';

const GUIDANCE: Record<RecoveryCheck, { title: string; description: string }> = {
  checking: {
    title: 'Confirming your authenticator',
    description: 'We’re verifying your sign-in and finishing account recovery.',
  },
  pending: {
    title: 'Recovery is being prepared',
    description:
      'Your administrator’s authenticator reset is still being processed. Wait a moment, then check again. Contact your administrator if it continues.',
  },
  reauthenticate: {
    title: 'Sign in to continue recovery',
    description: 'An administrator started authenticator recovery. Sign in again to complete the required security checks.',
  },
  setup: {
    title: 'Authenticator setup could not be confirmed',
    description: 'The identity provider has not confirmed an active replacement authenticator. Continue setup, then return to check again.',
  },
  unavailable: {
    title: 'Recovery could not be confirmed',
    description: 'We could not verify recovery right now. Please try again. Contact your administrator if it continues.',
  },
};

/** Verifies recovery automatically; setup instructions appear only on a confirmed missing step. */
export function MfaRecoveryPage() {
  const { status, beginSignIn, clearSession, signOut } = useSession();
  const navigate = useNavigate();
  const [busy, setBusy] = useState(true);
  const [result, setResult] = useState<RecoveryCheck>('checking');
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  const completing = useRef(false);
  const inFlight = useRef(false);
  const canCheck = status === 'mfa-recovery';

  const finish = useCallback(async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setResult('checking');
    setError(null);
    try {
      await userManagement.me.completeMfaRecovery();
      completing.current = true;
      await clearSession();
      navigate('/sign-in', { replace: true, state: { reauthenticate: true, recoveryCompleted: true } });
    } catch (err) {
      completing.current = false;
      const code = err instanceof ApiError ? err.code : undefined;
      setResult(
        code === 'MFA_RECOVERY_RESET_PENDING'
          ? 'pending'
          : code === 'MFA_RECOVERY_REAUTHENTICATION_REQUIRED'
            ? 'reauthenticate'
            : code === 'MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED'
              ? 'setup'
              : 'unavailable',
      );
      setBusy(false);
    } finally {
      inFlight.current = false;
    }
  }, [clearSession, navigate]);

  useEffect(() => {
    if (!canCheck || started.current) return;
    started.current = true;
    void finish();
  }, [canCheck, finish]);

  if (!canCheck && !completing.current) return <Navigate to="/app" replace />;

  async function setup() {
    setBusy(true);
    setError(null);
    try {
      await beginSignIn('/mfa-recovery', { reauthenticate: true });
    } catch {
      setError('We could not open sign-in. Please try again.');
      setBusy(false);
    }
  }

  const guidance = GUIDANCE[result];
  return (
    <AuthLayout title={guidance.title} description={guidance.description}>
      <div className="space-y-4">
        {result === 'checking' && (
          <div role="status" className="flex items-center gap-2 text-sm text-ink-secondary">
            <Loader2 className="size-4 animate-spin motion-reduce:animate-none" aria-hidden />
            <span>Checking recovery…</span>
          </div>
        )}
        {error && (
          <div role="alert">
            <Notice tone="amber">{error}</Notice>
          </div>
        )}
        {(result === 'reauthenticate' || result === 'setup') && (
          <Button variant="primary" className="w-full" disabled={busy} onClick={() => void setup()}>
            {result === 'reauthenticate' ? 'Continue to sign in' : 'Continue authenticator setup'}
          </Button>
        )}
        {result !== 'checking' && (
          <>
            <Button className="w-full" loading={busy} onClick={() => void finish()}>
              Check again
            </Button>
            <Button variant="ghost" className="w-full" disabled={busy} onClick={() => void signOut()}>
              Sign out
            </Button>
          </>
        )}
      </div>
    </AuthLayout>
  );
}
