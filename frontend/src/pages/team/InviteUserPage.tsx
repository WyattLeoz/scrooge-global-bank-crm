import { useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Clock3, Send } from 'lucide-react';
import type { UserCommandResponse } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Button, ButtonLink } from '@/components/ui/Button';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { TextField } from '@/components/ui/Field';
import { CopyId, ErrorPanel, Notice } from '@/components/ui/misc';
import { fieldErrorMap } from '@/lib/errors';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';

type Role = 'AGENT' | 'ADMIN';

export function InviteUserPage() {
  const me = useCurrentUser();
  const queryClient = useQueryClient();
  const idempotency = useIdempotencyKey();
  const [form, setForm] = useState({ firstName: '', lastName: '', email: '', role: 'AGENT' as Role });
  const [accepted, setAccepted] = useState<{ command: UserCommandResponse; email: string } | null>(null);
  const canInviteAdmin = me.role === 'ROOT_ADMIN';

  const invite = useMutation({
    mutationFn: () => {
      const body = { ...form, email: form.email.trim() };
      return userManagement.inviteUser(body, { idempotencyKey: idempotency.current(body) });
    },
    onSuccess: (command) => {
      idempotency.settle();
      void queryClient.invalidateQueries({ queryKey: ['users'] });
      setAccepted({ command, email: form.email.trim() });
    },
    onError: (error) => idempotency.settle(error),
  });
  const errors = fieldErrorMap(invite.error);
  const set = (key: 'firstName' | 'lastName' | 'email') => (e: { target: { value: string } }) =>
    setForm((f) => ({ ...f, [key]: e.target.value }));

  function onSubmit(e: FormEvent) {
    e.preventDefault();
    invite.mutate();
  }

  return (
    <>
      <TopBar crumbs={[{ label: 'Team Directory', to: '/app/team' }, { label: 'Invite user' }]} />
      <PageHeader
        title="Invite user"
        description="The invitee receives an email to set a password and enrol an authenticator. They stay pending until both are complete."
      />

      {accepted ? (
        <Card className="max-w-2xl p-6">
          <Notice tone="emerald" icon={<Clock3 className="size-4" />}>
            <p className="font-semibold">Invitation accepted for processing</p>
            <p className="mt-0.5">
              The invitation for <span className="font-semibold">{accepted.email}</span> is being dispatched asynchronously. The user
              appears as pending in the directory once the command completes.
            </p>
          </Notice>
          <dl className="mt-4">
            <DataRow label="Command ID">
              <CopyId id={accepted.command.commandId} />
            </DataRow>
            <DataRow label="Command status">
              <span className="font-mono text-xs">{accepted.command.status}</span>
            </DataRow>
          </dl>
          <div className="mt-5 flex gap-2">
            <Button
              onClick={() => {
                setAccepted(null);
                setForm({ firstName: '', lastName: '', email: '', role: 'AGENT' });
                invite.reset();
              }}
            >
              Invite another
            </Button>
            <ButtonLink to="/app/team" variant="primary">
              Back to directory
            </ButtonLink>
          </div>
        </Card>
      ) : (
        <form onSubmit={onSubmit} noValidate className="max-w-2xl space-y-6">
          {invite.error != null && <ErrorPanel error={invite.error} />}
          <Card className="p-6">
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField
                label="First name"
                value={form.firstName}
                onChange={set('firstName')}
                error={errors.firstName}
                maxLength={50}
                required
              />
              <TextField
                label="Last name"
                value={form.lastName}
                onChange={set('lastName')}
                error={errors.lastName}
                maxLength={50}
                required
              />
              <TextField
                className="sm:col-span-2"
                label="Work email"
                type="email"
                value={form.email}
                onChange={set('email')}
                error={errors.email}
                maxLength={255}
                required
                hint="Email reservations are permanent, including for disabled or deleted users."
              />
            </div>

            <fieldset className="mt-5">
              <legend className="mb-2 text-xs font-semibold text-ink-secondary">Role</legend>
              <div className="grid gap-2 sm:grid-cols-2">
                {(['AGENT', 'ADMIN'] as Role[]).map((role) => {
                  const disabled = role === 'ADMIN' && !canInviteAdmin;
                  return (
                    <label
                      key={role}
                      className={`flex cursor-pointer items-start gap-3 rounded-lg border p-3 ${
                        form.role === role ? 'border-brand bg-slate-50' : 'border-line'
                      } ${disabled ? 'cursor-not-allowed opacity-50' : ''}`}
                    >
                      <input
                        type="radio"
                        name="role"
                        value={role}
                        className="mt-0.5 accent-slate-900"
                        checked={form.role === role}
                        disabled={disabled}
                        onChange={() => setForm((f) => ({ ...f, role }))}
                      />
                      <span>
                        <span className="block text-[13px] font-semibold text-ink">{role === 'AGENT' ? 'Agent' : 'Admin'}</span>
                        <span className="block text-[11px] text-ink-secondary">
                          {role === 'AGENT'
                            ? 'Owns clients and their account records.'
                            : disabled
                              ? 'Only the root administrator can invite administrators.'
                              : 'Manages Agents and reads the audit directory.'}
                        </span>
                      </span>
                    </label>
                  );
                })}
              </div>
            </fieldset>
          </Card>
          <div className="flex justify-end gap-2">
            <ButtonLink to="/app/team">Cancel</ButtonLink>
            <Button type="submit" variant="primary" loading={invite.isPending} icon={<Send className="size-3.5" />}>
              Send invitation
            </Button>
          </div>
        </form>
      )}
    </>
  );
}
