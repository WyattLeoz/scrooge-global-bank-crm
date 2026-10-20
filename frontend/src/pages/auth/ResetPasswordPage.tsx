import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { isCode } from '@/lib/errors';
import { userManagement } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { AuthLayout } from './AuthLayout';
import { useSession } from '@/auth/session';

const PASSWORD_REQUIREMENTS = 'Use at least 8 characters, including an uppercase letter, a lowercase letter, a number, and a symbol.';

/** Completes a Cognito-owned password reset with the emailed code and a new password. */
export function ResetPasswordPage() {
  const { clearSession } = useSession();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [email, setEmail] = useState(params.get('email') ?? '');
  const [code, setCode] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<{ message: string; expired: boolean } | null>(null);

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await userManagement.passwordReset.complete({ email, code, newPassword });
      await clearSession();
      setCode('');
      setNewPassword('');
      setDone(true);
    } catch (err) {
      const expired = isCode(err, 'RESET_CODE_INVALID');
      setError({
        message: expired
          ? 'That reset code is invalid or has expired. Request a new one.'
          : isCode(err, 'PASSWORD_POLICY_REJECTED')
            ? PASSWORD_REQUIREMENTS
            : 'We could not reset your password right now. Please try again.',
        expired,
      });
    } finally {
      setBusy(false);
    }
  }

  if (done) {
    return (
      <AuthLayout title="Password reset" description="Your password has been changed. Sign in with your new password and authenticator.">
        <Button variant="primary" className="w-full" onClick={() => navigate('/sign-in', { state: { reauthenticate: true } })}>
          Go to sign in
        </Button>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout
      title="Reset password"
      description="Use the code sent to your account email to choose a new password. You do not need to sign in first."
      footer={
        <Link className="font-medium text-ink underline-offset-2 hover:underline" to="/sign-in">
          Back to sign in
        </Link>
      }
    >
      <form className="space-y-4" onSubmit={submit}>
        <TextField label="Email" type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
        <TextField
          label="Reset code"
          inputMode="numeric"
          autoComplete="one-time-code"
          required
          value={code}
          onChange={(e) => setCode(e.target.value)}
        />
        <TextField
          label="New password"
          type="password"
          autoComplete="new-password"
          hint={PASSWORD_REQUIREMENTS}
          required
          value={newPassword}
          onChange={(e) => setNewPassword(e.target.value)}
        />
        {error && (
          <div role="alert">
            <Notice tone="rose">
              <p>{error.message}</p>
              {error.expired && (
                <Link className="mt-1 inline-block font-medium underline-offset-2 hover:underline" to="/forgot-password">
                  Request a new code
                </Link>
              )}
            </Notice>
          </div>
        )}
        <Button type="submit" variant="primary" className="w-full" loading={busy}>
          Set new password
        </Button>
      </form>
    </AuthLayout>
  );
}
