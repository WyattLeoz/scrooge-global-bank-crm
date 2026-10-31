import { Link } from 'react-router-dom';
import { ShieldAlert, ShieldCheck } from 'lucide-react';
import { useSession } from '@/auth/session';
import { AuthLayout } from './AuthLayout';

/** Shown after a completed provider logout redirect. */
export function SignedOutPage() {
  const { signOutUnconfirmed } = useSession();
  return (
    <AuthLayout title="You are signed out" description="Your session has ended. Sign in again to continue.">
      <div className="flex items-start gap-2.5 rounded-lg border border-emerald-200 bg-emerald-50 px-4 py-3 text-[13px] text-emerald-800">
        <ShieldCheck className="mt-0.5 size-4 shrink-0" aria-hidden />
        <p>Protected data has been cleared from this browser.</p>
      </div>
      {signOutUnconfirmed && (
        <div className="mt-3 flex items-start gap-2.5 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-[13px] text-amber-800">
          <ShieldAlert className="mt-0.5 size-4 shrink-0" aria-hidden />
          <p>We could not confirm the server session was ended. Local access was cleared, but contact support if you are concerned.</p>
        </div>
      )}
      <div className="mt-5">
        <Link className="text-[13px] font-medium text-ink underline-offset-2 hover:underline" to="/sign-in">
          Return to sign in
        </Link>
      </div>
    </AuthLayout>
  );
}
