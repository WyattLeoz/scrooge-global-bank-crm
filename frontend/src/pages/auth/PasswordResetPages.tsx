import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { MailCheck } from 'lucide-react';
import { API_MODE } from '@/api/http';
import { userManagement } from '@/api/userManagement';
import { Button, ButtonLink } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { PasswordRequirements } from '@/components/auth/PasswordRequirements';
import { AuthLayout } from './AuthLayout';

export function ForgotPasswordPage() {
  const [email, setEmail] = useState('');
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await userManagement.requestPasswordReset(email.trim());
      setSent(true);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  if (sent) {
    return (
      <AuthLayout title="Check your email" subtitle="Password reset" step="sent">
        <Notice tone="emerald" icon={<MailCheck className="size-4" />}>
          If an active CRM account uses <span className="font-semibold">{email}</span>, a reset code is on its way.
        </Notice>
        <ButtonLink to={`/reset-password?email=${encodeURIComponent(email.trim())}`} variant="primary" className="mt-5 w-full">
          I have a code
        </ButtonLink>
        <Link to="/login" className="mt-4 block text-center text-xs font-medium text-ink-secondary hover:text-ink transition-colors">
          Back to sign in
        </Link>
      </AuthLayout>
    );
  }

  return (
    <AuthLayout title="Reset password" subtitle="Enter your work email and we will send a reset code." step="email">
      <form onSubmit={onSubmit} className="space-y-4" noValidate>
        {error != null && <ErrorPanel error={error} />}
        <TextField
          label="Work email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          error={fieldErrorMap(error).email}
          autoFocus
        />
        <Button type="submit" variant="primary" className="w-full" loading={busy}>
          Send reset code
        </Button>
        <Link to="/login" className="block text-center text-xs font-medium text-ink-secondary hover:text-ink transition-colors">
          Back to sign in
        </Link>
      </form>
    </AuthLayout>
  );
}

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [email, setEmail] = useState(params.get('email') ?? '');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await userManagement.completePasswordReset({ email: email.trim(), code: code.trim(), newPassword: password });
      navigate('/login', { replace: true, state: { reason: 'password-changed' } });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  const fields = fieldErrorMap(error);
  return (
    <AuthLayout title="Choose a new password" subtitle="Use the code from your reset email.">
      <form onSubmit={onSubmit} className="space-y-4" noValidate>
        {error != null && <ErrorPanel error={error} />}
        {isCode(error, 'RESET_CODE_INVALID') && (
          <Link to="/forgot-password" className="block text-xs font-semibold text-ink underline">
            Request a new code
          </Link>
        )}
        <TextField
          label="Work email"
          type="email"
          autoComplete="username"
          required
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          error={fields.email}
        />
        <TextField
          label="Reset code"
          autoComplete="one-time-code"
          required
          mono
          value={code}
          onChange={(e) => setCode(e.target.value)}
          error={fields.code}
          hint={API_MODE === 'mock' ? 'Mock mode code: 135790' : undefined}
        />
        <TextField
          label="New password"
          type="password"
          autoComplete="new-password"
          required
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          error={fields.newPassword}
        />
        <PasswordRequirements value={password} />
        <Button type="submit" variant="primary" className="w-full" loading={busy}>
          Reset password
        </Button>
      </form>
    </AuthLayout>
  );
}
