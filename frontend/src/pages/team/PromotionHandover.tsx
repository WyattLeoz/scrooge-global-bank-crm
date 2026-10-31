import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ShieldPlus } from 'lucide-react';
import { userManagement } from '@/api/userManagement';
import type { CrmUser, PromotionStatus } from '@/api/types';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { SelectField } from '@/components/ui/Field';
import { ErrorPanel } from '@/components/ui/misc';
import { CommandDialog } from './CommandDialog';
import { useAgentDirectory } from './useAgentDirectory';

/** Where an open handover stands, in words. */
function progress(status: PromotionStatus, remaining: number | null | undefined) {
  const left = remaining == null ? 'Some clients' : `${remaining} client${remaining === 1 ? '' : 's'}`;
  if (status === 'BLOCKED') return `Handover in progress · ${left} still to hand over`;
  if (status === 'READY') return 'Every client is handed over · ready to complete';
  if (status === 'TRANSFERRING') return 'Moving clients…';
  if (status === 'COMPLETING') return 'Completing the promotion…';
  if (status === 'CANCELLING') return 'Cancelling the handover…';
  return 'Starting the handover…';
}

const DIALOG_TITLE = {
  start: 'Start the handover?',
  refresh: 'Check handover progress',
  transfer: 'Transfer remaining clients',
  complete: 'Complete the promotion?',
  cancel: 'Cancel the handover?',
} as const;

export function PromotionHandover({ user }: { user: CrmUser }) {
  const cache = useQueryClient();
  const [action, setAction] = useState<'start' | 'refresh' | 'transfer' | 'complete' | 'cancel' | null>(null);
  const [receiver, setReceiver] = useState('');
  const directory = useAgentDirectory();
  const key = ['users', user.id, 'promotion'];
  const saved = useQuery({ queryKey: key, queryFn: () => userManagement.currentPromotion(user.id) });
  const latest = saved.data?.transition;
  const transition = latest && !['COMPLETED', 'CANCELLED'].includes(latest.status) ? latest : null;
  const close = () => setAction(null);
  const changed = () => {
    void cache.invalidateQueries({ queryKey: ['users'] });
    void cache.invalidateQueries({ queryKey: ['clients'] });
    close();
  };
  const busy = transition && ['TRANSFERRING', 'COMPLETING', 'CANCELLING'].includes(transition.status);
  return (
    <Card className="lg:col-span-2">
      <h2 className="eyebrow px-5 pt-5 pb-1">Role · Root only</h2>
      <div className="flex flex-wrap items-center gap-4 px-5 py-4">
        <span className="text-ink-muted" aria-hidden>
          <ShieldPlus className="size-4" />
        </span>
        <div className="min-w-0 flex-1">
          <p className="text-[13px] font-semibold text-ink">Promote to Admin</p>
          <div className="mt-0.5 text-[12px] text-ink-secondary">
            {transition ? (
              <span role="status">{progress(transition.status, transition.remainingAssignmentCount)}</span>
            ) : (
              `${user.firstName}'s clients go to other Agents first, and no new clients are assigned to them meanwhile.`
            )}
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          {!transition ? (
            <Button size="sm" disabled={!saved.isSuccess} onClick={() => setAction('start')}>
              Start handover
            </Button>
          ) : (
            <>
              <Button size="sm" onClick={() => setAction('refresh')}>
                Check progress
              </Button>
              <Button
                size="sm"
                disabled={!!busy || !transition.blockActive || !transition.remainingAssignmentCount}
                onClick={() => setAction('transfer')}
              >
                Transfer remaining clients
              </Button>
              <Button
                size="sm"
                variant="primary"
                disabled={transition.status !== 'READY' && transition.status !== 'COMPLETING'}
                onClick={() => setAction('complete')}
              >
                Complete promotion
              </Button>
              <Button size="sm" disabled={!!busy && transition.status !== 'CANCELLING'} onClick={() => setAction('cancel')}>
                Cancel handover
              </Button>
            </>
          )}
        </div>
      </div>
      {saved.isError && (
        <div className="px-5 pb-5">
          <ErrorPanel error={saved.error} onRetry={() => void saved.refetch()} />
        </div>
      )}
      <CommandDialog
        open={action !== null}
        onClose={close}
        title={action ? DIALOG_TITLE[action] : ''}
        description={
          action === 'transfer'
            ? `Transfer all ${transition?.remainingAssignmentCount ?? ''} remaining clients of ${user.firstName} to the selected Agent.`
            : action === 'complete'
              ? 'The user becomes an Admin once no clients remain. Admins retain read-only client access.'
              : action === 'cancel'
                ? 'The user remains an Agent. Completed client transfers are retained.'
                : 'Progress is saved on the server and can be retried.'
        }
        confirmLabel={action === 'transfer' ? 'Confirm transfer' : 'Confirm'}
        input={{ action, receiver, transitionId: transition?.transitionId }}
        canSubmit={action !== 'transfer' || !!receiver}
        run={async (requestKey) => {
          if (action === 'start') return userManagement.startPromotion(user.id, { idempotencyKey: requestKey });
          if (!transition) throw new Error('Refresh promotion status first.');
          if (action === 'refresh') {
            if (transition.status === 'CANCELLING') return userManagement.cancelPromotion(user.id, transition.transitionId);
            if (transition.status === 'COMPLETING')
              return userManagement.completePromotion(user.id, transition.transitionId, { idempotencyKey: requestKey });
            return userManagement.refreshPromotion(user.id, transition.transitionId);
          }
          if (action === 'transfer')
            return (await userManagement.transferPromotionClients(user.id, transition.transitionId, receiver)).transition;
          if (action === 'complete')
            return userManagement.completePromotion(user.id, transition.transitionId, { idempotencyKey: requestKey });
          return userManagement.cancelPromotion(user.id, transition.transitionId);
        }}
        onDone={changed}
      >
        {() =>
          action === 'transfer' && (
            <>
              <SelectField
                label="Receiving Agent"
                placeholder="Choose an active Agent"
                value={receiver}
                onChange={(e) => setReceiver(e.target.value)}
                options={(directory.data ?? [])
                  .filter((u) => u.role === 'AGENT' && u.status === 'ACTIVE' && u.id !== user.id)
                  .map((u) => ({ value: u.id, label: `${u.firstName} ${u.lastName}` }))}
              />
              {directory.isError && <ErrorPanel error={directory.error} onRetry={() => void directory.refetch()} />}
            </>
          )
        }
      </CommandDialog>
    </Card>
  );
}
