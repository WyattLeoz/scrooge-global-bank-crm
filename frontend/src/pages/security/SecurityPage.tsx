import { useId, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import { KeyRound, LogOut, ShieldCheck } from 'lucide-react';
import { useSession } from '@/auth/session';
import { userManagement } from '@/api/user-management';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button } from '@/components/ui/Button';
import { Card, PageHeader } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel, Notice } from '@/components/ui/misc';
import { fieldErrorMap } from '@/lib/errors';

/**
 * Self-service password changes and sign-out, with their session-ending effects explained.
 */
export function SecurityPage() {
  const { signOut } = useSession();
  const [passwordChanged, setPasswordChanged] = useState(false);
  const [signingOut, setSigningOut] = useState(false);

  return (
    <>
      <TopBar crumbs={[{ label: 'Security', to: '/app/security' }, { label: 'Sign-in and credentials' }]} />
      <PageHeader title="Security" description="Manage your password and sign out." />

      {passwordChanged && (
        <div className="mb-4 max-w-3xl">
          <Notice tone="emerald" icon={<ShieldCheck className="size-4" />}>
            <p className="font-semibold">Your password was changed</p>
            <p className="mt-0.5">Every CRM session has ended, including this one. Sign in again with your new password.</p>
            <Button
              variant="primary"
              className="mt-3"
              loading={signingOut}
              onClick={() => {
                setSigningOut(true);
                void signOut();
              }}
            >
              Return to sign in
            </Button>
          </Notice>
        </div>
      )}

      <div className="grid max-w-4xl gap-4 lg:grid-cols-2">
        <PasswordCard disabled={passwordChanged} onChanged={() => setPasswordChanged(true)} />

        <Card className="p-5">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-ink">
            <LogOut className="size-4 text-ink-muted" aria-hidden />
            Sign out
          </h2>
          <p className="mt-1.5 text-[13px] text-ink-secondary">
            Ends this session family at the CRM and the provider, and clears protected data from this browser.
          </p>
          <div className="mt-3">
            <Button
              icon={<LogOut className="size-3.5" />}
              loading={signingOut}
              onClick={() => {
                setSigningOut(true);
                void signOut();
              }}
            >
              Sign out
            </Button>
          </div>
        </Card>
      </div>

      <p className="mt-6 max-w-3xl text-[12px] text-ink-legal">
        Looking to update your name? That lives in{' '}
        <Link to="/app/profile" className="font-medium underline-offset-2 hover:underline">
          My profile
        </Link>
        .
      </p>
    </>
  );
}

function PasswordCard({ disabled, onChanged }: { disabled: boolean; onChanged: () => void }) {
  const formId = useId();
  const [open, setOpen] = useState(false);
  const [form, setForm] = useState({ newPassword: '', confirmPassword: '' });
  const { newPassword, confirmPassword } = form;
  const change = useMutation({
    mutationFn: () => userManagement.me.changePassword({ newPassword }),
    onSuccess: () => {
      close();
      onChanged();
    },
  });

  // A retyped password that already differs is worth saying before the request, not after.
  const mismatch = confirmPassword !== '' && confirmPassword !== newPassword;
  const incomplete = newPassword === '' || confirmPassword === '';
  const errors: Record<string, string> = {
    ...fieldErrorMap(change.error),
    ...(mismatch ? { confirmPassword: 'The passwords do not match.' } : {}),
  };

  const set = (key: 'newPassword' | 'confirmPassword') => (e: { target: { value: string } }) =>
    setForm((f) => ({ ...f, [key]: e.target.value }));

  function close() {
    change.reset();
    setForm({ newPassword: '', confirmPassword: '' });
    setOpen(false);
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    if (incomplete || mismatch || change.isPending) return;
    change.mutate();
  }

  return (
    <Card className="p-5">
      <h2 className="flex items-center gap-2 text-sm font-semibold text-ink">
        <KeyRound className="size-4 text-ink-muted" aria-hidden />
        Change password
      </h2>
      <p className="mt-1.5 text-[13px] text-ink-secondary">
        Replaces your password after a fresh provider authentication. Every CRM session ends, so you will sign in again.
      </p>
      <div className="mt-3">
        <Button variant="primary" disabled={disabled} onClick={() => setOpen(true)}>
          Change password
        </Button>
      </div>

      <Dialog
        open={open}
        onClose={close}
        title="Change your password"
        description="Your new password must satisfy the provider's policy. All CRM sessions end once it changes."
        footer={
          <>
            <Button onClick={close}>Cancel</Button>
            <Button type="submit" form={formId} variant="primary" loading={change.isPending} disabled={incomplete || mismatch}>
              Change password
            </Button>
          </>
        }
      >
        <form id={formId} onSubmit={onSubmit} noValidate className="space-y-4">
          {change.error != null && <ErrorPanel error={change.error} />}
          <TextField
            label="New password"
            type="password"
            reveal
            autoComplete="new-password"
            required
            value={newPassword}
            onChange={set('newPassword')}
            error={errors.newPassword}
          />
          <TextField
            label="Confirm new password"
            type="password"
            reveal
            autoComplete="new-password"
            required
            value={confirmPassword}
            onChange={set('confirmPassword')}
            error={errors.confirmPassword}
          />
        </form>
      </Dialog>
    </Card>
  );
}
