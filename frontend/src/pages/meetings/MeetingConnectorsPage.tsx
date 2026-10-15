import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { API_MODE } from '@/api/http';
import { useSearchParams } from 'react-router-dom';
import { meetingCopilot } from '@/api/meetingCopilot';
import type { ConnectorId, ConnectorStatus } from '@/api/types';
import { CONNECTORS, ConnectorCard } from '@/components/meetings/ConnectorCard';
import { TopBar } from '@/components/layout/TopBarSlot';
import { Card, PageHeader } from '@/components/ui/Card';
import { ErrorPanel, Notice, PageSkeleton } from '@/components/ui/misc';
import { useToast } from '@/components/ui/Toast';

/** What the service reports for one source. Older services only send two flags, so derive the rest from those. */
function stateFor(status: ConnectorStatus, id: ConnectorId) {
  const item = status.items?.find((i) => i.id === id);
  if (item) return item;
  const connected = id === 'gmail' ? status.gmailEnabled : id === 'calendar' ? status.calendarEnabled : false;
  return { id, connected, account: null, lastSyncedAt: null };
}

/** Sources the copilot can read. Connect and disconnect only exist where the service reports per-source state. */
export function MeetingConnectorsPage() {
  const [params] = useSearchParams();
  const queryClient = useQueryClient();
  const toast = useToast();
  const status = useQuery({ queryKey: ['meetings', 'connectors'], queryFn: meetingCopilot.connectors });
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['meetings', 'connectors'] });
  const connect = useMutation({ mutationFn: (id: ConnectorId) => meetingCopilot.connectConnector(id) });
  const disconnect = useMutation({ mutationFn: (id: ConnectorId) => meetingCopilot.disconnectConnector(id) });
  // The service only reports configuration (no per-source state): no connect flow exists, so none is offered.
  const managed = status.isSuccess && !status.data.items;

  return (
    <>
      <TopBar crumbs={[{ label: 'Meeting Prep', to: '/app/meetings' }, { label: 'Connectors' }]} />
      <PageHeader title="Connectors" description="Sources available to your meeting copilot. Only relevant client context is gathered." />
      <div className="max-w-3xl space-y-4">
        {params.has('connected') && <Notice tone="emerald">Connection completed. Check the source status below.</Notice>}
        {(params.has('error') || params.has('failed')) && (
          <Notice tone="amber">The connection could not complete. Try connecting again.</Notice>
        )}
        <Notice>Transaction data is unavailable until the transaction service is connected. Other sources can still be used.</Notice>
        {managed && <Notice>Availability reflects service configuration. Enabled does not confirm that a provider is reachable.</Notice>}
        {status.isPending ? (
          <PageSkeleton />
        ) : status.isError ? (
          <ErrorPanel error={status.error} onRetry={() => void status.refetch()} />
        ) : (
          <Card>
            {CONNECTORS.filter((info) => API_MODE === 'mock' || info.id === 'gmail' || info.id === 'calendar').map((info) => {
              const state = stateFor(status.data, info.id);
              return (
                <ConnectorCard
                  key={info.id}
                  info={info}
                  connected={state.connected}
                  account={state.account}
                  lastSyncedAt={state.lastSyncedAt}
                  managed={managed || state.status === 'NOT_CONFIGURED'}
                  needsReconnect={state.status === 'NEEDS_REAUTH'}
                  onConnect={async () => {
                    await connect.mutateAsync(info.id);
                    if (API_MODE === 'mock') {
                      await refresh();
                      toast(`${info.name} connected in the demo.`);
                    }
                  }}
                  onDisconnect={async () => {
                    await disconnect.mutateAsync(info.id);
                    await refresh();
                    toast(`${info.name} disconnected.`);
                  }}
                />
              );
            })}
          </Card>
        )}
        <p className="text-[13px] text-ink-secondary">Generated material stays a draft until you approve it.</p>
      </div>
    </>
  );
}
