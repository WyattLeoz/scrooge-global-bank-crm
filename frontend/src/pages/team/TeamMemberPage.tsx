import { useState, type ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowUpRight, KeyRound, Mail, MailPlus, PencilLine, Power, ShieldCheck, ShieldOff, Trash2, UserCog } from 'lucide-react';
import { useSession } from '@/auth/session';
import {
  userManagement,
  type EmailChangeRequestResponse,
  type PromotionTransitionResponse,
  type CurrentPromotionResponse,
  type UserCommandResponse,
  type UserResponse,
  type UserPage,
} from '@/api/user-management';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Chip } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Card, DataRow, PageHeader } from '@/components/ui/Card';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextField } from '@/components/ui/Field';
import { CopyId, ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { fieldErrorMap } from '@/lib/errors';
import { formatDateTime } from '@/lib/format';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';
import { canAdminister, canStartPromotion, roleLabel } from '@/lib/access';
import { UserRolePill, UserStatusPill } from './shared';

export function TeamMemberPage() {
  const { userId = '' } = useParams();
  const { currentUser } = useSession();
  const queryClient = useQueryClient();

  const member = useQuery({ queryKey: ['team', userId], queryFn: () => userManagement.users.get(userId) });

  if (member.isPending) return <PageSkeleton />;
  if (member.isError) {
    return (
      <>
        <TopBar crumbs={[{ label: 'Team', to: '/app/team' }, { label: 'Unavailable' }]} />
        <ErrorPanel error={member.error} onRetry={() => void member.refetch()} />
        <Link to="/app/team" className="mt-4 inline-block text-[13px] font-medium text-ink-secondary hover:text-ink">
          ← Back to directory
        </Link>
      </>
    );
  }

  const user = member.data;
  const name = `${user.firstName} ${user.lastName}`;
  const permitted = canAdminister(currentUser, user);
  const isSelf = currentUser?.id === user.id;
  const invalidate = () => {
    void queryClient.invalidateQueries({ queryKey: ['team', userId] });
    void queryClient.invalidateQueries({ queryKey: ['team', 'list'] });
  };

  return (
    <>
      <TopBar crumbs={[{ label: 'Team', to: '/app/team' }, { label: name }]} />

      <PageHeader
        title={name}
        badges={
          <>
            <UserRolePill role={user.role} />
            <UserStatusPill status={user.status} />
          </>
        }
        description={
          <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
            <span className="font-mono text-xs">{user.email}</span>
            <span className="text-ink-muted">·</span>
            <span className="flex items-center gap-1">
              UUID: <CopyId id={user.id} chip={false} />
            </span>
          </span>
        }
      />

      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="p-5">
          <h2 className="eyebrow mb-3">Account</h2>
          <dl>
            <DataRow label="Role">{roleLabel(user.role)}</DataRow>
            <DataRow label="Account status">
              <UserStatusPill status={user.status} />
            </DataRow>
            <DataRow label="Onboarding completed">
              <span className="font-mono text-xs tnum">
                {user.onboardingCompletedAt ? formatDateTime(user.onboardingCompletedAt) : 'Not yet'}
              </span>
            </DataRow>
            <DataRow label="Added">
              <span className="font-mono text-xs tnum">{formatDateTime(user.createdAt)}</span>
            </DataRow>
          </dl>
        </Card>

        <AdministrationCard user={user} permitted={permitted} isSelf={isSelf} invalidate={invalidate} />
      </div>

      {permitted && canStartPromotion(currentUser, user) && <PromotionCard user={user} invalidate={invalidate} />}
    </>
  );
}

function AdministrationCard({
  user,
  permitted,
  isSelf,
  invalidate,
}: {
  user: UserResponse;
  permitted: boolean;
  isSelf: boolean;
  invalidate: () => void;
}) {
  const [dialog, setDialog] = useState<null | 'rename' | 'resend' | 'disable' | 'enable' | 'reset' | 'mfa' | 'email' | 'delete'>(null);
  const [accountDeleted, setAccountDeleted] = useState(false);
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  if (!permitted) {
    return (
      <Card className="p-5">
        <h2 className="eyebrow mb-3">Administration</h2>
        <Notice tone="slate" icon={<ShieldCheck className="size-4" />}>
          {isSelf ? (
            <>
              <p className="font-semibold">This is your own account</p>
              <p className="mt-0.5">
                Manage your name from{' '}
                <Link to="/app/profile" className="font-medium underline-offset-2 hover:underline">
                  My profile
                </Link>{' '}
                and your password from{' '}
                <Link to="/app/security" className="font-medium underline-offset-2 hover:underline">
                  Security
                </Link>
                .
              </p>
            </>
          ) : (
            <>
              <p className="font-semibold">No administration actions</p>
              <p className="mt-0.5">Your role cannot administer this account. Root is never managed from here.</p>
            </>
          )}
        </Notice>
      </Card>
    );
  }

  const close = () => setDialog(null);

  return (
    <Card className="p-5">
      <h2 className="eyebrow mb-3">Administration</h2>
      <div className="flex flex-wrap gap-2">
        <Button icon={<PencilLine className="size-3.5" />} onClick={() => setDialog('rename')}>
          Edit name
        </Button>
        {user.status === 'PENDING' && (
          <Button icon={<MailPlus className="size-3.5" />} onClick={() => setDialog('resend')}>
            Resend invitation
          </Button>
        )}
        {user.status === 'ACTIVE' && (
          <Button variant="danger" icon={<ShieldOff className="size-3.5" />} onClick={() => setDialog('disable')}>
            Disable account
          </Button>
        )}
        {user.status === 'DISABLED' && (
          <Button icon={<Power className="size-3.5" />} onClick={() => setDialog('enable')}>
            Re-enable account
          </Button>
        )}
        <Button icon={<KeyRound className="size-3.5" />} onClick={() => setDialog('reset')}>
          Send password reset
        </Button>
        <Button icon={<UserCog className="size-3.5" />} onClick={() => setDialog('mfa')}>
          Start MFA recovery
        </Button>
        <Button icon={<Mail className="size-3.5" />} onClick={() => setDialog('email')}>
          Change email
        </Button>
        <Button variant="danger" icon={<Trash2 className="size-3.5" />} onClick={() => setDialog('delete')}>
          Delete account
        </Button>
      </div>

      <RenameDialog open={dialog === 'rename'} onClose={close} user={user} invalidate={invalidate} />
      <CommandDialog
        open={dialog === 'resend'}
        onClose={close}
        title={`Resend the invitation to ${user.firstName}?`}
        description="Resends the pending invitation. This does not activate the account or confirm email delivery."
        confirmLabel="Resend invitation"
        successMessage="Invitation resend accepted."
        run={(key) => userManagement.users.resendInvitation(user.id, key)}
        onAccepted={invalidate}
      />
      <CommandDialog
        open={dialog === 'disable'}
        onClose={close}
        title={`Disable ${user.firstName} ${user.lastName}?`}
        tone="danger"
        description="Ends every active session immediately. The account stays disabled until an administrator re-enables it."
        confirmLabel="Disable account"
        successMessage="Disable accepted. Every session was ended."
        run={(key) => userManagement.users.disable(user.id, key)}
        onAccepted={invalidate}
      />
      <CommandDialog
        open={dialog === 'enable'}
        onClose={close}
        title={`Re-enable ${user.firstName} ${user.lastName}?`}
        description="Restores the same identity. No earlier session is revived, so the person must sign in again with their password and authenticator."
        confirmLabel="Re-enable account"
        successMessage="Enable accepted. A fresh sign-in is required."
        run={(key) => userManagement.users.enable(user.id, key)}
        onAccepted={invalidate}
      />
      <CommandDialog
        open={dialog === 'reset'}
        onClose={close}
        title={`Send a password reset to ${user.firstName}?`}
        description="Queues a reset code by email. Once the reset is processed, the person must set a new password before they can sign in again."
        confirmLabel="Send reset code"
        successMessage="Password reset accepted for delivery."
        successDetails={
          <div className="space-y-2 text-[13px] text-ink-secondary">
            <p>Ask {user.firstName} to open this page and enter their account email, emailed reset code, and a new password:</p>
            <a
              className="block break-all font-medium text-ink underline underline-offset-2"
              href="/reset-password"
              target="_blank"
              rel="noreferrer"
            >
              {globalThis.location.origin}/reset-password
            </a>
            <p>They can also choose Enter reset code on the app’s sign-in page.</p>
          </div>
        }
        run={(key) => userManagement.users.resetPassword(user.id, key)}
        onAccepted={invalidate}
      />
      <MfaRecoveryDialog open={dialog === 'mfa'} onClose={close} user={user} invalidate={invalidate} />
      <EmailChangeDialog open={dialog === 'email'} onClose={close} user={user} invalidate={invalidate} />
      <CommandDialog
        open={dialog === 'delete'}
        onClose={() => {
          const accountRetired = accountDeleted;
          setAccountDeleted(false);
          close();
          if (accountRetired) navigate('/app/team');
        }}
        title={`Delete ${user.firstName} ${user.lastName}?`}
        tone="danger"
        description="Terminal and irreversible. Every session ends, the account is never re-enabled, and the email stays reserved. The identity-provider profile is disabled, not erased."
        confirmLabel="Delete account"
        successMessage="Deletion accepted. The account is retired and its sessions ended."
        run={(key) => userManagement.users.remove(user.id, key)}
        onAccepted={() => {
          setAccountDeleted(true);
          // The account no longer exists to read back; only the directory changes.
          void queryClient.invalidateQueries({ queryKey: ['team', 'list'] });
        }}
      />
    </Card>
  );
}

function CommandDialog({
  open,
  onClose,
  title,
  description,
  confirmLabel,
  successMessage,
  successDetails,
  run,
  onAccepted,
  tone = 'default',
}: {
  open: boolean;
  onClose: () => void;
  title: string;
  description: ReactNode;
  confirmLabel: string;
  successMessage: string;
  successDetails?: ReactNode;
  run: (idempotencyKey: string) => Promise<UserCommandResponse>;
  onAccepted: () => void;
  tone?: 'default' | 'danger';
}) {
  const toast = useToast();
  const idempotency = useIdempotencyKey();
  const [accepted, setAccepted] = useState<string | null>(null);
  const command = useMutation({
    mutationFn: () => run(idempotency.current()),
    onSuccess: (result) => {
      idempotency.settle();
      onAccepted();
      setAccepted(result.commandId);
      toast(successMessage);
    },
    onError: (error) => idempotency.settle(error),
  });

  const close = () => {
    command.reset();
    setAccepted(null);
    onClose();
  };

  return (
    <Dialog
      open={open}
      onClose={close}
      title={title}
      tone={tone}
      description={description}
      footer={
        accepted ? (
          <Button variant="primary" onClick={close}>
            Done
          </Button>
        ) : (
          <>
            <Button onClick={close}>Cancel</Button>
            <Button
              variant={tone === 'danger' ? 'danger' : 'primary'}
              className={tone === 'danger' ? 'border-rose-600 bg-rose-600 text-white hover:bg-rose-700' : ''}
              loading={command.isPending}
              onClick={() => command.mutate()}
            >
              {confirmLabel}
            </Button>
          </>
        )
      }
    >
      {accepted ? (
        <div className="space-y-3">
          <Notice tone="emerald">
            <p className="font-semibold">Accepted</p>
            <p className="mt-0.5 flex items-center gap-1.5">
              Command reference <CopyId id={accepted} prefix="cmd_" />
            </p>
          </Notice>
          {successDetails}
        </div>
      ) : (
        command.error != null && <ErrorPanel error={command.error} />
      )}
    </Dialog>
  );
}

function RenameDialog({
  open,
  onClose,
  user,
  invalidate,
}: {
  open: boolean;
  onClose: () => void;
  user: UserResponse;
  invalidate: () => void;
}) {
  const toast = useToast();
  const idempotency = useIdempotencyKey();
  const [form, setForm] = useState({ firstName: user.firstName, lastName: user.lastName });
  const rename = useMutation({
    mutationFn: () => userManagement.users.updateName(user.id, form, idempotency.current(form)),
    onSuccess: () => {
      idempotency.settle();
      invalidate();
      toast('Name updated.');
      onClose();
    },
    onError: (error) => idempotency.settle(error),
  });
  const errors = fieldErrorMap(rename.error);

  return (
    <Dialog
      open={open}
      onClose={() => {
        rename.reset();
        onClose();
      }}
      title={`Edit the name for ${user.firstName} ${user.lastName}`}
      description="Only the first and last name can be changed. Role, status and email follow their own workflows."
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" loading={rename.isPending} onClick={() => rename.mutate()}>
            Save name
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {rename.error != null && <ErrorPanel error={rename.error} />}
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="First name"
            maxLength={50}
            value={form.firstName}
            onChange={(e) => setForm((f) => ({ ...f, firstName: e.target.value }))}
            error={errors.firstName}
          />
          <TextField
            label="Last name"
            maxLength={50}
            value={form.lastName}
            onChange={(e) => setForm((f) => ({ ...f, lastName: e.target.value }))}
            error={errors.lastName}
          />
        </div>
      </div>
    </Dialog>
  );
}

function MfaRecoveryDialog({
  open,
  onClose,
  user,
  invalidate,
}: {
  open: boolean;
  onClose: () => void;
  user: UserResponse;
  invalidate: () => void;
}) {
  const idempotency = useIdempotencyKey();
  const [identityVerified, setIdentityVerified] = useState(false);
  const recovery = useMutation({
    mutationFn: () => userManagement.users.startMfaRecovery(user.id, { identityVerified: true }, idempotency.current()),
    onSuccess: () => {
      idempotency.settle();
      invalidate();
    },
    onError: (error) => idempotency.settle(error),
  });
  const close = () => {
    recovery.reset();
    setIdentityVerified(false);
    onClose();
  };

  return (
    <Dialog
      open={open}
      onClose={close}
      title={recovery.isSuccess ? 'MFA recovery queued' : `Start MFA recovery for ${user.firstName}`}
      description={
        recovery.isSuccess
          ? 'The authenticator reset has been queued. The person must finish setup and recovery before using the app again.'
          : 'Ends this person’s CRM sessions and requests removal of their lost authenticator. Their password stays the same.'
      }
      footer={
        recovery.isSuccess ? (
          <Button onClick={close}>Done</Button>
        ) : (
          <>
            <Button onClick={close}>Cancel</Button>
            <Button variant="primary" loading={recovery.isPending} disabled={!identityVerified} onClick={() => recovery.mutate()}>
              Start recovery
            </Button>
          </>
        )
      }
    >
      <div className="space-y-4">
        {recovery.error != null && <ErrorPanel error={recovery.error} />}
        {recovery.isSuccess ? (
          <div>
            <p className="text-sm font-semibold text-ink">Recovery reference</p>
            <p className="mt-2 break-all font-mono text-sm">{recovery.data.recoveryReference}</p>
            <CopyId id={recovery.data.recoveryReference} />
            <p className="mt-2 text-[13px] text-ink-secondary">
              Save this reference to track the recovery in the audit log. It is not a sign-in code.
            </p>
          </div>
        ) : (
          <label className="flex items-start gap-3 text-sm text-ink">
            <input
              type="checkbox"
              className="mt-1 size-4 accent-slate-900"
              checked={identityVerified}
              onChange={(event) => setIdentityVerified(event.target.checked)}
              disabled={recovery.isPending}
            />
            <span>I have verified this person’s identity and authorize authenticator recovery.</span>
          </label>
        )}
      </div>
    </Dialog>
  );
}

function EmailChangeDialog({
  open,
  onClose,
  user,
  invalidate,
}: {
  open: boolean;
  onClose: () => void;
  user: UserResponse;
  invalidate: () => void;
}) {
  const idempotency = useIdempotencyKey();
  const [email, setEmail] = useState('');
  const [request, setRequest] = useState<EmailChangeRequestResponse | null>(null);
  const start = useMutation({
    mutationFn: () => userManagement.users.requestEmailChange(user.id, { email }, idempotency.current(email)),
    onSuccess: (result) => {
      idempotency.settle();
      setRequest(result);
      invalidate();
    },
    onError: (error) => idempotency.settle(error),
  });

  function close() {
    start.reset();
    setRequest(null);
    setEmail('');
    onClose();
  }

  return (
    <Dialog
      open={open}
      onClose={close}
      title={request ? 'Email change requested' : `Change the email for ${user.firstName} ${user.lastName}`}
      description={
        request
          ? 'The account owner must confirm the new address while signed in to their own account.'
          : 'Requests a verification code for the new address. The account owner confirms it before the change is applied.'
      }
      footer={
        request ? (
          <Button onClick={close}>Done</Button>
        ) : (
          <>
            <Button onClick={close}>Cancel</Button>
            <Button variant="primary" loading={start.isPending} disabled={email.trim() === ''} onClick={() => start.mutate()}>
              Send code
            </Button>
          </>
        )
      }
    >
      {request ? (
        <div className="space-y-4">
          <Notice tone="amber">
            <p className="font-semibold">Verification email queued for {email}</p>
            <p className="mt-1">
              Ask {user.firstName} to sign in using their current account, open the page below and enter the 8-digit code from the new
              inbox.
            </p>
          </Notice>
          <Link className="break-all text-sm font-medium underline underline-offset-2" to="/email-change">
            {globalThis.location.origin}/email-change
          </Link>
          <p className="text-[13px] text-ink-secondary">
            They can also open My profile → Confirm new email. The code expires at {formatDateTime(request.expiresAt)}. Their email stays
            unchanged until verification and provider processing finish.
          </p>
        </div>
      ) : (
        <div className="space-y-4">
          <p className="text-[13px] text-ink-secondary">
            Current address: <span className="font-mono text-xs">{user.email}</span>
          </p>
          {start.error != null && <ErrorPanel error={start.error} />}
          <TextField label="New email" type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />
        </div>
      )}
    </Dialog>
  );
}

function PromotionCard({ user, invalidate }: { user: UserResponse; invalidate: () => void }) {
  const toast = useToast();
  const queryClient = useQueryClient();
  const key = ['team', user.id, 'promotion'];
  const current = useQuery({ queryKey: key, queryFn: () => userManagement.users.currentPromotion(user.id), retry: false });
  const transition = current.data?.transition;
  const idempotency = useIdempotencyKey();
  const [confirming, setConfirming] = useState(false);
  const remember = (result: PromotionTransitionResponse) => {
    queryClient.setQueryData<CurrentPromotionResponse>(key, { targetRole: user.role, transition: result });
    invalidate();
  };
  const recover = () => {
    void current.refetch();
    invalidate();
  };
  const start = useMutation({
    mutationFn: () => userManagement.users.startPromotion(user.id, idempotency.current()),
    onSuccess: (result) => {
      idempotency.settle();
      remember(result);
      setConfirming(false);
      toast('Promotion transition saved.');
    },
    onError: (error) => {
      idempotency.settle(error);
      setConfirming(false);
      recover();
    },
  });
  const refresh = useMutation({
    mutationFn: () => userManagement.users.refreshPromotion(user.id, transition!.transitionId),
    onSuccess: (result) => {
      remember(result);
      transfer.reset();
    },
    onError: recover,
  });
  const complete = useMutation({
    mutationFn: () => userManagement.users.completePromotion(user.id, transition!.transitionId),
    onSuccess: (result) => {
      remember(result);
      toast('Promotion completed. This person is now an Administrator.');
    },
    onError: recover,
  });
  const cancel = useMutation({
    mutationFn: () => userManagement.users.cancelPromotion(user.id, transition!.transitionId),
    onSuccess: (result) => {
      remember(result);
      toast('Promotion cancelled. The person remains an Agent.');
    },
    onError: recover,
  });
  const [transferOpen, setTransferOpen] = useState(false);
  const transfer = useMutation({
    mutationFn: (target: { id: string; name: string }) =>
      userManagement.users.transferPromotionClients(user.id, transition!.transitionId, target.id),
    onSuccess: (result, target) => {
      remember(result.transition);
      setTransferOpen(false);
      toast(`${result.transferredCount} ${result.transferredCount === 1 ? 'client' : 'clients'} transferred to ${target.name}.`);
    },
    onError: recover,
  });
  const busy = start.isPending || refresh.isPending || complete.isPending || cancel.isPending || transfer.isPending;
  const active = transition && transition.status !== 'COMPLETED' && transition.status !== 'CANCELLED';
  const error = start.error ?? refresh.error ?? complete.error ?? cancel.error ?? (!transferOpen ? transfer.error : null);

  return (
    <Card className="mt-8 p-5">
      <h2 className="flex flex-wrap items-center gap-2 text-sm font-semibold text-ink">
        <ArrowUpRight className="size-4 text-ink-muted" aria-hidden />
        Promote {user.firstName} from Agent to Administrator <Chip>Root only</Chip>
      </h2>
      <p className="mt-1.5 max-w-3xl text-[13px] text-ink-secondary">
        Start a handover to block new client assignments. Promotion can finish only when Client Management confirms no remaining
        assignments. Progress is saved and restored when you return.
      </p>
      {current.isPending ? (
        <p role="status" className="mt-4 text-sm">
          Checking saved promotion…
        </p>
      ) : current.isError ? (
        <ErrorPanel error={current.error} className="mt-4" onRetry={() => void current.refetch()} />
      ) : (
        <div className="mt-4 space-y-3">
          {transition && (
            <>
              <Chip title={transition.transitionId}>Transition {transition.status}</Chip>
              <div className="text-[12px] text-ink-secondary">
                Transition reference <CopyId id={transition.transitionId} />
              </div>
              {active && (
                <p className="text-sm text-ink-secondary">
                  Remaining client assignments: <strong>{transition.remainingAssignmentCount}</strong>
                </p>
              )}
              {transition.status === 'BLOCKED' && (
                <Notice tone="amber">
                  Each remaining client must move to another active Agent before the role can change. Transfer them below, then Refresh
                  status. The role remains Agent.
                </Notice>
              )}
              {transition.status === 'PENDING' && (
                <Notice tone="amber">The transition is saved. Refresh status to establish or retry the assignment block.</Notice>
              )}
              {transition.status === 'TRANSFERRING' && (
                <Notice tone="amber">
                  The transfer outcome is awaiting confirmation. Retry transfer to recover the saved result. Completion and cancellation are
                  unavailable until it is confirmed.
                </Notice>
              )}
              {transition.status === 'COMPLETING' && (
                <Notice tone="amber">
                  Completion is waiting for confirmation. Retry completion when the service is available; assignments stay blocked.
                </Notice>
              )}
              {transition.status === 'CANCELLING' && (
                <Notice tone="amber">Cancellation is saved. Retry cancellation to finish releasing the assignment block.</Notice>
              )}
            </>
          )}
          <div className="flex flex-wrap gap-2">
            {active ? (
              <>
                {(transition.status === 'PENDING' ||
                  transition.status === 'BLOCKED' ||
                  transition.status === 'READY' ||
                  transition.status === 'TRANSFERRING') && (
                  <Button loading={refresh.isPending} disabled={busy} onClick={() => refresh.mutate()}>
                    {transition.status === 'TRANSFERRING' ? 'Retry transfer' : 'Refresh status'}
                  </Button>
                )}
                {transition.status === 'BLOCKED' && (
                  <Button
                    disabled={busy}
                    onClick={() => {
                      transfer.reset();
                      setTransferOpen(true);
                    }}
                  >
                    Transfer remaining clients
                  </Button>
                )}
                {transition.status !== 'CANCELLING' && transition.status !== 'TRANSFERRING' && (
                  <Button
                    variant="primary"
                    loading={complete.isPending}
                    disabled={busy || (transition.status !== 'READY' && transition.status !== 'COMPLETING')}
                    onClick={() => complete.mutate()}
                  >
                    {transition.status === 'COMPLETING' ? 'Retry completion' : 'Complete handover'}
                  </Button>
                )}
                {transition.status !== 'COMPLETING' && transition.status !== 'TRANSFERRING' && (
                  <Button variant="danger" loading={cancel.isPending} disabled={busy} onClick={() => cancel.mutate()}>
                    {transition.status === 'CANCELLING' ? 'Retry cancellation' : 'Cancel transition'}
                  </Button>
                )}
              </>
            ) : (
              <Button
                variant="primary"
                onClick={() => {
                  start.reset();
                  refresh.reset();
                  complete.reset();
                  cancel.reset();
                  setConfirming(true);
                }}
              >
                Start promotion
              </Button>
            )}
          </div>
        </div>
      )}
      {error != null && <ErrorPanel error={error} className="mt-4" />}
      <Dialog
        open={confirming}
        onClose={() => setConfirming(false)}
        title={`Start promoting ${user.firstName} ${user.lastName}?`}
        description="The role stays Agent until handover is ready and you explicitly complete promotion."
        footer={
          <>
            <Button onClick={() => setConfirming(false)}>Cancel</Button>
            <Button variant="primary" loading={start.isPending} onClick={() => start.mutate()}>
              Start transition
            </Button>
          </>
        }
      >
        <p className="text-sm text-ink-secondary">
          New client assignments will be blocked while this handover is active. Existing clients keep their owners.
        </p>
      </Dialog>
      <TransferClientsDialog
        open={transferOpen}
        onClose={() => {
          if (!transfer.isPending) setTransferOpen(false);
        }}
        user={user}
        remainingCount={transition?.remainingAssignmentCount ?? 0}
        pending={transfer.isPending}
        error={transfer.error}
        onTransfer={(target) => transfer.mutate(target)}
      />
    </Card>
  );
}

function TransferClientsDialog({
  open,
  onClose,
  user,
  remainingCount,
  pending,
  error,
  onTransfer,
}: {
  open: boolean;
  onClose: () => void;
  user: UserResponse;
  remainingCount: number;
  pending: boolean;
  error: unknown;
  onTransfer: (target: { id: string; name: string }) => void;
}) {
  const [selected, setSelected] = useState('');
  const directory = useQuery({
    queryKey: ['team', 'list', 'transfer-candidates'],
    queryFn: async () => {
      const items: UserResponse[] = [];
      let page = 0;
      let result: UserPage;
      do {
        result = await userManagement.users.list(page++, 100);
        items.push(...result.items);
      } while (result.items.length > 0 && items.length < result.totalItems);
      return items;
    },
    enabled: open,
  });
  const eligible = (directory.data ?? []).filter(
    (candidate) => candidate.role === 'AGENT' && candidate.status === 'ACTIVE' && candidate.id !== user.id,
  );
  const target = eligible.find((candidate) => candidate.id === selected);
  const close = () => {
    setSelected('');
    onClose();
  };

  return (
    <Dialog
      open={open}
      onClose={close}
      title={`Transfer ${remainingCount} remaining client${remainingCount === 1 ? '' : 's'}?`}
      description={`Every non-deleted client of ${user.firstName} ${user.lastName} moves to the Agent you choose. Individual clients cannot be selected, and the role stays Agent until the handover completes.`}
      footer={
        <>
          <Button onClick={close}>Cancel</Button>
          <Button
            variant="primary"
            loading={pending}
            disabled={selected === '' || eligible.length === 0}
            onClick={() => {
              if (target) onTransfer({ id: target.id, name: `${target.firstName} ${target.lastName}` });
            }}
          >
            Transfer clients
          </Button>
        </>
      }
    >
      <div className="space-y-4">
        {error != null && <ErrorPanel error={error} />}
        {directory.isPending ? (
          <p role="status" className="text-sm">
            Loading eligible Agents…
          </p>
        ) : directory.isError ? (
          <ErrorPanel error={directory.error} onRetry={() => void directory.refetch()} />
        ) : eligible.length === 0 ? (
          <Notice tone="slate">No other active Agent exists to receive these clients. Invite an Agent first, then transfer.</Notice>
        ) : (
          <SelectField
            label="Receiving Agent"
            placeholder="Select an active Agent"
            value={selected}
            options={eligible.map((candidate) => ({
              value: candidate.id,
              label: `${candidate.firstName} ${candidate.lastName} · ${candidate.email}`,
            }))}
            onChange={(event) => setSelected(event.target.value)}
          />
        )}
      </div>
    </Dialog>
  );
}
