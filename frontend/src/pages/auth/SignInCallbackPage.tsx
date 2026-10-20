import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { useSession } from '@/auth/session';
import { ProviderError } from '@/auth/provider';
import { Notice } from '@/components/ui/misc';
import { describeError } from '@/lib/errors';
import { AuthLayout } from './AuthLayout';

/** Completes the provider callback: validates state, exchanges the code and loads the current user. */
export function SignInCallbackPage() {
  const { completeSignIn } = useSession();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const started = useRef(false);

  useEffect(() => {
    if (started.current) return;
    started.current = true;
    void (async () => {
      try {
        const { returnTo } = await completeSignIn(globalThis.location.href);
        navigate(returnTo, { replace: true });
      } catch (err) {
        if (err instanceof ProviderError && err.code === 'login-required') {
          navigate('/sign-in', { replace: true, state: { returnTo: err.returnTo ?? '/app' } });
          return;
        }
        setError(describeError(err).message);
      }
    })();
  }, [completeSignIn, navigate]);

  return (
    <AuthLayout title="Checking your session" description="Please wait while we open your workspace.">
      {error ? (
        <div className="space-y-4">
          <Notice tone="rose">
            <p className="font-semibold">Sign-in could not be completed</p>
            <p className="mt-0.5">{error}</p>
          </Notice>
          <Link className="text-[13px] font-medium text-ink underline-offset-2 hover:underline" to="/sign-in">
            Back to sign in
          </Link>
        </div>
      ) : (
        <div className="flex items-center gap-2 text-[13px] text-ink-secondary">
          <Loader2 className="size-4 animate-spin" aria-hidden />
          <span role="status">Confirming your session…</span>
        </div>
      )}
    </AuthLayout>
  );
}
