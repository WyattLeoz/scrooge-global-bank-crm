import { useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Loader2 } from 'lucide-react';
import { useSession } from '@/auth/session';
import { ApiError } from '@/api/http';
import { userManagement } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';

/** The account owner confirms their own address; user IDs and request IDs are never entered. */
export function EmailChangePage() {
  const { status, currentUser, clearSession } = useSession();
  const navigate = useNavigate();
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [unusableCode, setUnusableCode] = useState(false);
  const pending = useQuery({
    queryKey: ['me', 'email-change-request', currentUser?.id],
    queryFn: () => userManagement.me.emailChangeRequest(),
    enabled: status === 'authenticated' && !done,
    retry: false,
  });
  const request = pending.data?.request;
  const expired = request ? Date.parse(request.expiresAt) <= Date.now() : false;

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!currentUser || !request || busy) return;
    setBusy(true);
    setError(null);
    try {
      await userManagement.users.verifyEmailChange(currentUser.id, request.requestId, { code });
      // This public result screen survives local session clearing; 202 is not provider completion.
      setDone(true);
      setCode('');
      await clearSession();
    } catch (err) {
      setError(err);
      if (err instanceof ApiError && (err.code === 'VERIFICATION_EXPIRED' || err.code === 'VERIFICATION_ATTEMPTS_EXHAUSTED')) {
        setUnusableCode(true);
      }
    } finally {
      setBusy(false);
    }
  }

  if (done)
    return (
      <AuthLayout
        title="Email change submitted"
        description="Your code was verified. We are applying the new email address to your account."
      >
        <div className="space-y-4">
          <Notice tone="emerald">
            Your existing sessions have ended. Allow a moment for processing, then sign in with your updated email, existing password and
            authenticator.
          </Notice>
          <Button
            className="w-full"
            variant="primary"
            onClick={() => navigate('/sign-in', { replace: true, state: { reauthenticate: true } })}
          >
            Go to sign in
          </Button>
        </div>
      </AuthLayout>
    );
  if (status === 'anonymous' || status === 'expired')
    return <Navigate to="/sign-in" replace state={{ returnTo: '/email-change', reauthenticate: status === 'expired' }} />;
  if (status !== 'loading' && status !== 'authenticating' && status !== 'authenticated') return <Navigate to="/app" replace />;

  const invalidCode = error instanceof ApiError && error.code === 'VERIFICATION_CODE_INVALID';
  return (
    <AuthLayout
      title="Confirm your new email"
      description="Confirm the address requested for your signed-in account using the code delivered to your new inbox."
    >
      {status !== 'authenticated' || pending.isPending ? (
        <div role="status" className="flex items-center gap-2 text-sm text-ink-secondary">
          <Loader2 className="size-4 animate-spin" aria-hidden />
          Checking your request…
        </div>
      ) : pending.isError ? (
        <ErrorPanel error={pending.error} onRetry={() => void pending.refetch()} />
      ) : !request ? (
        <Notice tone="amber">There is no pending email change for your account. Ask your administrator to request one if needed.</Notice>
      ) : expired || unusableCode ? (
        <Notice tone="amber">This code can no longer be used. Ask your administrator to send a new code.</Notice>
      ) : request.status !== 'PENDING' ? (
        <Notice tone="amber">Your email change is being applied. Wait for processing, then sign in again.</Notice>
      ) : (
        <form onSubmit={(event) => void submit(event)} className="space-y-4">
          <p className="text-sm text-ink-secondary">
            New address: <span className="font-mono text-xs">{request.proposedEmail}</span>
          </p>
          {invalidCode ? (
            <div role="alert">
              <Notice tone="amber">That verification code is incorrect. Check the latest email and try again.</Notice>
            </div>
          ) : (
            error != null && <ErrorPanel error={error} />
          )}
          <TextField
            label="Verification code"
            required
            inputMode="numeric"
            autoComplete="one-time-code"
            pattern="[0-9]{8}"
            minLength={8}
            maxLength={8}
            value={code}
            onChange={(event) => setCode(event.target.value)}
            hint="Enter the 8-digit code from your new email inbox."
          />
          <Button type="submit" variant="primary" className="w-full" loading={busy}>
            Verify new email
          </Button>
        </form>
      )}
      <Link className="mt-4 inline-block text-sm font-medium underline underline-offset-2" to="/app/profile">
        Back to my profile
      </Link>
    </AuthLayout>
  );
}
