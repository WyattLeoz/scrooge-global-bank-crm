import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { userManagement, type UserResponse } from '@/api/user-management';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { CopyId, ErrorPanel } from '@/components/ui/misc';
import { useIdempotencyKey } from '@/lib/useIdempotencyKey';

/**
 * Starts authenticator recovery for a staff member. The administrator confirms an out-of-band
 * identity check; User Management generates the recovery reference, which is shown afterwards.
 */
export function MfaRecoveryDialog({
  open,
  onClose,
  user,
  invalidate,
}: {
  open: boolean;
  onClose: () => void;
  user: Pick<UserResponse, 'id' | 'firstName'>;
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
