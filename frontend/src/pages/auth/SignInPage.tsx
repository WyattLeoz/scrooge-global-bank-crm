import { useState } from 'react';
import { Link, Navigate, useLocation } from 'react-router-dom';
import { LogIn } from 'lucide-react';
import { useSession } from '@/auth/session';
import { Button } from '@/components/ui/Button';
import { Notice } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';

interface SignInState {
  returnTo?: string;
  reauthenticate?: boolean;
  sessionEnded?: boolean;
  recoveryCompleted?: boolean;
}

/**
 * The branded sign-in screen. It starts the real provider flow — there is no role selector, user
 * picker or hard-coded credential. Provider-managed password/TOTP/recovery screens are part of the
 * same journey and are not reproduced here.
 */
export function SignInPage() {
  const { beginSignIn, signInAvailable, status } = useSession();
  const location = useLocation();
  const returnTo = (location.state as SignInState | null)?.returnTo ?? '/app';
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  if (status === 'mfa-recovery') return <Navigate to="/mfa-recovery" replace />;
  if (status === 'credential-transition') return <Navigate to="/credential-transition" replace />;
  if (status === 'authenticated') return <Navigate to="/app" replace />;

  async function start() {
    setBusy(true);
    setError(null);
    try {
      await beginSignIn(returnTo, { reauthenticate: (location.state as SignInState | null)?.reauthenticate === true });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Sign-in could not be started.');
      setBusy(false);
    }
  }

  return (
    <AuthLayout
      title="Sign in"
      description="Use your Scrooge CRM account. You will be asked for your password and, if enabled, a one-time code."
      footer={
        <Link className="font-medium text-ink underline-offset-2 hover:underline" to="/forgot-password">
          Forgot your password?
        </Link>
      }
    >
      {!signInAvailable || status === 'error' ? (
        <Notice tone="amber">
          <p className="font-semibold">Sign-in is not available in this environment.</p>
          <p className="mt-0.5">The identity provider is not configured. Contact the administrator.</p>
        </Notice>
      ) : (
        <div className="space-y-4">
          {(location.state as SignInState | null)?.recoveryCompleted && (
            <Notice tone="emerald">Authenticator recovery completed. Sign in with your new authenticator.</Notice>
          )}
          {(location.state as SignInState | null)?.sessionEnded && (
            <Notice tone="amber">Your session has ended. Sign in again to continue.</Notice>
          )}
          <Button variant="primary" className="w-full" icon={<LogIn className="size-4" />} loading={busy} onClick={() => void start()}>
            Continue to sign in
          </Button>
          <div className="rounded-xl border border-line bg-slate-50 p-3 text-[13px] text-ink-secondary">
            <p className="font-semibold text-ink">Received a password reset code?</p>
            <p className="mt-1">Set your new password here before signing in.</p>
            <Link className="mt-2 inline-block font-medium text-ink underline underline-offset-2" to="/reset-password">
              Enter reset code
            </Link>
          </div>
          {error && (
            <Notice tone="rose">
              <p className="font-semibold">Could not start sign-in</p>
              <p className="mt-0.5">{error}</p>
            </Notice>
          )}
        </div>
      )}
    </AuthLayout>
  );
}
