import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { clientManagement } from '@/api/clientManagement';
import type { Client } from '@/api/types';
import { Button } from '@/components/ui/Button';
import { SelectField } from '@/components/ui/Field';
import { ErrorPanel } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';
import { CommandDialog } from '../team/CommandDialog';
import { useAgentDirectory } from '../team/useAgentDirectory';

export function ClientHandover({ rows, owner, onOwnerChange }: { rows: Client[]; owner: string; onOwnerChange: (owner: string) => void }) {
  const cache = useQueryClient();
  const toast = useToast();
  const directory = useAgentDirectory();
  const owners = useQuery({ queryKey: ['clients', 'owners'], queryFn: clientManagement.owners });
  const total = useQuery({
    queryKey: ['clients', 'handover-count', owner],
    queryFn: () => clientManagement.list({ owningAgentId: owner, page: 0, size: 1 }),
    enabled: !!owner,
  });
  const [selected, setSelected] = useState<string[]>([]);
  const [receiver, setReceiver] = useState('');
  const [mode, setMode] = useState<'selected' | 'all' | null>(null);
  const label = (id: string) => {
    const user = directory.data?.find((u) => u.id === id);
    return user ? `${user.firstName} ${user.lastName} (${user.status})` : `Agent ${id}`;
  };
  const body = { sourceAgentId: owner, targetAgentId: receiver, clientIds: mode === 'all' ? [] : selected, allClients: mode === 'all' };
  return (
    <section className="mb-4 space-y-3 rounded-md border border-line p-4" aria-label="Client handover">
      <SelectField
        label="Filter by owning Agent"
        value={owner}
        onChange={(e) => {
          onOwnerChange(e.target.value);
          setSelected([]);
          setReceiver('');
        }}
        options={[{ value: '', label: 'All Agents' }, ...(owners.data ?? []).map((id) => ({ value: id, label: label(id) }))]}
      />
      {owners.isError && <ErrorPanel error={owners.error} onRetry={() => void owners.refetch()} />}
      {directory.isError && <ErrorPanel error={directory.error} onRetry={() => void directory.refetch()} />}
      {total.isError && <ErrorPanel error={total.error} onRetry={() => void total.refetch()} />}
      {owner && (
        <>
          <p className="text-xs">
            Select up to 100 clients across pages, or transfer this Agent’s entire client list. Deleted and disabled owners can be handed
            over here.
          </p>
          <div className="flex flex-wrap gap-3">
            {rows
              .filter((c) => c.owningAgentId === owner)
              .map((c) => (
                <label key={c.clientId} className="flex items-center gap-2 text-xs">
                  <input
                    type="checkbox"
                    checked={selected.includes(c.clientId)}
                    disabled={!selected.includes(c.clientId) && selected.length >= 100}
                    onChange={(e) =>
                      setSelected((ids) => (e.target.checked ? [...ids, c.clientId] : ids.filter((id) => id !== c.clientId)))
                    }
                  />
                  {c.firstName} {c.lastName}
                </label>
              ))}
          </div>
          <Button disabled={!selected.length} onClick={() => setMode('selected')}>
            Reassign selected ({selected.length})
          </Button>{' '}
          <Button disabled={!total.isSuccess} onClick={() => setMode('all')}>
            Transfer all clients of this Agent ({total.data?.page.totalElements ?? '…'})
          </Button>
        </>
      )}
      <CommandDialog
        open={mode !== null}
        onClose={() => setMode(null)}
        title="Confirm client reassignment"
        description={`Transfer ${mode === 'all' ? `all non-deleted clients (currently ${total.data?.page.totalElements ?? 'unknown'}), across every page and regardless of search filters` : `${selected.length} selected clients`} from ${label(owner)} to ${receiver ? label(receiver) : 'the receiving Agent'}.`}
        confirmLabel="Confirm reassignment"
        input={body}
        canSubmit={!!receiver && receiver !== owner}
        run={(key) => clientManagement.reassign(body, key)}
        onDone={(result) => {
          setSelected([]);
          setMode(null);
          setReceiver('');
          toast(`${result.transferredCount} clients reassigned.`);
          void cache.invalidateQueries({ queryKey: ['clients'] });
        }}
      >
        {() => (
          <SelectField
            label="Receiving Agent"
            placeholder="Choose an active Agent"
            value={receiver}
            onChange={(e) => setReceiver(e.target.value)}
            options={(directory.data ?? [])
              .filter((u) => u.role === 'AGENT' && u.status === 'ACTIVE' && u.id !== owner)
              .map((u) => ({ value: u.id, label: `${u.firstName} ${u.lastName}` }))}
          />
        )}
      </CommandDialog>
    </section>
  );
}
