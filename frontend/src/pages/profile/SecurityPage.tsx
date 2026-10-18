import { useState, type FormEvent } from 'react';
import { Clock, KeyRound, LogOut, Timer } from 'lucide-react';
import { userManagement } from '@/api/userManagement';
import { AuthError, identityProvider, type AuthStep } from '@/auth/provider';
import { useCurrentUser, useSession } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { fieldErrorMap } from '@/lib/errors';
import { PasswordRequirements } from '@/components/auth/PasswordRequirements';

export function SecurityPage() {
  const me = useCurrentUser();
  const { replaceTokens, signOut, markCredentialTransition } = useSession();
  const [current, setCurrent] = useState('');
  const [code, setCode] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [loggingOut, setLoggingOut] = useState(false);

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    if (next !== confirm) {
      setError(new AuthError('The new passwords do not match.'));
      return;
    }
    setBusy(true);
    try {
      // The service requires a fresh password-and-TOTP authentication for this change.
      let step: AuthStep = await identityProvider.signIn(me.email, current);
      if (step.kind === 'totp') step = await identityProvider.answerTotp(step, code.trim());
      if (step.kind !== 'done') throw new AuthError('Re-authentication could not be completed. Sign in again and retry.');
      replaceTokens(step.tokens);
      await userManagement.changePassword(next);
      markCredentialTransition(me.email);
      await signOut('password-changed');
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <TopBar crumbs={[{ label: 'My Account' }, { label: 'Security & Password' }]} />
      <PageHeader
        title="Security & Password"
        description="Credentials are held by Cognito. Changing your password ends every CRM session."
      />

      <div className="grid max-w-4xl gap-4 md:grid-cols-[1.4fr_1fr]">
        <Card className="p-5">
          <h2 className="eyebrow mb-4 flex items-center gap-2">
            <KeyRound className="size-3.5" aria-hidden /> Change password
          </h2>
          <form onSubmit={onSubmit} noValidate className="space-y-4">
            {error != null &&
              (error instanceof AuthError ? (
                <div role="alert" className="rounded-lg border border-rose-200 bg-rose-50 px-4 py-3 text-[13px] text-rose-700">
                  {error.message}
                </div>
              ) : (
                <ErrorPanel error={error} />
              ))}
            <TextField
              label="Current password"
              type="password"
              autoComplete="current-password"
              value={current}
              onChange={(e) => setCurrent(e.target.value)}
            />
            <TextField
              label="Authenticator code"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              mono
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
              hint="Required to re-authenticate before the change."
            />
            <TextField
              label="New password"
              type="password"
              autoComplete="new-password"
              value={next}
              onChange={(e) => setNext(e.target.value)}
              error={fieldErrorMap(error).newPassword}
            />
            <PasswordRequirements value={next} />
            <TextField
              label="Confirm new password"
              type="password"
              autoComplete="new-password"
              value={confirm}
              onChange={(e) => setConfirm(e.target.value)}
            />
            <div className="flex justify-end">
              <Button type="submit" variant="primary" loading={busy} disabled={!current || code.length !== 6 || !next}>
                Change password
              </Button>
            </div>
          </form>
        </Card>

        <div className="space-y-4">
          <Card className="p-5">
            <h2 className="eyebrow mb-3">Session policy</h2>
            <ul className="space-y-3 text-[13px] text-ink-secondary">
              <li className="flex gap-2.5">
                <Timer className="mt-0.5 size-4 shrink-0 text-ink-muted" aria-hidden />
                Ends after 30 minutes without a user-initiated action.
              </li>
              <li className="flex gap-2.5">
                <Clock className="mt-0.5 size-4 shrink-0 text-ink-muted" aria-hidden />
                Ends 8 hours after sign-in regardless of activity.
              </li>
            </ul>
            <p className="mt-3 text-[11px] text-ink-legal">The server is authoritative; background refreshes never extend your session.</p>
          </Card>
          <Card className="p-5">
            <h2 className="eyebrow mb-3">This session</h2>
            <p className="mb-4 text-[13px] text-ink-secondary">
              Logging out ends only this browser's session. Other signed-in devices stay active.
            </p>
            <Button
              icon={<LogOut className="size-3.5" />}
              loading={loggingOut}
              onClick={async () => {
                setLoggingOut(true);
                await signOut('logout');
              }}
            >
              Log out
            </Button>
          </Card>
          <Notice>Lost your authenticator? Ask an administrator to start an authenticator recovery for your account.</Notice>
        </div>
      </div>
    </>
  );
}
