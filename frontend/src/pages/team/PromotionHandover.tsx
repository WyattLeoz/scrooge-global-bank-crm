import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { userManagement } from '@/api/userManagement';
import type { CrmUser } from '@/api/types';
import { Button } from '@/components/ui/Button';
import { Card } from '@/components/ui/Card';
import { SelectField } from '@/components/ui/Field';
import { ErrorPanel } from '@/components/ui/misc';
import { CommandDialog } from './CommandDialog';
import { useAgentDirectory } from './useAgentDirectory';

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
    <Card className="space-y-4 p-5 lg:col-span-2">
      <h2 className="eyebrow">Agent-to-Admin promotion · Root only</h2>
      <p className="text-sm">
        Start handover, transfer remaining clients, then complete promotion. New assignments are blocked during handover.
      </p>
      {saved.isError && <ErrorPanel error={saved.error} onRetry={() => void saved.refetch()} />}
      {transition && (
        <p role="status">
          {transition.status} · {transition.remainingAssignmentCount ?? 'Unknown'} clients remaining
        </p>
      )}
      <div className="flex flex-wrap gap-2">
        {!transition ? (
          <Button disabled={!saved.isSuccess} onClick={() => setAction('start')}>
            Start handover
          </Button>
        ) : (
          <>
            <Button onClick={() => setAction('refresh')}>Refresh / retry saved progress</Button>
            <Button
              disabled={!!busy || !transition.blockActive || !transition.remainingAssignmentCount}
              onClick={() => setAction('transfer')}
            >
              Transfer remaining clients
            </Button>
            <Button disabled={transition.status !== 'READY' && transition.status !== 'COMPLETING'} onClick={() => setAction('complete')}>
              Complete promotion
            </Button>
            <Button disabled={!!busy && transition.status !== 'CANCELLING'} onClick={() => setAction('cancel')}>
              Cancel handover
            </Button>
          </>
        )}
      </div>
      <CommandDialog
        open={action !== null}
        onClose={close}
        title={action === 'transfer' ? 'Transfer remaining clients' : `${action ?? ''} promotion handover`}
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
