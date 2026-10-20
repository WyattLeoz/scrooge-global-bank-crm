import { useCallback, useEffect, useRef, useState } from 'react';
import { Navigate } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { useSession } from '@/auth/session';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Notice } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';

/**
 * Pending-user onboarding. Authentication succeeding at the provider is not the same as an active
 * CRM account: this screen finishes the CRM onboarding endpoint only after provider password/TOTP
 * setup has been completed.
 */
export function OnboardingPage() {
  const { status, completeOnboarding, beginSignIn, signOut } = useSession();
  const [busy, setBusy] = useState(true);
  const [result, setResult] = useState<'checking' | 'incomplete' | 'denied' | 'unavailable'>('checking');
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);
  const inFlight = useRef(false);
  const canCheck = status === 'onboarding' || status === 'setup-check';

  const finish = useCallback(async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      await completeOnboarding();
      // The session's authoritative profile decides whether the protected app can open.
    } catch (err) {
      if (err instanceof ApiError && err.status === 409 && err.code === 'ONBOARDING_INCOMPLETE') {
        setResult('incomplete');
        setError(
          'Your account setup is not complete yet. Continue setup to finish your password or authenticator steps, then return here.',
        );
      } else if (err instanceof ApiError && err.status === 403) {
        setResult('denied');
        setError('Your account cannot be activated. Contact your administrator.');
      } else {
        setResult('unavailable');
        setError('We could not check your account right now. Please try again.');
      }
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }, [completeOnboarding]);

  useEffect(() => {
    if (!canCheck || started.current) return;
    started.current = true;
    void finish();
  }, [canCheck, finish]);

  if (!canCheck) return <Navigate to="/app" replace />;

  async function continueSetup() {
    setBusy(true);
    setError(null);
    try {
      await beginSignIn('/onboarding', { reauthenticate: true });
    } catch {
      setError('We could not open account setup. Please try again.');
      setBusy(false);
    }
  }

  async function leave() {
    setBusy(true);
    try {
      await signOut();
    } catch {
      setError('We could not finish signing out. Please try again.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout
      title="Welcome to Scrooge CRM"
      description={
        busy
          ? "We're checking your account setup so you can start using the CRM."
          : result === 'incomplete'
            ? 'Finish your account setup to continue.'
            : 'Your account check could not be completed.'
      }
    >
      <div className="space-y-4">
        {busy && !error && (
          <div role="status" className="flex items-center gap-2 text-[13px] text-ink-secondary">
            <Loader2 className="size-4 animate-spin motion-reduce:animate-none" aria-hidden />
            <span>Checking your account…</span>
          </div>
        )}
        {error && (
          <div role="alert">
            <Notice tone={result === 'incomplete' ? 'amber' : 'rose'}>
              <p>{error}</p>
            </Notice>
          </div>
        )}
        {result === 'incomplete' && (
          <Button variant="primary" className="h-10 w-full" disabled={busy} onClick={() => void continueSetup()}>
            Continue account setup
          </Button>
        )}
        {(result === 'incomplete' || result === 'unavailable') && (
          <Button
            variant={result === 'unavailable' ? 'primary' : 'secondary'}
            className="h-10 w-full"
            loading={busy}
            onClick={() => void finish()}
          >
            {result === 'incomplete' ? 'Check again' : 'Try again'}
          </Button>
        )}
        <Button variant="ghost" className="h-10 w-full" disabled={busy} onClick={() => void leave()}>
          Sign out
        </Button>
      </div>
    </AuthLayout>
  );
}
