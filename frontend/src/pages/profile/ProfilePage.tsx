import { useState, type FormEvent } from 'react';
import { useMutation } from '@tanstack/react-query';
import { API_MODE } from '@/api/http';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser, useSession } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, UserStatusPill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { TextField } from '@/components/ui/Field';
import { CopyId, ErrorPanel } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap } from '@/lib/errors';
import { formatDateTime, roleLabel } from '@/lib/format';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';

export function ProfilePage() {
  const me = useCurrentUser();
  const { setUser } = useSession();
  const toast = useToast();
  const idempotency = useIdempotencyKey();
  const [firstName, setFirstName] = useState(me.firstName);
  const [lastName, setLastName] = useState(me.lastName);

  const save = useMutation({
    mutationFn: () => {
      const body = { firstName: firstName.trim(), lastName: lastName.trim() };
      return userManagement.updateMe(body, { idempotencyKey: idempotency.current(body) });
    },
    onSuccess: (user) => {
      idempotency.settle();
      setUser(user);
      toast('Your name was updated.');
    },
    onError: (error) => idempotency.settle(error),
  });
  const errors = fieldErrorMap(save.error);
  const dirty = firstName.trim() !== me.firstName || lastName.trim() !== me.lastName;

  const [requestId, setRequestId] = useState('');
  const [code, setCode] = useState('');
  const verify = useMutation({
    mutationFn: () => userManagement.verifyEmailChange(me.id, requestId.trim(), code),
    onSuccess: () => {
      setRequestId('');
      setCode('');
      void userManagement.me().then(setUser, () => undefined);
      toast('Email change accepted. Your new login email applies once the change completes.');
    },
  });
  const canVerify = /^[0-9a-f-]{36}$/i.test(requestId.trim()) && /^\d{8}$/.test(code);

  function onVerify(e: FormEvent) {
    e.preventDefault();
    verify.mutate();
  }

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    save.mutate();
  }

  return (
    <>
      <TopBar crumbs={[{ label: 'My Account' }, { label: 'Profile' }]} />
      <PageHeader
        title={`${me.firstName} ${me.lastName}`}
        badges={
          <>
            <UserStatusPill status={me.status} />
            <Chip>{roleLabel[me.role]}</Chip>
          </>
        }
        description={
          <span className="flex items-center gap-1">
            UUID: <CopyId id={me.id} chip={false} />
          </span>
        }
      />
      <div className="grid max-w-4xl gap-4 md:grid-cols-2">
        <Card className="p-5">
          <h2 className="eyebrow mb-4">Name</h2>
          <form onSubmit={onSubmit} noValidate className="space-y-4">
            {save.error != null && <ErrorPanel error={save.error} />}
            <TextField
              label="First name"
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              error={errors.firstName}
              maxLength={50}
            />
            <TextField
              label="Last name"
              value={lastName}
              onChange={(e) => setLastName(e.target.value)}
              error={errors.lastName}
              maxLength={50}
            />
            <div className="flex justify-end">
              <Button type="submit" variant="primary" disabled={!dirty || !firstName.trim() || !lastName.trim()} loading={save.isPending}>
                Save name
              </Button>
            </div>
          </form>
        </Card>
        <Card className="p-5">
          <h2 className="eyebrow mb-4">Account</h2>
          <dl>
            <DataRow label="Login email">
              <span className="font-mono text-xs">{me.email}</span>
            </DataRow>
            <DataRow label="Role">{roleLabel[me.role]}</DataRow>
            <DataRow label="Legal entity">Singapore</DataRow>
            <DataRow label="Created">
              <span className="font-mono text-xs tnum">{formatDateTime(me.createdAt)}</span>
            </DataRow>
            <DataRow label="Onboarded">
              <span className="font-mono text-xs tnum">{formatDateTime(me.onboardingCompletedAt)}</span>
            </DataRow>
          </dl>
          <p className="mt-4 text-[11px] text-ink-legal">
            Your role and email are managed by an administrator
            {me.role === 'ROOT_ADMIN' ? '; as root you can change your email from your Team Directory record' : ''}.
          </p>
        </Card>
        <Card className="p-5 md:col-span-2">
          <h2 className="eyebrow mb-1">Confirm email change</h2>
          <p className="mb-4 text-[12px] text-ink-secondary">
            When an administrator changes your login email, enter the request ID they give you and the eight-digit code sent to your new
            address.
          </p>
          <form onSubmit={onVerify} noValidate className="grid gap-4 md:grid-cols-[2fr_1fr_auto] md:items-end">
            {verify.error != null && (
              <div className="md:col-span-3">
                <ErrorPanel error={verify.error} />
              </div>
            )}
            <TextField
              label="Request ID"
              value={requestId}
              onChange={(e) => setRequestId(e.target.value)}
              mono
              autoComplete="off"
              maxLength={36}
            />
            <TextField
              label="Verification code"
              inputMode="numeric"
              mono
              maxLength={8}
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
              hint={API_MODE === 'mock' ? 'Mock mode code: 24681357' : undefined}
            />
            <Button type="submit" variant="primary" disabled={!canVerify} loading={verify.isPending}>
              Confirm
            </Button>
          </form>
        </Card>
      </div>
    </>
  );
}
