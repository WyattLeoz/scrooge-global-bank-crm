import { useState, type ReactNode } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowUpCircle, Ban, KeyRound, Mail, MailPlus, PencilLine, Power, ShieldQuestion, Trash2, UserCheck } from 'lucide-react';
import { API_MODE } from '@/api/http';
import type { CrmUser, EmailChangeRequest, PromotionTransition } from '@/api/types';
import { userManagement } from '@/api/userManagement';
import { useCurrentUser } from '@/auth/session';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip, Pill, UserStatusPill } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow, MetricCard, PageHeader } from '@/components/ui/Card';
import { TextField } from '@/components/ui/Field';
import { CopyId, ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap, isCode } from '@/lib/errors';
import { formatDateTime, roleLabel } from '@/lib/format';
import { CommandDialog } from './CommandDialog';

type Action =
  | 'name'
  | 'resend'
  | 'reset'
  | 'mfa'
  | 'email'
  | 'emailVerify'
  | 'disable'
  | 'enable'
  | 'delete'
  | 'promote'
  | 'promoteComplete'
  | 'promoteCancel';

function usePersisted<T>(key: string): [T | null, (value: T | null) => void] {
  const [value, setValue] = useState<T | null>(() => {
    const raw = localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : null;
  });
  return [
    value,
    (next) => {
      if (next) localStorage.setItem(key, JSON.stringify(next));
      else localStorage.removeItem(key);
      setValue(next);
    },
  ];
}

export function UserDetailPage() {
  const { userId = '' } = useParams();
  const user = useQuery({ queryKey: ['users', userId], queryFn: () => userManagement.getUser(userId) });
  if (user.isPending) return <PageSkeleton />;
  if (user.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Team Directory', to: '/app/team' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={user.error} onRetry={() => void user.refetch()} />
      </>
    );
  }
  return <UserDetail key={user.data.id} user={user.data} />;
}

function UserDetail({ user }: { user: CrmUser }) {
  const me = useCurrentUser();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [action, setAction] = useState<Action | null>(null);
  const [firstName, setFirstName] = useState(user.firstName);
  const [lastName, setLastName] = useState(user.lastName);
  const [reference, setReference] = useState('');
  const [newEmail, setNewEmail] = useState('');
  const [code, setCode] = useState('');
  const [confirmText, setConfirmText] = useState('');
  const [promotion, setPromotion] = usePersisted<PromotionTransition>(`precision-ledger-promotion:${user.id}`);
  const [emailChange, setEmailChange] = usePersisted<EmailChangeRequest>(`precision-ledger-email-change:${user.id}`);

  const self = user.id === me.id;
  const isRoot = me.role === 'ROOT_ADMIN';
  const canManage = !self && user.role !== 'ROOT_ADMIN' && (user.role === 'AGENT' || isRoot);
  const canChangeEmail = canManage || (self && isRoot);
  const canPromote = isRoot && user.role === 'AGENT' && user.status === 'ACTIVE';
  const name = `${user.firstName} ${user.lastName}`;

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ['users'] });
  };
  const accepted = (what: string) => {
    toast(`${what} accepted. The change applies once the command completes.`);
    refresh();
  };
  const close = () => setAction(null);

  const refreshOnConflict = (error: unknown) => {
    if (isCode(error, 'USER_STATUS_CONFLICT') || isCode(error, 'USER_NOT_PENDING')) refresh();
  };

  return (
    <>
      <TopBar crumbs={[{ label: 'Team Directory', to: '/app/team' }, { label: name }]} />
      <PageHeader
        title={name}
        badges={
          <>
            <UserStatusPill status={user.status} />
            <Chip>{roleLabel[user.role]}</Chip>
          </>
        }
        description={
          <span className="flex items-center gap-1">
            UUID: <CopyId id={user.id} chip={false} />
          </span>
        }
      />

      {self && (
        <div className="mb-6">
          <Notice>
            This is your own account. Administrative lifecycle actions cannot target yourself; use My Profile and Security instead.
          </Notice>
        </div>
      )}
      {!self && !canManage && (
        <div className="mb-6">
          <Notice>
            {user.role === 'ROOT_ADMIN'
              ? 'The root administrator is created by bootstrap and cannot be managed through the CRM.'
              : 'Only the root administrator can manage other administrators.'}
          </Notice>
        </div>
      )}

      <div className="mb-8 grid gap-4 md:grid-cols-3">
        <MetricCard eyebrow="Identity" icon={<Mail className="size-4" />}>
          <p className="mb-3 truncate font-mono text-[13px] font-semibold text-ink">{user.email}</p>
          <dl className="border-t border-line-subtle pt-2">
            <DataRow label="Role">{roleLabel[user.role]}</DataRow>
            <DataRow label="Legal entity">SG</DataRow>
          </dl>
        </MetricCard>
        <MetricCard eyebrow="Onboarding" icon={<UserCheck className="size-4" />}>
          <p className="mb-3 text-[15px] font-semibold text-ink">
            {user.onboardingCompletedAt ? 'Completed' : 'Password and TOTP pending'}
          </p>
          <dl className="border-t border-line-subtle pt-2">
            <DataRow label="Invited">
              <span className="font-mono text-xs tnum">{formatDateTime(user.createdAt)}</span>
            </DataRow>
            <DataRow label="Completed">
              <span className="font-mono text-xs tnum">{formatDateTime(user.onboardingCompletedAt)}</span>
            </DataRow>
          </dl>
        </MetricCard>
        <MetricCard eyebrow="Access" icon={<Power className="size-4" />}>
          <p className="mb-3 text-[15px] font-semibold text-ink">
            {user.status === 'ACTIVE' ? 'May sign in' : user.status === 'PENDING' ? 'Cannot sign in yet' : 'Access withdrawn'}
          </p>
          <p className="border-t border-line-subtle pt-2 text-[12px] text-ink-secondary">
            Sessions end after 30 minutes of inactivity or 8 hours from sign-in, whichever is first.
          </p>
        </MetricCard>
      </div>

      {(canManage || canChangeEmail) && (
        <div className="grid gap-4 lg:grid-cols-2">
          <Card className="divide-y divide-line-subtle">
            <h2 className="eyebrow px-5 pt-5 pb-3">Profile & invitation</h2>
            {canManage && (
              <ActionRow
                icon={<PencilLine className="size-4" />}
                title="Edit name"
                text="Update first and last name only."
                action={
                  <Button size="sm" onClick={() => setAction('name')}>
                    Edit
                  </Button>
                }
              />
            )}
            {canManage && user.status === 'PENDING' && (
              <ActionRow
                icon={<MailPlus className="size-4" />}
                title="Resend invitation"
                text="Send a fresh onboarding email to this pending user."
                action={
                  <Button size="sm" onClick={() => setAction('resend')}>
                    Resend
                  </Button>
                }
              />
            )}
            {canChangeEmail && (
              <ActionRow
                icon={<Mail className="size-4" />}
                title="Change login email"
                text={
                  emailChange && emailChange.status === 'PENDING' ? (
                    self ? (
                      `Awaiting verification code, expires ${formatDateTime(emailChange.expiresAt)}.`
                    ) : (
                      <span className="flex flex-wrap items-center gap-1">
                        {user.firstName} must confirm the code from My Profile before {formatDateTime(emailChange.expiresAt)}. Request ID:
                        <CopyId id={emailChange.requestId} chip={false} />
                      </span>
                    )
                  ) : (
                    'Send a single-use code to the new address; the change applies after the code is redeemed.'
                  )
                }
                action={
                  emailChange && emailChange.status === 'PENDING' ? (
                    self ? (
                      <Button size="sm" variant="primary" onClick={() => setAction('emailVerify')}>
                        Enter code
                      </Button>
                    ) : (
                      <Button size="sm" onClick={() => setEmailChange(null)}>
                        Discard
                      </Button>
                    )
                  ) : (
                    <Button size="sm" onClick={() => setAction('email')}>
                      Start
                    </Button>
                  )
                }
              />
            )}
          </Card>

          {canManage && (
            <Card className="divide-y divide-line-subtle">
              <h2 className="eyebrow px-5 pt-5 pb-3">Credentials</h2>
              <ActionRow
                icon={<KeyRound className="size-4" />}
                title="Initiate password reset"
                text={user.status === 'ACTIVE' ? 'Authorize Cognito to send this user a reset code.' : 'Available for active users only.'}
                action={
                  <Button size="sm" disabled={user.status !== 'ACTIVE'} onClick={() => setAction('reset')}>
                    Reset
                  </Button>
                }
              />
              <ActionRow
                icon={<ShieldQuestion className="size-4" />}
                title="Recover lost authenticator"
                text="After verifying identity out of band, let the user re-enrol TOTP at next sign-in."
                action={
                  <Button size="sm" disabled={user.status !== 'ACTIVE'} onClick={() => setAction('mfa')}>
                    Recover
                  </Button>
                }
              />
            </Card>
          )}

          {canPromote && (
            <Card className="divide-y divide-line-subtle lg:col-span-2">
              <h2 className="eyebrow px-5 pt-5 pb-3">Agent-to-Admin promotion · Root only</h2>
              <ActionRow
                icon={<ArrowUpCircle className="size-4" />}
                title={promotion ? 'Promotion handover in progress' : 'Promote to Admin'}
                text={
                  API_MODE !== 'mock' ? (
                    'Client handover integration is pending. Promotion is available in the demo only.'
                  ) : promotion ? (
                    <span className="flex flex-wrap items-center gap-2">
                      Transition <CopyId id={promotion.transitionId} />{' '}
                      <Pill tone={promotion.status === 'READY' ? 'emerald' : 'amber'}>{promotion.status}</Pill>
                      <span>Completion requires zero client assignments.</span>
                    </span>
                  ) : (
                    'Starts a handover. The Agent keeps their role until every client assignment has been handed over.'
                  )
                }
                action={
                  promotion ? (
                    <div className="flex gap-2">
                      <Button size="sm" onClick={() => setAction('promoteCancel')}>
                        Cancel
                      </Button>
                      <Button size="sm" variant="primary" onClick={() => setAction('promoteComplete')}>
                        Complete
                      </Button>
                    </div>
                  ) : (
                    <Button size="sm" disabled={API_MODE !== 'mock'} onClick={() => setAction('promote')}>
                      Start
                    </Button>
                  )
                }
              />
            </Card>
          )}

          {canManage && (
            <Card className="border-rose-200 lg:col-span-2">
              <div className="divide-y divide-line-subtle">
                <h2 className="eyebrow px-5 pt-5 pb-3 text-rose-600!">Lifecycle</h2>
                {user.status === 'ACTIVE' && (
                  <ActionRow
                    icon={<Ban className="size-4" />}
                    title="Disable user"
                    text="Withdraws access and ends every session immediately. Can be re-enabled."
                    action={
                      <Button size="sm" variant="danger" onClick={() => setAction('disable')}>
                        Disable
                      </Button>
                    }
                  />
                )}
                {user.status === 'DISABLED' && (
                  <ActionRow
                    icon={<Power className="size-4" />}
                    title="Re-enable user"
                    text="Restores access under the same identity. Old sessions are not revived."
                    action={
                      <Button size="sm" onClick={() => setAction('enable')}>
                        Enable
                      </Button>
                    }
                  />
                )}
                <ActionRow
                  icon={<Trash2 className="size-4" />}
                  title="Delete user permanently"
                  text="Irreversible. Ends sessions, keeps audit attribution and the email reservation, and disables the identity-provider profile."
                  action={
                    <Button size="sm" variant="danger" onClick={() => setAction('delete')}>
                      Delete
                    </Button>
                  }
                />
              </div>
            </Card>
          )}
        </div>
      )}

      <CommandDialog
        open={action === 'name'}
        onClose={close}
        title={`Edit name for ${name}`}
        description="Only first and last name can be changed here."
        confirmLabel="Save name"
        canSubmit={Boolean(firstName.trim() && lastName.trim())}
        input={[firstName.trim(), lastName.trim()]}
        run={(key) =>
          userManagement.updateUser(user.id, { firstName: firstName.trim(), lastName: lastName.trim() }, { idempotencyKey: key })
        }
        onDone={(updated) => {
          queryClient.setQueryData(['users', user.id], updated);
          refresh();
          toast('Name updated.');
        }}
      >
        {(error) => (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField
              label="First name"
              value={firstName}
              onChange={(e) => setFirstName(e.target.value)}
              error={fieldErrorMap(error).firstName}
              maxLength={50}
            />
            <TextField
              label="Last name"
              value={lastName}
              onChange={(e) => setLastName(e.target.value)}
              error={fieldErrorMap(error).lastName}
              maxLength={50}
            />
          </div>
        )}
      </CommandDialog>

      <CommandDialog
        open={action === 'resend'}
        onClose={close}
        title={`Resend invitation to ${name}?`}
        description={`A new onboarding email will be sent to ${user.email}.`}
        confirmLabel="Resend invitation"
        run={(key) =>
          userManagement.resendInvitation(user.id, { idempotencyKey: key }).catch((e) => {
            refreshOnConflict(e);
            throw e;
          })
        }
        onDone={() => accepted('Invitation resend')}
      />

      <CommandDialog
        open={action === 'reset'}
        onClose={close}
        title={`Reset password for ${name}?`}
        description="Cognito will send a reset code to the user's email. Their current password stops working once they complete the reset."
        confirmLabel="Send reset code"
        run={(key) => userManagement.initiatePasswordReset(user.id, { idempotencyKey: key })}
        onDone={() => accepted('Password reset')}
      />

      <CommandDialog
        open={action === 'mfa'}
        onClose={close}
        title={`Recover authenticator for ${name}`}
        description="Record the reference for the out-of-band identity check you performed. The user re-enrols TOTP at their next sign-in."
        confirmLabel="Start recovery"
        canSubmit={Boolean(reference.trim())}
        input={reference.trim()}
        run={(key) => userManagement.startMfaRecovery(user.id, reference.trim(), { idempotencyKey: key })}
        onDone={() => {
          setReference('');
          accepted('Authenticator recovery');
        }}
      >
        {(error) => (
          <TextField
            label="Verification reference"
            value={reference}
            onChange={(e) => setReference(e.target.value)}
            maxLength={128}
            error={fieldErrorMap(error).verificationReference}
            placeholder="e.g. Service desk ticket SD-20417"
          />
        )}
      </CommandDialog>

      <CommandDialog
        open={action === 'email'}
        onClose={close}
        title={`Change login email for ${name}`}
        description="A single-use, expiring verification code is sent to the new address. The current email stays active until it is redeemed."
        confirmLabel="Send verification code"
        canSubmit={Boolean(newEmail.trim())}
        input={newEmail.trim()}
        run={(key) => userManagement.requestEmailChange(user.id, newEmail.trim(), { idempotencyKey: key })}
        onDone={(request) => {
          setEmailChange(request);
          setNewEmail('');
          toast('Verification code sent to the new address.');
        }}
      >
        {(error) => (
          <TextField
            label="New email"
            type="email"
            value={newEmail}
            onChange={(e) => setNewEmail(e.target.value)}
            error={fieldErrorMap(error).email}
            maxLength={255}
          />
        )}
      </CommandDialog>

      <CommandDialog
        open={action === 'emailVerify'}
        onClose={close}
        title="Enter email verification code"
        description="The user reads the eight-digit code from their new mailbox. Codes are single-use and expire."
        confirmLabel="Verify code"
        canSubmit={/^\d{8}$/.test(code)}
        run={() => userManagement.verifyEmailChange(user.id, emailChange!.requestId, code)}
        onDone={(result) => {
          setEmailChange(result.status === 'COMPLETED' || result.status === 'APPLYING' ? null : result);
          setCode('');
          accepted('Email change');
        }}
      >
        {() => (
          <div className="space-y-3">
            <TextField
              label="Verification code"
              inputMode="numeric"
              mono
              maxLength={8}
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))}
              hint={API_MODE === 'mock' ? 'Mock mode code: 24681357' : undefined}
            />
            <button
              type="button"
              className="text-xs font-medium text-ink-secondary underline"
              onClick={() => {
                setEmailChange(null);
                close();
              }}
            >
              Discard this request and start again
            </button>
          </div>
        )}
      </CommandDialog>

      <CommandDialog
        open={action === 'promote'}
        onClose={close}
        title={`Start promotion for ${name}?`}
        description="This begins an Agent-to-Admin handover. The user keeps the Agent role until you complete it, which requires zero client assignments."
        confirmLabel="Start handover"
        run={(key) => userManagement.startPromotion(user.id, { idempotencyKey: key })}
        onDone={(t) => {
          setPromotion(t);
          toast('Promotion handover started.');
        }}
      />

      <CommandDialog
        open={action === 'promoteComplete'}
        onClose={close}
        title={`Complete promotion for ${name}?`}
        description="Client Management must report zero client assignments. On success the user becomes an Admin and loses all client and account access."
        confirmLabel="Complete promotion"
        run={(key) =>
          userManagement.completePromotion(user.id, promotion!.transitionId, { idempotencyKey: key }).catch((e) => {
            if (isCode(e, 'CLIENT_ASSIGNMENTS_REMAIN')) setPromotion({ ...promotion!, status: 'BLOCKED' });
            throw e;
          })
        }
        onDone={() => {
          setPromotion(null);
          refresh();
          toast(`${name} is now an Admin.`);
        }}
      />

      <CommandDialog
        open={action === 'promoteCancel'}
        onClose={close}
        title="Cancel promotion handover?"
        description="The user remains an Agent with their current client assignments."
        confirmLabel="Cancel handover"
        run={() => userManagement.cancelPromotion(user.id, promotion!.transitionId)}
        onDone={() => {
          setPromotion(null);
          toast('Promotion cancelled.');
        }}
      />

      <CommandDialog
        open={action === 'disable'}
        onClose={close}
        tone="danger"
        title={`Disable ${name}?`}
        description="Access is withdrawn and every active session ends immediately. You can re-enable the user later; they must sign in again."
        confirmLabel="Disable user"
        run={(key) =>
          userManagement.disableUser(user.id, { idempotencyKey: key }).catch((e) => {
            refreshOnConflict(e);
            throw e;
          })
        }
        onDone={() => accepted('Disable')}
      />

      <CommandDialog
        open={action === 'enable'}
        onClose={close}
        title={`Re-enable ${name}?`}
        description="The user regains access under the same identity. No earlier session is revived; they must sign in with password and TOTP."
        confirmLabel="Enable user"
        run={(key) =>
          userManagement.enableUser(user.id, { idempotencyKey: key }).catch((e) => {
            refreshOnConflict(e);
            throw e;
          })
        }
        onDone={() => accepted('Enable')}
      />

      <CommandDialog
        open={action === 'delete'}
        onClose={() => {
          setConfirmText('');
          close();
        }}
        tone="danger"
        title={`Permanently delete ${name}?`}
        description="This cannot be undone. The user is removed from the directory, every session ends, the email stays reserved, and audit attribution is retained."
        confirmLabel="Delete permanently"
        canSubmit={confirmText.trim().toLowerCase() === user.email.toLowerCase()}
        run={(key) => userManagement.deleteUser(user.id, { idempotencyKey: key })}
        onDone={() => {
          toast(`${name} was deleted.`);
          queryClient.removeQueries({ queryKey: ['users', user.id] });
          refresh();
          navigate('/app/team');
        }}
      >
        {() => (
          <TextField
            label={`Type ${user.email} to confirm`}
            value={confirmText}
            onChange={(e) => setConfirmText(e.target.value)}
            autoComplete="off"
            mono
          />
        )}
      </CommandDialog>
    </>
  );
}

function ActionRow({ icon, title, text, action }: { icon: ReactNode; title: string; text: ReactNode; action: ReactNode }) {
  return (
    <div className="flex items-center gap-4 px-5 py-4">
      <span className="text-ink-muted" aria-hidden>
        {icon}
      </span>
      <div className="min-w-0 flex-1">
        <p className="text-[13px] font-semibold text-ink">{title}</p>
        <div className="mt-0.5 text-[12px] text-ink-secondary">{text}</div>
      </div>
      {action}
    </div>
  );
}
