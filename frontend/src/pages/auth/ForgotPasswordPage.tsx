import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { userManagement } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { Notice } from '@/components/ui/misc';
import { describeError } from '@/lib/errors';
import { AuthLayout } from './AuthLayout';

/**
 * Requests a password reset. The response is always the same, whether or not the email belongs to an
 * account, so this screen never discloses account existence.
 */
export function ForgotPasswordPage() {
  const [email, setEmail] = useState('');
  const [busy, setBusy] = useState(false);
  const [submitted, setSubmitted] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const navigate = useNavigate();

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await userManagement.passwordReset.request({ email });
      setSubmitted(true);
    } catch (err) {
      // A malformed request is the only case that is safe to report; it says nothing about accounts.
      setError(describeError(err).message);
    } finally {
      setBusy(false);
    }
  }

  if (submitted) {
    return (
      <AuthLayout title="Check your email" description="If that email belongs to an account, we have sent a reset code." step="sent">
        <Notice tone="emerald">
          <p>Enter the code and your new password to finish resetting.</p>
        </Notice>
        <div className="mt-5">
          <Button variant="primary" className="w-full" onClick={() => navigate(`/reset-password?email=${encodeURIComponent(email)}`)}>
            Enter reset code
          </Button>
        </div>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout
      title="Forgot password"
      step="email"
      description="Enter your account email and we will send a reset code if an account exists."
      footer={
        <Link className="font-medium text-ink underline-offset-2 hover:underline" to="/sign-in">
          Back to sign in
        </Link>
      }
    >
      <form className="space-y-4" onSubmit={submit} noValidate>
        <TextField
          label="Email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          error={error ?? undefined}
        />
        <Button type="submit" variant="primary" className="w-full" loading={busy}>
          Send reset code
        </Button>
        <Link className="block text-center text-[13px] font-medium text-ink underline underline-offset-2" to="/reset-password">
          Already have a code? Enter reset code
        </Link>
      </form>
    </AuthLayout>
  );
}
