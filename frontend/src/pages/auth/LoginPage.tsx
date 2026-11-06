import { useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { Info, KeyRound, RotateCcw, ShieldCheck } from 'lucide-react';
import { API_MODE, ApiError } from '@/api/http';
import { AuthError, identityProvider, type AuthStep } from '@/auth/provider';
import { meetsPasswordPolicy } from '@/auth/passwordPolicy';
import { AuthenticatorQr } from '@/components/auth/AuthenticatorQr';
import { PasswordRequirements } from '@/components/auth/PasswordRequirements';
import { useSession, type SignOutReason } from '@/auth/session';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { HOME_PATH, returnPathFor } from '@/lib/routeAccess';
import { AuthLayout } from './AuthLayout';

const reasonText: Record<SignOutReason, string> = {
  logout: 'You have signed out. Only this session was ended.',
  expired: 'Your session ended after inactivity, its 8-hour limit, or an administrator action. Sign in again to continue.',
  'password-changed': 'Your password was changed and every CRM session was ended. Sign in with the new password.',
  'mfa-recovered': 'Authenticator recovery is complete. Sign in once more with your password and new authenticator code.',
};

const demoAccounts = [
  { email: 'maya.lim@precisionledger.sg', label: 'Maya Lim', role: 'Agent' },
  { email: 'alex.lee@precisionledger.sg', label: 'Alex Lee', role: 'Admin' },
  { email: 'daniel.ong@precisionledger.sg', label: 'Daniel Ong', role: 'Root Admin' },
  { email: 'sofia.rahman@precisionledger.sg', label: 'Sofia Rahman', role: 'Pending Agent' },
];

type Step = { kind: 'credentials' } | Exclude<AuthStep, { kind: 'done' }>;

export function LoginPage() {
  const { state, completeSignIn } = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const routeState = (location.state ?? {}) as { from?: string; reason?: SignOutReason };
  const reason = routeState.reason ?? (state.status === 'signedOut' ? state.reason : undefined);

  const [step, setStep] = useState<Step>({ kind: 'credentials' });
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [code, setCode] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  // Sign-in lands here too, once the session holds the user. The saved path may be a page of whoever
  // signed out last in this browser, so it is followed only when this user's role can open it.
  if (state.status === 'signedIn') return <Navigate to={returnPathFor(state.user.role, routeState.from ?? HOME_PATH)} replace />;

  async function advance(run: () => Promise<AuthStep>) {
    setBusy(true);
    setError(null);
    let signedIn: Extract<AuthStep, { kind: 'done' }> | null = null;
    try {
      const next = await run();
      setCode('');
      if (next.kind === 'done') {
        signedIn = next;
        const result = await completeSignIn(next.tokens, next.outcome);
        if (result === 'reauthRequired') {
          setStep({ kind: 'credentials' });
          setPassword('');
          navigate('/login', { replace: true, state: { reason: 'mfa-recovered' } });
        }
      } else {
        setStep(next);
      }
    } catch (err) {
      if (signedIn && err instanceof ApiError && err.status === 409 && err.code === 'ONBOARDING_INCOMPLETE') {
        // Signed in with the right password but no authenticator yet: register one now.
        try {
          setStep(await identityProvider.beginMfaSetup(signedIn.tokens, email.trim()));
        } catch (setupError) {
          setError(setupError);
        }
      } else {
        setError(err);
      }
    } finally {
      setBusy(false);
    }
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (step.kind === 'credentials') return advance(() => identityProvider.signIn(email.trim(), password));
    if (step.kind === 'totp') return advance(() => identityProvider.answerTotp(step, code.trim()));
    if (step.kind === 'mfaSetup') return advance(() => identityProvider.verifyMfaSetup(step, code.trim()));
    if (step.kind === 'newPassword') {
      if (!meetsPasswordPolicy(newPassword)) {
        setError(new AuthError('This password does not meet every rule yet. The list below shows what is still missing.'));
        return;
      }
      if (newPassword !== confirmPassword) {
        setError(new AuthError('The two passwords do not match.'));
        return;
      }
      return advance(() => identityProvider.setNewPassword(step, newPassword));
    }
  }

  const titles: Record<Step['kind'], [string, string]> = {
    credentials: ['Sign in', 'Use your CRM staff credentials. Authenticator verification follows.'],
    totp: ['Authenticator code', 'Enter the six-digit code from your authenticator app.'],
    newPassword: ['Set your password', 'Your invitation is pending. Choose a password to begin onboarding.'],
    mfaSetup: ['Set up your authenticator', 'Scan the QR code with your authenticator app, then enter the code it shows.'],
  };
  const [title, subtitle] = titles[step.kind];

  const aside =
    API_MODE === 'mock' && step.kind === 'credentials' ? (
      <DemoPanel
        onPick={(value) => {
          setEmail(value);
          setPassword('demo-password');
        }}
      />
    ) : undefined;

  return (
    <AuthLayout title={title} subtitle={subtitle} aside={aside} step={step.kind}>
      <form onSubmit={onSubmit} className="space-y-4" noValidate>
        {reason && step.kind === 'credentials' && <Notice icon={<Info className="size-4" />}>{reasonText[reason]}</Notice>}
        {error != null && <AuthErrorPanel error={error} />}

        {step.kind === 'credentials' && (
          <>
            <TextField
              label="Work email"
              type="email"
              autoComplete="username"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              autoFocus
            />
            <TextField
              label="Password"
              type="password"
              autoComplete="current-password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          </>
        )}

        {step.kind === 'newPassword' && (
          <>
            <TextField
              label="New password"
              type="password"
              autoComplete="new-password"
              required
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
              autoFocus
            />
            <TextField
              label="Confirm new password"
              type="password"
              autoComplete="new-password"
              required
              value={confirmPassword}
              onChange={(e) => setConfirmPassword(e.target.value)}
            />
            <PasswordRequirements value={newPassword} confirm={confirmPassword} />
          </>
        )}

        {step.kind === 'mfaSetup' && <AuthenticatorQr email={step.email} secret={step.secret} />}

        {(step.kind === 'totp' || step.kind === 'mfaSetup') && (
          <TextField
            label="Six-digit code"
            inputMode="numeric"
            autoComplete="one-time-code"
            maxLength={6}
            pattern="\d{6}"
            required
            mono
            value={code}
            onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
            autoFocus
          />
        )}

        <Button
          type="submit"
          variant="primary"
          className="w-full"
          loading={busy}
          icon={step.kind === 'credentials' ? <KeyRound className="size-3.5" /> : <ShieldCheck className="size-3.5" />}
        >
          {step.kind === 'credentials' ? 'Continue' : step.kind === 'newPassword' ? 'Set password' : 'Verify'}
        </Button>

        <div className="flex items-center justify-between text-xs">
          {step.kind === 'credentials' ? (
            <Link
              to="/forgot-password"
              className="font-medium text-ink-secondary underline-offset-2 hover:text-ink hover:underline transition-colors"
            >
              Forgot password?
            </Link>
          ) : (
            <button
              type="button"
              onClick={() => {
                setStep({ kind: 'credentials' });
                setError(null);
              }}
              className="font-medium text-ink-secondary hover:text-ink transition-colors"
            >
              Start over
            </button>
          )}
          <span className="font-mono text-[11px] text-ink-muted">Cognito · TOTP</span>
        </div>
      </form>
    </AuthLayout>
  );
}

function AuthErrorPanel({ error }: { error: unknown }) {
  if (error instanceof AuthError) {
    return (
      <div
        role="alert"
        className="animate-[fade-in_150ms_var(--ease-out)] rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-[13px] text-rose-700"
      >
        {error.message}
      </div>
    );
  }
  return <ErrorPanel error={error} />;
}

function DemoPanel({ onPick }: { onPick: (email: string) => void }) {
  const [resetting, setResetting] = useState(false);
  return (
    <div className="rounded-lg border border-dashed border-slate-300 bg-white p-5">
      <p className="eyebrow">Mock mode</p>
      <p className="mt-1 text-[13px] text-ink-secondary">No backend is contacted. Any password and any six-digit code are accepted.</p>
      <ul className="mt-4 space-y-1.5">
        {demoAccounts.map((a) => (
          <li key={a.email}>
            <button
              type="button"
              onClick={() => onPick(a.email)}
              className="flex w-full items-center justify-between rounded-lg border border-line px-3 py-2 text-left hover:bg-slate-50 transition-colors"
            >
              <span className="text-[13px] font-medium text-ink">{a.label}</span>
              <span className="text-[11px] text-ink-secondary">{a.role}</span>
            </button>
          </li>
        ))}
      </ul>
      <Button
        size="sm"
        variant="ghost"
        className="mt-3"
        loading={resetting}
        icon={<RotateCcw className="size-3" />}
        onClick={async () => {
          setResetting(true);
          (await import('@/mock/server')).resetMockDb();
          setResetting(false);
        }}
      >
        Reset demo data
      </Button>
    </div>
  );
}
