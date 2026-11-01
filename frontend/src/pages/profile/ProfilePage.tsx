import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery } from '@tanstack/react-query';
import { userManagement } from '@/api/userManagement';
import { userManagement as userApi } from '@/api/user-management';
import { useCurrentUser, useSession } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Pill, UserStatusPill } from '@/components/ui/Badge';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { TextField } from '@/components/ui/Field';
import { ErrorPanel } from '@/components/ui/misc';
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

  // An email change an administrator started is confirmed on its own page, which already knows the request.
  const emailChange = useQuery({
    queryKey: ['me', 'email-change-request', me.id],
    queryFn: () => userApi.me.emailChangeRequest(),
    retry: false,
  });
  const pendingEmail = emailChange.data?.request?.status === 'PENDING' ? emailChange.data.request : null;

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    save.mutate();
  }

  return (
    <>
      <TopBar crumbs={[{ label: 'Personal' }, { label: 'Profile' }]} />
      <PageHeader
        title={`${me.firstName} ${me.lastName}`}
        badges={
          <>
            <UserStatusPill status={me.status} />
            <Pill tone="slate">{roleLabel[me.role]}</Pill>
          </>
        }
        description="Your name, sign-in email and role."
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
            {me.role === 'ROOT_ADMIN' ? (
              <>
                Change your email from{' '}
                <Link to={`/app/team/${me.id}`} className="underline underline-offset-2 hover:text-ink transition-colors">
                  your Team record
                </Link>
                .
              </>
            ) : (
              'Your role and email are managed by an administrator.'
            )}
          </p>
        </Card>
        {pendingEmail && (
          <Card className="flex flex-wrap items-center justify-between gap-4 p-5 md:col-span-2">
            <div>
              <h2 className="text-sm font-semibold text-ink">Your email is changing to {pendingEmail.proposedEmail}</h2>
              <p className="mt-1 text-[13px] text-ink-secondary">Enter the code sent to that address to finish.</p>
            </div>
            <ButtonLink to="/email-change" variant="primary">
              Confirm new email
            </ButtonLink>
          </Card>
        )}
      </div>
    </>
  );
}
